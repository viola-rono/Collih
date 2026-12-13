package com.telefam.company.backend.routes

import com.telefam.company.backend.config.BackendConfig
import com.telefam.company.backend.db.UsersTable
import com.telefam.company.backend.models.ApiErrorResponse
import com.telefam.company.backend.models.HomeOverviewResponse
import com.telefam.company.backend.models.MediaUploadResponse
import com.telefam.company.backend.models.UpdateProfileRequest
import com.telefam.company.backend.security.AuditLogger
import com.telefam.company.backend.security.CryptoPrimitives
import com.telefam.company.backend.security.MediaKind
import com.telefam.company.backend.security.MediaSanitizeOutcome
import com.telefam.company.backend.security.MediaSanitizer
import com.telefam.company.backend.security.ProfileSanitizer
import com.telefam.company.backend.security.RequestSignatureVerifier
import com.telefam.company.backend.security.SecurityStore
import com.telefam.company.backend.security.AttestationVerifier
import com.telefam.company.backend.services.TokenService
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.utils.io.toByteArray
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.nio.file.Files
import java.time.Instant
import java.util.UUID

/**
 * Checks whether a Google-authenticated user with unverified phone triggered a suspicious signal
 * (client risk signal header, pre-flagged account, or rapid unusual mutation burst).
 */
private suspend fun ApplicationCall.enforceGoogleSuspiciousPhoneGate(
    userId: UUID,
    deviceHash: String,
    ipHash: String,
    securityStore: SecurityStore
): Boolean {
    val clientSignal = request.headers["X-Telefam-Risk-Signal"]?.toIntOrNull() ?: 0
    val suspiciousBurst = !securityStore.checkRateLimit("google_mutation_burst:$userId", limit = 6, windowSeconds = 600L).allowed
    val requiresChallenge = transaction {
        val row = UsersTable.selectAll().where { UsersTable.id eq userId }.firstOrNull() ?: return@transaction false
        val isGoogleUnverified = row[UsersTable.authProvider] == "GOOGLE" && !row[UsersTable.phoneVerified]
        if (!isGoogleUnverified) return@transaction false

        val flagged = row[UsersTable.requiresPhoneVerification] || clientSignal != 0 || suspiciousBurst
        if (flagged && !row[UsersTable.requiresPhoneVerification]) {
            UsersTable.update({ UsersTable.id eq userId }) {
                it[requiresPhoneVerification] = true
                it[updatedAt] = Instant.now()
            }
        }
        flagged
    }

    if (requiresChallenge) {
        AuditLogger.log(
            eventType = "GOOGLE_SUSPICIOUS_PHONE_GATE",
            severity = "HIGH",
            outcome = "CHALLENGE_REQUIRED",
            detail = "Google account requires phone OTP verification",
            userId = userId,
            deviceIdHash = deviceHash,
            ipHash = ipHash
        )
        respond(
            HttpStatusCode(428, "Precondition Required"),
            ApiErrorResponse(code = "PHONE_VERIFICATION_REQUIRED", message = "Error has occurred, try again")
        )
        return false
    }
    return true
}

fun Route.registerProfileRoutes(
    config: BackendConfig,
    securityStore: SecurityStore,
    signatureVerifier: RequestSignatureVerifier,
    attestationVerifier: AttestationVerifier,
    tokenService: TokenService,
    mediaSanitizer: MediaSanitizer
) {
    authenticate("telefam-jwt") {
        route("/api/v1") {
            get("/me/profile") {
                val (userId, _, _) = call.authorizeAuthenticatedCall(
                    config = config,
                    securityStore = securityStore,
                    signatureVerifier = signatureVerifier,
                    attestationVerifier = attestationVerifier,
                    tokenService = tokenService,
                    rateLimitBucketPrefix = "profile_get",
                    rateLimitMax = 60,
                    rateLimitWindowSeconds = 60L
                ) ?: return@get

                val profile = transaction {
                    val row = UsersTable.selectAll().where { UsersTable.id eq userId }.firstOrNull()
                        ?: return@transaction null
                    if (row[UsersTable.status] != "ACTIVE") return@transaction null
                    TokenService.toUserProfileDto(row, tokenService.mediaUrlSigner)
                }

                if (profile == null) {
                    call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "UNAUTHORIZED"))
                    return@get
                }
                call.respond(HttpStatusCode.OK, profile)
            }

            patch("/me/profile") {
                val rawBody = call.receiveBoundedText()
                if (rawBody == null) {
                    call.respond(HttpStatusCode.PayloadTooLarge, ApiErrorResponse(code = "PAYLOAD_TOO_LARGE"))
                    return@patch
                }
                val bodyBytes = rawBody.toByteArray(Charsets.UTF_8)
                val (userId, headers, ipHash) = call.authorizeAuthenticatedCall(
                    config = config,
                    securityStore = securityStore,
                    signatureVerifier = signatureVerifier,
                    attestationVerifier = attestationVerifier,
                    tokenService = tokenService,
                    bodyBytes = bodyBytes,
                    rateLimitBucketPrefix = "profile_patch",
                    rateLimitMax = 10,
                    rateLimitWindowSeconds = 900L
                ) ?: return@patch

                val deviceHash = CryptoPrimitives.sha256Hex(headers.deviceId)
                if (!call.enforceGoogleSuspiciousPhoneGate(userId, deviceHash, ipHash, securityStore)) {
                    return@patch
                }

                val req = runCatching { strictJson.decodeFromString<UpdateProfileRequest>(rawBody) }.getOrNull()
                if (req == null) {
                    call.respond(HttpStatusCode.BadRequest, ApiErrorResponse(code = "INVALID_INPUT"))
                    return@patch
                }

                val cleanName = ProfileSanitizer.sanitizeDisplayName(req.displayName)
                val cleanHandle = ProfileSanitizer.sanitizeUsername(req.handle)
                val cleanBio = ProfileSanitizer.sanitizeBio(req.bio)
                val cleanDob = ProfileSanitizer.validateDobAge13Plus(req.dateOfBirth)
                val cleanGender = ProfileSanitizer.validateGender(req.gender)
                val cleanCountry = ProfileSanitizer.validateCountryIso(req.countryIso)

                if (cleanName.length !in 2..50 || cleanHandle == null || cleanDob == null || cleanGender == null || cleanCountry == null) {
                    call.respond(HttpStatusCode.BadRequest, ApiErrorResponse(code = "VALIDATION_FAILED"))
                    return@patch
                }

                val now = Instant.now()
                val updateResult = transaction {
                    val current = UsersTable.selectAll().where { UsersTable.id eq userId }.firstOrNull()
                        ?: return@transaction "NOT_FOUND" to null
                    if (current[UsersTable.status] != "ACTIVE") return@transaction "INACTIVE" to null

                    val handleTaken = UsersTable.selectAll()
                        .where { (UsersTable.handle eq cleanHandle) and (UsersTable.id neq userId) }
                        .any()
                    if (handleTaken) return@transaction "USERNAME_TAKEN" to null

                    UsersTable.update({ UsersTable.id eq userId }) {
                        it[displayName] = cleanName
                        it[handle] = cleanHandle
                        it[bio] = cleanBio
                        it[dateOfBirth] = cleanDob
                        it[gender] = cleanGender
                        it[countryIso] = cleanCountry
                        it[updatedAt] = now
                    }
                    val updatedRow = UsersTable.selectAll().where { UsersTable.id eq userId }.single()
                    "OK" to TokenService.toUserProfileDto(updatedRow, tokenService.mediaUrlSigner)
                }

                when (updateResult.first) {
                    "OK" -> {
                        AuditLogger.log(
                            eventType = "PROFILE_UPDATED",
                            severity = "INFO",
                            outcome = "UPDATED",
                            detail = "Owner profile sanitized and persisted",
                            userId = userId,
                            deviceIdHash = deviceHash,
                            ipHash = ipHash
                        )
                        call.respond(HttpStatusCode.OK, updateResult.second!!)
                    }
                    "USERNAME_TAKEN" -> call.respond(
                        HttpStatusCode.Conflict,
                        ApiErrorResponse(code = "USERNAME_TAKEN")
                    )
                    else -> call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "UNAUTHORIZED"))
                }
            }

            post("/me/media/avatar") {
                val maxLen = MediaKind.AVATAR.maxInputBytes
                val contentLen = call.request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                if (contentLen != null && contentLen > maxLen) {
                    call.respond(HttpStatusCode.PayloadTooLarge, ApiErrorResponse(code = "PAYLOAD_TOO_LARGE"))
                    return@post
                }
                val rawBytes = call.receiveChannel().toByteArray()
                if (rawBytes.size > maxLen) {
                    call.respond(HttpStatusCode.PayloadTooLarge, ApiErrorResponse(code = "PAYLOAD_TOO_LARGE"))
                    return@post
                }

                val (userId, headers, ipHash) = call.authorizeAuthenticatedCall(
                    config = config,
                    securityStore = securityStore,
                    signatureVerifier = signatureVerifier,
                    attestationVerifier = attestationVerifier,
                    tokenService = tokenService,
                    bodyBytes = rawBytes,
                    rateLimitBucketPrefix = "media_avatar_upload",
                    rateLimitMax = 10,
                    rateLimitWindowSeconds = 3600L
                ) ?: return@post

                val deviceHash = CryptoPrimitives.sha256Hex(headers.deviceId)
                if (!call.enforceGoogleSuspiciousPhoneGate(userId, deviceHash, ipHash, securityStore)) {
                    return@post
                }

                when (val outcome = mediaSanitizer.sanitizeAndStore(rawBytes, MediaKind.AVATAR)) {
                    is MediaSanitizeOutcome.Rejected -> {
                        AuditLogger.log(
                            eventType = "AVATAR_UPLOAD_REJECTED",
                            severity = "HIGH",
                            outcome = "REJECTED",
                            detail = outcome.reason,
                            userId = userId,
                            deviceIdHash = deviceHash,
                            ipHash = ipHash
                        )
                        call.respond(HttpStatusCode.BadRequest, ApiErrorResponse(code = "INVALID_MEDIA"))
                    }
                    is MediaSanitizeOutcome.Sanitized -> {
                        val mediaUrl = "/api/v1/media/${outcome.fileId}"
                        var oldAvatar: String? = null
                        val updatedUser = transaction {
                            val row = UsersTable.selectAll().where { UsersTable.id eq userId }.firstOrNull()
                                ?: return@transaction null
                            oldAvatar = row[UsersTable.avatarUrl]
                            UsersTable.update({ UsersTable.id eq userId }) {
                                it[avatarUrl] = mediaUrl
                                it[updatedAt] = Instant.now()
                            }
                            val nextRow = UsersTable.selectAll().where { UsersTable.id eq userId }.single()
                            TokenService.toUserProfileDto(nextRow, tokenService.mediaUrlSigner)
                        } ?: return@post

                        mediaSanitizer.deleteMediaByUrlIfLocal(oldAvatar)
                        AuditLogger.log(
                            eventType = "AVATAR_UPLOADED",
                            severity = "INFO",
                            outcome = "STORED",
                            detail = "Avatar re-encoded (${outcome.sizeBytes} bytes)",
                            userId = userId,
                            deviceIdHash = deviceHash,
                            ipHash = ipHash
                        )
                        val signedMediaUrl = tokenService.signMediaUrl(mediaUrl) ?: mediaUrl
                        call.respond(
                            HttpStatusCode.OK,
                            MediaUploadResponse(mediaUrl = signedMediaUrl, slotIndex = 0, user = updatedUser)
                        )
                    }
                }
            }

            post("/me/media/background") {
                val maxLen = MediaKind.BACKGROUND.maxInputBytes
                val contentLen = call.request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                if (contentLen != null && contentLen > maxLen) {
                    call.respond(HttpStatusCode.PayloadTooLarge, ApiErrorResponse(code = "PAYLOAD_TOO_LARGE"))
                    return@post
                }
                val rawBytes = call.receiveChannel().toByteArray()
                if (rawBytes.size > maxLen) {
                    call.respond(HttpStatusCode.PayloadTooLarge, ApiErrorResponse(code = "PAYLOAD_TOO_LARGE"))
                    return@post
                }

                val (userId, headers, ipHash) = call.authorizeAuthenticatedCall(
                    config = config,
                    securityStore = securityStore,
                    signatureVerifier = signatureVerifier,
                    attestationVerifier = attestationVerifier,
                    tokenService = tokenService,
                    bodyBytes = rawBytes,
                    rateLimitBucketPrefix = "media_bg_upload",
                    rateLimitMax = 15,
                    rateLimitWindowSeconds = 3600L
                ) ?: return@post

                val deviceHash = CryptoPrimitives.sha256Hex(headers.deviceId)
                if (!call.enforceGoogleSuspiciousPhoneGate(userId, deviceHash, ipHash, securityStore)) {
                    return@post
                }

                val requestedSlot = call.request.queryParameters["slot"]?.toIntOrNull()?.coerceIn(0, 4)

                when (val outcome = mediaSanitizer.sanitizeAndStore(rawBytes, MediaKind.BACKGROUND)) {
                    is MediaSanitizeOutcome.Rejected -> {
                        AuditLogger.log(
                            eventType = "BACKGROUND_UPLOAD_REJECTED",
                            severity = "HIGH",
                            outcome = "REJECTED",
                            detail = outcome.reason,
                            userId = userId,
                            deviceIdHash = deviceHash,
                            ipHash = ipHash
                        )
                        call.respond(HttpStatusCode.BadRequest, ApiErrorResponse(code = "INVALID_MEDIA"))
                    }
                    is MediaSanitizeOutcome.Sanitized -> {
                        val mediaUrl = "/api/v1/media/${outcome.fileId}"
                        var evictedUrl: String? = null
                        var finalSlot = 0
                        val updatedUser = transaction {
                            val row = UsersTable.selectAll().where { UsersTable.id eq userId }.firstOrNull()
                                ?: return@transaction null
                            val existing = ProfileSanitizer.parseBackgroundUrls(row[UsersTable.backgroundUrlsJson]).toMutableList()
                            if (requestedSlot != null && requestedSlot < existing.size) {
                                evictedUrl = existing[requestedSlot]
                                existing[requestedSlot] = mediaUrl
                                finalSlot = requestedSlot
                            } else if (existing.size < 5) {
                                existing.add(mediaUrl)
                                finalSlot = existing.lastIndex
                            } else {
                                val target = requestedSlot ?: 0
                                evictedUrl = existing[target]
                                existing[target] = mediaUrl
                                finalSlot = target
                            }
                            UsersTable.update({ UsersTable.id eq userId }) {
                                it[backgroundUrlsJson] = ProfileSanitizer.encodeBackgroundUrls(existing)
                                it[updatedAt] = Instant.now()
                            }
                            val nextRow = UsersTable.selectAll().where { UsersTable.id eq userId }.single()
                            TokenService.toUserProfileDto(nextRow, tokenService.mediaUrlSigner)
                        } ?: return@post

                        mediaSanitizer.deleteMediaByUrlIfLocal(evictedUrl)
                        val signedMediaUrl = tokenService.signMediaUrl(mediaUrl) ?: mediaUrl
                        call.respond(
                            HttpStatusCode.OK,
                            MediaUploadResponse(mediaUrl = signedMediaUrl, slotIndex = finalSlot, user = updatedUser)
                        )
                    }
                }
            }

            delete("/me/media/background/{slot}") {
                val (userId, _, _) = call.authorizeAuthenticatedCall(
                    config = config,
                    securityStore = securityStore,
                    signatureVerifier = signatureVerifier,
                    attestationVerifier = attestationVerifier,
                    tokenService = tokenService,
                    rateLimitBucketPrefix = "media_bg_delete",
                    rateLimitMax = 20,
                    rateLimitWindowSeconds = 3600L
                ) ?: return@delete

                val slot = call.parameters["slot"]?.toIntOrNull()
                if (slot == null || slot !in 0..4) {
                    call.respond(HttpStatusCode.BadRequest, ApiErrorResponse(code = "INVALID_SLOT"))
                    return@delete
                }

                var removedUrl: String? = null
                val updatedUser = transaction {
                    val row = UsersTable.selectAll().where { UsersTable.id eq userId }.firstOrNull()
                        ?: return@transaction null
                    val existing = ProfileSanitizer.parseBackgroundUrls(row[UsersTable.backgroundUrlsJson]).toMutableList()
                    if (slot < existing.size) {
                        removedUrl = existing.removeAt(slot)
                        UsersTable.update({ UsersTable.id eq userId }) {
                            it[backgroundUrlsJson] = ProfileSanitizer.encodeBackgroundUrls(existing)
                            it[updatedAt] = Instant.now()
                        }
                    }
                    val nextRow = UsersTable.selectAll().where { UsersTable.id eq userId }.single()
                    TokenService.toUserProfileDto(nextRow, tokenService.mediaUrlSigner)
                } ?: return@delete

                mediaSanitizer.deleteMediaByUrlIfLocal(removedUrl)
                call.respond(HttpStatusCode.OK, updatedUser)
            }

            get("/home/overview") {
                val (userId, _, _) = call.authorizeAuthenticatedCall(
                    config = config,
                    securityStore = securityStore,
                    signatureVerifier = signatureVerifier,
                    attestationVerifier = attestationVerifier,
                    tokenService = tokenService,
                    rateLimitBucketPrefix = "home_overview",
                    rateLimitMax = 60,
                    rateLimitWindowSeconds = 60L
                ) ?: return@get

                val profile = transaction {
                    val row = UsersTable.selectAll().where { UsersTable.id eq userId }.firstOrNull()
                        ?: return@transaction null
                    if (row[UsersTable.status] != "ACTIVE") return@transaction null
                    TokenService.toUserProfileDto(row, tokenService.mediaUrlSigner)
                }

                if (profile == null) {
                    call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "UNAUTHORIZED"))
                    return@get
                }

                call.respond(
                    HttpStatusCode.OK,
                    HomeOverviewResponse(
                        user = profile,
                        syncedAtEpochMillis = Instant.now().toEpochMilli()
                    )
                )
            }
        }
    }

    route("/api/v1/media") {
        get("/{fileId}") {
            val ipHash = CryptoPrimitives.sha256Hex(call.clientIpAddress(config.trustProxyHeaders))
            val rl = securityStore.checkRateLimit("media_fetch:$ipHash", limit = 120, windowSeconds = 60L)
            if (!rl.allowed) {
                call.respond(HttpStatusCode.TooManyRequests, ApiErrorResponse(code = "RATE_LIMITED", retryAfterSeconds = rl.retryAfterSeconds))
                return@get
            }
            val fileId = call.parameters["fileId"].orEmpty()
            val expParam = call.request.queryParameters["exp"]
            val sigParam = call.request.queryParameters["sig"]
            if (!tokenService.mediaUrlSigner.verify(fileId, expParam, sigParam)) {
                call.respond(HttpStatusCode.Forbidden, ApiErrorResponse(code = "INVALID_MEDIA_SIGNATURE"))
                return@get
            }
            val safePath = mediaSanitizer.resolveSafeMediaFile(fileId)
            if (safePath == null) {
                call.respond(HttpStatusCode.NotFound, ApiErrorResponse(code = "NOT_FOUND"))
                return@get
            }
            call.response.header("X-Content-Type-Options", "nosniff")
            call.response.header(HttpHeaders.CacheControl, "private, max-age=900")
            call.respondBytes(Files.readAllBytes(safePath), ContentType.Image.JPEG)
        }
    }
}
