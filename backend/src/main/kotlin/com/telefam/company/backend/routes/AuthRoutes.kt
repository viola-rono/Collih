package com.telefam.company.backend.routes

import com.telefam.company.backend.config.BackendConfig
import com.telefam.company.backend.db.OtpChallengesTable
import com.telefam.company.backend.db.UsersTable
import com.telefam.company.backend.models.ApiErrorResponse
import com.telefam.company.backend.models.AuthSessionResponse
import com.telefam.company.backend.models.DeviceKeyBootstrapRequest
import com.telefam.company.backend.models.DeviceKeyBootstrapResponse
import com.telefam.company.backend.models.FirebaseAuthExchangeRequest
import com.telefam.company.backend.models.FirebasePhoneLinkRequest
import com.telefam.company.backend.models.FirebasePhonePreflightRequest
import com.telefam.company.backend.models.FirebasePhonePreflightResponse
import com.telefam.company.backend.models.GoogleSignInRequest
import com.telefam.company.backend.models.RefreshTokenRequest
import com.telefam.company.backend.models.SendOtpRequest
import com.telefam.company.backend.models.SendOtpResponse
import com.telefam.company.backend.models.VerifyOtpRequest
import com.telefam.company.backend.security.AttestationOutcome
import com.telefam.company.backend.security.AttestationVerifier
import com.telefam.company.backend.security.AuditLogger
import com.telefam.company.backend.security.CryptoPrimitives
import com.telefam.company.backend.security.PhoneValidator
import com.telefam.company.backend.security.ProfileSanitizer
import com.telefam.company.backend.security.RequestSignatureVerifier
import com.telefam.company.backend.security.SecurityStore
import com.telefam.company.backend.services.FirebaseIdTokenVerifier
import com.telefam.company.backend.services.GoogleIdTokenVerifier
import com.telefam.company.backend.services.RefreshOutcome
import com.telefam.company.backend.services.SmsDeliveryService
import com.telefam.company.backend.services.SmsDispatchResult
import com.telefam.company.backend.services.TokenService
import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.principal
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.time.Instant
import java.util.UUID

private fun uniqueHandleFor(candidateGenerator: () -> String): String {
    repeat(6) {
        val candidate = candidateGenerator()
        val exists = UsersTable.selectAll().where { UsersTable.handle eq candidate }.any()
        if (!exists) return candidate
    }
    return "tele_${UUID.randomUUID().toString().replace("-", "").take(10)}"
}

private sealed interface FirebaseAccountResolution {
    data class Resolved(val userId: UUID) : FirebaseAccountResolution
    data object Conflict : FirebaseAccountResolution
    data object Locked : FirebaseAccountResolution
}

fun Route.registerAuthRoutes(
    config: BackendConfig,
    securityStore: SecurityStore,
    signatureVerifier: RequestSignatureVerifier,
    attestationVerifier: AttestationVerifier,
    smsService: SmsDeliveryService,
    googleVerifier: GoogleIdTokenVerifier,
    firebaseVerifier: FirebaseIdTokenVerifier,
    tokenService: TokenService
) {
    val json = Json { ignoreUnknownKeys = false }

    route("/api/v1/security") {
        post("/device-key") {
            val ipHash = CryptoPrimitives.sha256Hex(call.clientIpAddress(config.trustProxyHeaders))
            val rl = securityStore.checkRateLimit("devkey:$ipHash", limit = 20, windowSeconds = 3600L)
            if (!rl.allowed) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ApiErrorResponse(code = "RATE_LIMITED", retryAfterSeconds = rl.retryAfterSeconds)
                )
                return@post
            }

            val raw = call.receiveBoundedText()
            if (raw == null) {
                call.respond(HttpStatusCode.PayloadTooLarge, ApiErrorResponse(code = "PAYLOAD_TOO_LARGE"))
                return@post
            }
            val req = runCatching { json.decodeFromString<DeviceKeyBootstrapRequest>(raw) }.getOrNull()
            if (req == null || req.deviceId.length !in 16..128 || !req.deviceId.matches(Regex("^[A-Za-z0-9_.:-]+$"))) {
                call.respond(HttpStatusCode.BadRequest, ApiErrorResponse(code = "INVALID_INPUT"))
                return@post
            }

            val nonce = call.request.headers["X-Telefam-Nonce"].orEmpty()
            if (nonce.length !in 16..128 || !nonce.matches(Regex("^[A-Za-z0-9_.:-]+$"))) {
                call.respond(HttpStatusCode.BadRequest, ApiErrorResponse(code = "INVALID_NONCE"))
                return@post
            }
            val tamperFlags = call.request.headers["X-Telefam-Tamper-Flags"]?.toIntOrNull() ?: -1
            val attestation = call.request.headers["X-Telefam-Attestation"]
            val deviceHash = CryptoPrimitives.sha256Hex(req.deviceId)

            if (!securityStore.consumeNonceIfFresh("devkey:${req.deviceId}:$nonce", 360L)) {
                call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "NONCE_REPLAYED"))
                return@post
            }

            when (val att = attestationVerifier.verify(req.platform, tamperFlags, attestation, nonce)) {
                is AttestationOutcome.Blocked -> {
                    AuditLogger.log(
                        eventType = "DEVICE_KEY_BLOCKED",
                        severity = "HIGH",
                        outcome = "BLOCKED",
                        detail = att.reason,
                        deviceIdHash = deviceHash,
                        ipHash = ipHash
                    )
                    call.respond(HttpStatusCode.Forbidden, ApiErrorResponse(code = "DEVICE_BLOCKED"))
                    return@post
                }
                AttestationOutcome.Trusted -> Unit
            }

            val derivedHex = signatureVerifier.deriveDeviceKey(req.deviceId).toString(Charsets.UTF_8)
            call.respond(
                HttpStatusCode.OK,
                DeviceKeyBootstrapResponse(
                    deviceKeyHex = derivedHex,
                    serverTimeEpochSeconds = Instant.now().epochSecond
                )
            )
        }
    }

    route("/api/v1/auth") {
        post("/firebase/otp/preflight") {
            val (req, headers) = call.receiveVerifiedRequest<FirebasePhonePreflightRequest>(
                signatureVerifier = signatureVerifier,
                attestationVerifier = attestationVerifier,
                trustProxyHeaders = config.trustProxyHeaders
            ) ?: return@post

            val e164 = PhoneValidator.validateAndNormalize(req.countryIso, req.dialCode, req.phoneNumber)
            if (e164 == null) {
                call.respond(HttpStatusCode.BadRequest, ApiErrorResponse(code = "INVALID_PHONE"))
                return@post
            }

            val deviceHash = CryptoPrimitives.sha256Hex(headers.deviceId)
            val ipHash = CryptoPrimitives.sha256Hex(call.clientIpAddress(config.trustProxyHeaders))
            val phoneHash = CryptoPrimitives.sha256Hex(e164)

            val rlDecision = securityStore.checkAndIncrementOtpBuckets(
                deviceHash = deviceHash,
                ipHash = ipHash,
                phoneHash = phoneHash,
                maxPerHour = 2,
                windowSeconds = 3600L
            )
            if (!rlDecision.allowed) {
                AuditLogger.log(
                    eventType = "FIREBASE_OTP_RATE_LIMITED",
                    severity = "MEDIUM",
                    outcome = "THROTTLED",
                    detail = "Exceeded 2/hr OTP dispatch limit",
                    deviceIdHash = deviceHash,
                    ipHash = ipHash
                )
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ApiErrorResponse(
                        code = "RATE_LIMITED",
                        message = "Error has occurred, try again",
                        retryAfterSeconds = rlDecision.retryAfterSeconds
                    )
                )
                return@post
            }

            call.respond(
                HttpStatusCode.OK,
                FirebasePhonePreflightResponse(
                    formattedPhone = e164,
                    resendCooldownSeconds = 30L
                )
            )
        }

        post("/firebase") {
            val (req, headers) = call.receiveVerifiedRequest<FirebaseAuthExchangeRequest>(
                signatureVerifier = signatureVerifier,
                attestationVerifier = attestationVerifier,
                trustProxyHeaders = config.trustProxyHeaders
            ) ?: return@post

            val deviceHash = CryptoPrimitives.sha256Hex(headers.deviceId)
            val ipHash = CryptoPrimitives.sha256Hex(call.clientIpAddress(config.trustProxyHeaders))
            val rl = securityStore.checkRateLimit("firebase_auth:$deviceHash:$ipHash", limit = 20, windowSeconds = 900L)
            if (!rl.allowed) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ApiErrorResponse(code = "RATE_LIMITED", retryAfterSeconds = rl.retryAfterSeconds)
                )
                return@post
            }

            val identity = firebaseVerifier.verify(req.firebaseIdToken)
            if (identity == null) {
                AuditLogger.log(
                    eventType = "FIREBASE_TOKEN_INVALID",
                    severity = "HIGH",
                    outcome = "REJECTED",
                    detail = "Firebase ID token verification failed",
                    deviceIdHash = deviceHash,
                    ipHash = ipHash
                )
                call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "INVALID_FIREBASE_TOKEN"))
                return@post
            }

            if (identity.signInProvider != "phone" && identity.signInProvider != "google.com") {
                AuditLogger.log(
                    eventType = "FIREBASE_PROVIDER_BLOCKED",
                    severity = "HIGH",
                    outcome = "REJECTED",
                    detail = "Unsupported Firebase provider: ${identity.signInProvider}",
                    deviceIdHash = deviceHash,
                    ipHash = ipHash
                )
                call.respond(HttpStatusCode.Forbidden, ApiErrorResponse(code = "UNSUPPORTED_AUTH_PROVIDER"))
                return@post
            }
            if (identity.signInProvider == "phone" && identity.phoneNumber.isNullOrBlank()) {
                call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "INVALID_FIREBASE_TOKEN"))
                return@post
            }
            if (identity.signInProvider == "google.com" &&
                !identity.emailVerified &&
                identity.googleSubject.isNullOrBlank()
            ) {
                call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "INVALID_FIREBASE_TOKEN"))
                return@post
            }

            val hintedCountry = ProfileSanitizer.validateCountryIso(req.suggestedCountryIso) ?: "KE"
            val now = Instant.now()

            val resolution: FirebaseAccountResolution = transaction {
                val byUid = UsersTable.selectAll()
                    .where { UsersTable.firebaseUid eq identity.uid }
                    .firstOrNull()

                if (byUid != null) {
                    if (byUid[UsersTable.status] != "ACTIVE") {
                        return@transaction FirebaseAccountResolution.Locked
                    }
                    val uidRowId = byUid[UsersTable.id]
                    val phoneConflict = identity.phoneNumber != null && UsersTable.selectAll()
                        .where { (UsersTable.phoneE164 eq identity.phoneNumber) and (UsersTable.id neq uidRowId) }
                        .any()
                    val googleConflict = identity.googleSubject != null && UsersTable.selectAll()
                        .where { (UsersTable.googleSub eq identity.googleSubject) and (UsersTable.id neq uidRowId) }
                        .any()
                    if (phoneConflict || googleConflict) {
                        return@transaction FirebaseAccountResolution.Conflict
                    }
                    UsersTable.update({ UsersTable.id eq uidRowId }) {
                        if (identity.phoneNumber != null) {
                            it[phoneE164] = identity.phoneNumber
                            it[phoneVerified] = true
                            it[requiresPhoneVerification] = false
                        }
                        if (identity.googleSubject != null && byUid[UsersTable.googleSub] == null) {
                            it[googleSub] = identity.googleSubject
                        }
                        if (identity.emailVerified && identity.email != null) {
                            it[email] = identity.email
                        }
                        if (byUid[UsersTable.avatarUrl].isNullOrBlank() && identity.avatarUrl != null) {
                            it[avatarUrl] = identity.avatarUrl
                        }
                        it[updatedAt] = now
                    }
                    return@transaction FirebaseAccountResolution.Resolved(uidRowId)
                }

                // Auto-link legacy account by verified phone number
                val byPhone = identity.phoneNumber?.let { verifiedPhone ->
                    UsersTable.selectAll().where { UsersTable.phoneE164 eq verifiedPhone }.firstOrNull()
                }
                if (byPhone != null) {
                    val existingUid = byPhone[UsersTable.firebaseUid]
                    if (existingUid != null && existingUid != identity.uid) {
                        return@transaction FirebaseAccountResolution.Conflict
                    }
                    if (byPhone[UsersTable.status] != "ACTIVE") {
                        return@transaction FirebaseAccountResolution.Locked
                    }
                    val rowId = byPhone[UsersTable.id]
                    UsersTable.update({ UsersTable.id eq rowId }) {
                        it[firebaseUid] = identity.uid
                        it[phoneVerified] = true
                        it[requiresPhoneVerification] = false
                        it[updatedAt] = now
                    }
                    return@transaction FirebaseAccountResolution.Resolved(rowId)
                }

                // Auto-link legacy Google account by google_sub or verified Google-origin email
                val byGoogle = identity.googleSubject?.let { sub ->
                    UsersTable.selectAll().where { UsersTable.googleSub eq sub }.firstOrNull()
                } ?: if (identity.emailVerified && identity.email != null) {
                    UsersTable.selectAll()
                        .where { (UsersTable.email eq identity.email) and (UsersTable.authProvider eq "GOOGLE") }
                        .firstOrNull()
                } else {
                    null
                }
                if (byGoogle != null) {
                    val existingUid = byGoogle[UsersTable.firebaseUid]
                    if (existingUid != null && existingUid != identity.uid) {
                        return@transaction FirebaseAccountResolution.Conflict
                    }
                    if (byGoogle[UsersTable.status] != "ACTIVE") {
                        return@transaction FirebaseAccountResolution.Locked
                    }
                    val rowId = byGoogle[UsersTable.id]
                    UsersTable.update({ UsersTable.id eq rowId }) {
                        it[firebaseUid] = identity.uid
                        if (identity.googleSubject != null && byGoogle[UsersTable.googleSub] == null) {
                            it[googleSub] = identity.googleSubject
                        }
                        if (identity.emailVerified && identity.email != null) {
                            it[email] = identity.email
                        }
                        if (byGoogle[UsersTable.avatarUrl].isNullOrBlank() && identity.avatarUrl != null) {
                            it[avatarUrl] = identity.avatarUrl
                        }
                        it[updatedAt] = now
                    }
                    return@transaction FirebaseAccountResolution.Resolved(rowId)
                }

                // New user registration
                val newId = UUID.randomUUID()
                val isPhoneOrigin = identity.signInProvider == "phone" || identity.phoneNumber != null
                val generatedHandle = uniqueHandleFor {
                    if (isPhoneOrigin) {
                        ProfileSanitizer.generatePhoneDefaultUsername()
                    } else {
                        ProfileSanitizer.generateGoogleDefaultUsername(identity.email ?: identity.displayName)
                    }
                }
                val defaultName = if (isPhoneOrigin) {
                    ProfileSanitizer.generatePhoneDefaultName()
                } else {
                    ProfileSanitizer.generateGoogleDefaultName(identity.displayName)
                }

                UsersTable.insert {
                    it[id] = newId
                    it[firebaseUid] = identity.uid
                    it[phoneE164] = identity.phoneNumber
                    it[googleSub] = identity.googleSubject
                    it[email] = if (identity.emailVerified) identity.email else null
                    it[displayName] = defaultName
                    it[handle] = generatedHandle
                    it[bio] = ""
                    it[dateOfBirth] = null
                    it[gender] = "PREFER_NOT_TO_SAY"
                    it[countryIso] = hintedCountry
                    it[authProvider] = if (isPhoneOrigin) "PHONE" else "GOOGLE"
                    it[phoneVerified] = identity.phoneNumber != null
                    it[requiresPhoneVerification] = false
                    it[avatarUrl] = if (isPhoneOrigin) null else identity.avatarUrl
                    it[backgroundUrlsJson] = "[]"
                    it[verifiedBadge] = false
                    it[role] = "USER"
                    it[status] = "ACTIVE"
                    it[createdAt] = now
                    it[updatedAt] = now
                }
                FirebaseAccountResolution.Resolved(newId)
            }

            val userId = when (resolution) {
                is FirebaseAccountResolution.Resolved -> resolution.userId
                FirebaseAccountResolution.Conflict -> {
                    AuditLogger.log(
                        eventType = "FIREBASE_UID_CONFLICT",
                        severity = "HIGH",
                        outcome = "REJECTED",
                        detail = "Conflicting Firebase UID link attempt",
                        deviceIdHash = deviceHash,
                        ipHash = ipHash
                    )
                    call.respond(HttpStatusCode.Conflict, ApiErrorResponse(code = "ACCOUNT_LINK_CONFLICT"))
                    return@post
                }
                FirebaseAccountResolution.Locked -> {
                    call.respond(HttpStatusCode.Forbidden, ApiErrorResponse(code = "ACCOUNT_LOCKED"))
                    return@post
                }
            }

            val session = tokenService.issueNewSession(
                userId = userId,
                deviceId = headers.deviceId,
                platform = headers.platform
            )
            AuditLogger.log(
                eventType = "FIREBASE_AUTH_SUCCESS",
                severity = "INFO",
                outcome = "AUTHENTICATED",
                detail = "Firebase session issued (${identity.signInProvider})",
                userId = userId,
                deviceIdHash = deviceHash,
                ipHash = ipHash
            )
            call.respond(
                HttpStatusCode.OK,
                AuthSessionResponse(
                    accessToken = session.accessToken,
                    refreshToken = session.refreshToken,
                    expiresInSeconds = session.expiresInSeconds,
                    user = session.user
                )
            )
        }

        post("/otp/send") {
            val (req, headers) = call.receiveVerifiedRequest<SendOtpRequest>(
                signatureVerifier = signatureVerifier,
                attestationVerifier = attestationVerifier,
                trustProxyHeaders = config.trustProxyHeaders
            ) ?: return@post

            val e164 = PhoneValidator.validateAndNormalize(req.countryIso, req.dialCode, req.phoneNumber)
            if (e164 == null) {
                call.respond(HttpStatusCode.BadRequest, ApiErrorResponse(code = "INVALID_PHONE"))
                return@post
            }

            val deviceHash = CryptoPrimitives.sha256Hex(headers.deviceId)
            val ipHash = CryptoPrimitives.sha256Hex(call.clientIpAddress(config.trustProxyHeaders))
            val phoneHash = CryptoPrimitives.sha256Hex(e164)

            val rlDecision = securityStore.checkAndIncrementOtpBuckets(
                deviceHash = deviceHash,
                ipHash = ipHash,
                phoneHash = phoneHash,
                maxPerHour = 2,
                windowSeconds = 3600L
            )
            if (!rlDecision.allowed) {
                AuditLogger.log(
                    eventType = "OTP_RATE_LIMITED",
                    severity = "MEDIUM",
                    outcome = "THROTTLED",
                    detail = "Exceeded 2/hr OTP limit",
                    deviceIdHash = deviceHash,
                    ipHash = ipHash
                )
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ApiErrorResponse(
                        code = "RATE_LIMITED",
                        message = "Error has occurred, try again",
                        retryAfterSeconds = rlDecision.retryAfterSeconds
                    )
                )
                return@post
            }

            val otp = CryptoPrimitives.generateNumericOtp(6)
            val otpHash = CryptoPrimitives.hashOtp(config.otpHashPepper, e164, otp)
            val now = Instant.now()

            transaction {
                OtpChallengesTable.update({
                    (OtpChallengesTable.phoneE164 eq e164) and (OtpChallengesTable.consumed eq false)
                }) {
                    it[consumed] = true
                }
                OtpChallengesTable.insert {
                    it[id] = UUID.randomUUID()
                    it[phoneE164] = e164
                    it[OtpChallengesTable.otpHash] = otpHash
                    it[attempts] = 0
                    it[consumed] = false
                    it[deviceIdHash] = deviceHash
                    it[OtpChallengesTable.ipHash] = ipHash
                    it[expiresAt] = now.plusSeconds(300L)
                    it[createdAt] = now
                }
            }

            when (smsService.sendOtp(e164, otp)) {
                SmsDispatchResult.Sent -> {
                    AuditLogger.log(
                        eventType = "OTP_SENT",
                        severity = "INFO",
                        outcome = "SENT",
                        detail = "Twilio OTP dispatched",
                        deviceIdHash = deviceHash,
                        ipHash = ipHash
                    )
                    call.respond(
                        HttpStatusCode.OK,
                        SendOtpResponse(
                            formattedPhone = e164,
                            resendCooldownSeconds = 30L,
                            expiresInSeconds = 300L
                        )
                    )
                }
                SmsDispatchResult.Failed -> {
                    AuditLogger.log(
                        eventType = "OTP_DISPATCH_FAILED",
                        severity = "HIGH",
                        outcome = "FAILED",
                        detail = "SMS provider failed",
                        deviceIdHash = deviceHash,
                        ipHash = ipHash
                    )
                    call.respond(HttpStatusCode.ServiceUnavailable, ApiErrorResponse(code = "SMS_UNAVAILABLE"))
                }
            }
        }

        post("/otp/verify") {
            val (req, headers) = call.receiveVerifiedRequest<VerifyOtpRequest>(
                signatureVerifier = signatureVerifier,
                attestationVerifier = attestationVerifier,
                trustProxyHeaders = config.trustProxyHeaders
            ) ?: return@post

            val e164 = PhoneValidator.validateAndNormalize(req.countryIso, req.dialCode, req.phoneNumber)
            val cleanCode = req.otpCode.trim()
            if (e164 == null || !cleanCode.matches(Regex("^[0-9]{6}$"))) {
                call.respond(HttpStatusCode.BadRequest, ApiErrorResponse(code = "INVALID_INPUT"))
                return@post
            }

            val deviceHash = CryptoPrimitives.sha256Hex(headers.deviceId)
            val ipHash = CryptoPrimitives.sha256Hex(call.clientIpAddress(config.trustProxyHeaders))
            val rl = securityStore.checkRateLimit("otp_verify:$deviceHash:$ipHash", limit = 10, windowSeconds = 900L)
            if (!rl.allowed) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ApiErrorResponse(code = "RATE_LIMITED", retryAfterSeconds = rl.retryAfterSeconds)
                )
                return@post
            }

            val expectedHash = CryptoPrimitives.hashOtp(config.otpHashPepper, e164, cleanCode)
            val normalizedIso = ProfileSanitizer.validateCountryIso(req.countryIso) ?: "KE"
            val now = Instant.now()

            val verifiedUserId: UUID? = transaction {
                val challenge = OtpChallengesTable.selectAll()
                    .where {
                        (OtpChallengesTable.phoneE164 eq e164) and (OtpChallengesTable.consumed eq false)
                    }
                    .orderBy(OtpChallengesTable.createdAt, SortOrder.DESC)
                    .firstOrNull() ?: return@transaction null

                val cid = challenge[OtpChallengesTable.id]
                val attempts = challenge[OtpChallengesTable.attempts]
                if (challenge[OtpChallengesTable.expiresAt].isBefore(now) || attempts >= 5) {
                    OtpChallengesTable.update({ OtpChallengesTable.id eq cid }) { it[consumed] = true }
                    return@transaction null
                }

                if (!CryptoPrimitives.constantTimeEquals(challenge[OtpChallengesTable.otpHash], expectedHash)) {
                    val nextAttempts = attempts + 1
                    OtpChallengesTable.update({ OtpChallengesTable.id eq cid }) {
                        it[OtpChallengesTable.attempts] = nextAttempts
                        if (nextAttempts >= 5) it[consumed] = true
                    }
                    return@transaction null
                }

                OtpChallengesTable.update({ OtpChallengesTable.id eq cid }) {
                    it[consumed] = true
                }

                val existingUser = UsersTable.selectAll()
                    .where { UsersTable.phoneE164 eq e164 }
                    .firstOrNull()

                if (existingUser != null) {
                    if (existingUser[UsersTable.status] != "ACTIVE") {
                        return@transaction null
                    }
                    UsersTable.update({ UsersTable.id eq existingUser[UsersTable.id] }) {
                        it[phoneVerified] = true
                        it[requiresPhoneVerification] = false
                        it[updatedAt] = now
                    }
                    existingUser[UsersTable.id]
                } else {
                    val newId = UUID.randomUUID()
                    val generatedHandle = uniqueHandleFor { ProfileSanitizer.generatePhoneDefaultUsername() }
                    UsersTable.insert {
                        it[id] = newId
                        it[phoneE164] = e164
                        it[googleSub] = null
                        it[email] = null
                        it[displayName] = ProfileSanitizer.generatePhoneDefaultName()
                        it[handle] = generatedHandle
                        it[bio] = ""
                        it[dateOfBirth] = null
                        it[gender] = "PREFER_NOT_TO_SAY"
                        it[countryIso] = normalizedIso
                        it[authProvider] = "PHONE"
                        it[phoneVerified] = true
                        it[requiresPhoneVerification] = false
                        it[avatarUrl] = null
                        it[backgroundUrlsJson] = "[]"
                        it[verifiedBadge] = false
                        it[role] = "USER"
                        it[status] = "ACTIVE"
                        it[createdAt] = now
                        it[updatedAt] = now
                    }
                    newId
                }
            }

            if (verifiedUserId == null) {
                AuditLogger.log(
                    eventType = "OTP_VERIFY_FAILED",
                    severity = "MEDIUM",
                    outcome = "REJECTED",
                    detail = "Invalid or expired OTP challenge",
                    deviceIdHash = deviceHash,
                    ipHash = ipHash
                )
                call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "OTP_INVALID"))
                return@post
            }

            val session = tokenService.issueNewSession(
                userId = verifiedUserId,
                deviceId = headers.deviceId,
                platform = headers.platform
            )
            AuditLogger.log(
                eventType = "OTP_VERIFY_SUCCESS",
                severity = "INFO",
                outcome = "AUTHENTICATED",
                detail = "Phone session issued",
                userId = verifiedUserId,
                deviceIdHash = deviceHash,
                ipHash = ipHash
            )
            call.respond(
                HttpStatusCode.OK,
                AuthSessionResponse(
                    accessToken = session.accessToken,
                    refreshToken = session.refreshToken,
                    expiresInSeconds = session.expiresInSeconds,
                    user = session.user
                )
            )
        }

        post("/google") {
            val (req, headers) = call.receiveVerifiedRequest<GoogleSignInRequest>(
                signatureVerifier = signatureVerifier,
                attestationVerifier = attestationVerifier,
                trustProxyHeaders = config.trustProxyHeaders
            ) ?: return@post

            val deviceHash = CryptoPrimitives.sha256Hex(headers.deviceId)
            val ipHash = CryptoPrimitives.sha256Hex(call.clientIpAddress(config.trustProxyHeaders))
            val rl = securityStore.checkRateLimit("google_auth:$deviceHash:$ipHash", limit = 15, windowSeconds = 900L)
            if (!rl.allowed) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ApiErrorResponse(code = "RATE_LIMITED", retryAfterSeconds = rl.retryAfterSeconds)
                )
                return@post
            }

            val identity = googleVerifier.verify(req.idToken, req.nonce)
            if (identity == null) {
                AuditLogger.log(
                    eventType = "GOOGLE_TOKEN_INVALID",
                    severity = "HIGH",
                    outcome = "REJECTED",
                    detail = "Google ID token verification failed",
                    deviceIdHash = deviceHash,
                    ipHash = ipHash
                )
                call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "INVALID_GOOGLE_TOKEN"))
                return@post
            }

            val hintedCountry = ProfileSanitizer.validateCountryIso(req.suggestedCountryIso) ?: "KE"
            val googleName = ProfileSanitizer.generateGoogleDefaultName(identity.displayName)
            val now = Instant.now()
            val userId: UUID? = transaction {
                val existing = UsersTable.selectAll()
                    .where { UsersTable.googleSub eq identity.subject }
                    .firstOrNull()

                if (existing != null) {
                    if (existing[UsersTable.status] != "ACTIVE") return@transaction null
                    // Preserve user-customized display name/bio/country while updating Google picture only if none uploaded
                    UsersTable.update({ UsersTable.id eq existing[UsersTable.id] }) {
                        it[email] = identity.email
                        if (existing[UsersTable.avatarUrl].isNullOrBlank()) {
                            it[avatarUrl] = identity.avatarUrl
                        }
                        it[updatedAt] = now
                    }
                    existing[UsersTable.id]
                } else {
                    val newId = UUID.randomUUID()
                    val generatedHandle = uniqueHandleFor {
                        ProfileSanitizer.generateGoogleDefaultUsername(identity.email ?: identity.displayName)
                    }
                    UsersTable.insert {
                        it[id] = newId
                        it[phoneE164] = null
                        it[googleSub] = identity.subject
                        it[email] = identity.email
                        it[displayName] = googleName
                        it[handle] = generatedHandle
                        it[bio] = ""
                        it[dateOfBirth] = null
                        it[gender] = "PREFER_NOT_TO_SAY"
                        it[countryIso] = hintedCountry
                        it[authProvider] = "GOOGLE"
                        it[phoneVerified] = false
                        it[requiresPhoneVerification] = false
                        it[avatarUrl] = identity.avatarUrl
                        it[backgroundUrlsJson] = "[]"
                        it[verifiedBadge] = false
                        it[role] = "USER"
                        it[status] = "ACTIVE"
                        it[createdAt] = now
                        it[updatedAt] = now
                    }
                    newId
                }
            }

            if (userId == null) {
                call.respond(HttpStatusCode.Forbidden, ApiErrorResponse(code = "ACCOUNT_LOCKED"))
                return@post
            }

            val session = tokenService.issueNewSession(
                userId = userId,
                deviceId = headers.deviceId,
                platform = headers.platform
            )
            AuditLogger.log(
                eventType = "GOOGLE_AUTH_SUCCESS",
                severity = "INFO",
                outcome = "AUTHENTICATED",
                detail = "Google session issued",
                userId = userId,
                deviceIdHash = deviceHash,
                ipHash = ipHash
            )
            call.respond(
                HttpStatusCode.OK,
                AuthSessionResponse(
                    accessToken = session.accessToken,
                    refreshToken = session.refreshToken,
                    expiresInSeconds = session.expiresInSeconds,
                    user = session.user
                )
            )
        }

        post("/refresh") {
            val (req, headers) = call.receiveVerifiedRequest<RefreshTokenRequest>(
                signatureVerifier = signatureVerifier,
                attestationVerifier = attestationVerifier,
                trustProxyHeaders = config.trustProxyHeaders
            ) ?: return@post

            if (req.refreshToken.length < 24) {
                call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "INVALID_REFRESH"))
                return@post
            }

            val ipHash = CryptoPrimitives.sha256Hex(call.clientIpAddress(config.trustProxyHeaders))
            val deviceHash = CryptoPrimitives.sha256Hex(headers.deviceId)
            val rl = securityStore.checkRateLimit("refresh:$deviceHash:$ipHash", limit = 30, windowSeconds = 900L)
            if (!rl.allowed) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ApiErrorResponse(code = "RATE_LIMITED", retryAfterSeconds = rl.retryAfterSeconds)
                )
                return@post
            }

            when (val outcome = tokenService.rotateRefreshToken(req.refreshToken, headers.deviceId, headers.platform, ipHash)) {
                is RefreshOutcome.Rotated -> {
                    call.respond(
                        HttpStatusCode.OK,
                        AuthSessionResponse(
                            accessToken = outcome.tokenPair.accessToken,
                            refreshToken = outcome.tokenPair.refreshToken,
                            expiresInSeconds = outcome.tokenPair.expiresInSeconds,
                            user = outcome.tokenPair.user
                        )
                    )
                }
                is RefreshOutcome.Rejected -> {
                    call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "REFRESH_REJECTED"))
                }
            }
        }

        authenticate("telefam-jwt") {
            post("/phone/link/send") {
                val (req, headers) = call.receiveVerifiedRequest<SendOtpRequest>(
                    signatureVerifier = signatureVerifier,
                    attestationVerifier = attestationVerifier,
                    trustProxyHeaders = config.trustProxyHeaders
                ) ?: return@post

                val principal = call.principal<JWTPrincipal>()
                val userId = principal?.subject?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                val sid = principal?.getClaim("sid", String::class)?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                val did = principal?.getClaim("did", String::class).orEmpty()
                val deviceHash = CryptoPrimitives.sha256Hex(headers.deviceId)

                if (userId == null || sid == null ||
                    !CryptoPrimitives.constantTimeEquals(did, deviceHash) ||
                    !tokenService.isSessionActive(sid)
                ) {
                    call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "UNAUTHORIZED"))
                    return@post
                }

                val e164 = PhoneValidator.validateAndNormalize(req.countryIso, req.dialCode, req.phoneNumber)
                if (e164 == null) {
                    call.respond(HttpStatusCode.BadRequest, ApiErrorResponse(code = "INVALID_PHONE"))
                    return@post
                }

                val ipHash = CryptoPrimitives.sha256Hex(call.clientIpAddress(config.trustProxyHeaders))
                val phoneHash = CryptoPrimitives.sha256Hex(e164)
                val rlDecision = securityStore.checkAndIncrementOtpBuckets(
                    deviceHash = deviceHash,
                    ipHash = ipHash,
                    phoneHash = phoneHash,
                    maxPerHour = 2,
                    windowSeconds = 3600L
                )
                if (!rlDecision.allowed) {
                    call.respond(
                        HttpStatusCode.TooManyRequests,
                        ApiErrorResponse(
                            code = "RATE_LIMITED",
                            message = "Error has occurred, try again",
                            retryAfterSeconds = rlDecision.retryAfterSeconds
                        )
                    )
                    return@post
                }

                val otp = CryptoPrimitives.generateNumericOtp(6)
                val otpHash = CryptoPrimitives.hashOtp(config.otpHashPepper, e164, otp)
                val now = Instant.now()

                transaction {
                    OtpChallengesTable.update({
                        (OtpChallengesTable.phoneE164 eq e164) and (OtpChallengesTable.consumed eq false)
                    }) {
                        it[consumed] = true
                    }
                    OtpChallengesTable.insert {
                        it[id] = UUID.randomUUID()
                        it[phoneE164] = e164
                        it[OtpChallengesTable.otpHash] = otpHash
                        it[attempts] = 0
                        it[consumed] = false
                        it[deviceIdHash] = deviceHash
                        it[OtpChallengesTable.ipHash] = ipHash
                        it[expiresAt] = now.plusSeconds(300L)
                        it[createdAt] = now
                    }
                }

                when (smsService.sendOtp(e164, otp)) {
                    SmsDispatchResult.Sent -> call.respond(
                        HttpStatusCode.OK,
                        SendOtpResponse(formattedPhone = e164, resendCooldownSeconds = 30L, expiresInSeconds = 300L)
                    )
                    SmsDispatchResult.Failed -> call.respond(
                        HttpStatusCode.ServiceUnavailable,
                        ApiErrorResponse(code = "SMS_UNAVAILABLE")
                    )
                }
            }

            post("/phone/link/verify") {
                val (req, headers) = call.receiveVerifiedRequest<VerifyOtpRequest>(
                    signatureVerifier = signatureVerifier,
                    attestationVerifier = attestationVerifier,
                    trustProxyHeaders = config.trustProxyHeaders
                ) ?: return@post

                val principal = call.principal<JWTPrincipal>()
                val userId = principal?.subject?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                val sid = principal?.getClaim("sid", String::class)?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                val did = principal?.getClaim("did", String::class).orEmpty()
                val deviceHash = CryptoPrimitives.sha256Hex(headers.deviceId)
                val ipHash = CryptoPrimitives.sha256Hex(call.clientIpAddress(config.trustProxyHeaders))

                if (userId == null || sid == null ||
                    !CryptoPrimitives.constantTimeEquals(did, deviceHash) ||
                    !tokenService.isSessionActive(sid)
                ) {
                    call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "UNAUTHORIZED"))
                    return@post
                }

                val rl = securityStore.checkRateLimit("phone_link_verify:$userId:$ipHash", limit = 10, windowSeconds = 900L)
                if (!rl.allowed) {
                    call.respond(
                        HttpStatusCode.TooManyRequests,
                        ApiErrorResponse(code = "RATE_LIMITED", retryAfterSeconds = rl.retryAfterSeconds)
                    )
                    return@post
                }

                val e164 = PhoneValidator.validateAndNormalize(req.countryIso, req.dialCode, req.phoneNumber)
                val cleanCode = req.otpCode.trim()
                if (e164 == null || !cleanCode.matches(Regex("^[0-9]{6}$"))) {
                    call.respond(HttpStatusCode.BadRequest, ApiErrorResponse(code = "INVALID_INPUT"))
                    return@post
                }

                val expectedHash = CryptoPrimitives.hashOtp(config.otpHashPepper, e164, cleanCode)
                val normalizedIso = ProfileSanitizer.validateCountryIso(req.countryIso) ?: "KE"
                val now = Instant.now()

                val updatedProfile = transaction {
                    val challenge = OtpChallengesTable.selectAll()
                        .where { (OtpChallengesTable.phoneE164 eq e164) and (OtpChallengesTable.consumed eq false) }
                        .orderBy(OtpChallengesTable.createdAt, SortOrder.DESC)
                        .firstOrNull() ?: return@transaction null

                    val cid = challenge[OtpChallengesTable.id]
                    val attempts = challenge[OtpChallengesTable.attempts]
                    if (challenge[OtpChallengesTable.expiresAt].isBefore(now) || attempts >= 5) {
                        OtpChallengesTable.update({ OtpChallengesTable.id eq cid }) { it[consumed] = true }
                        return@transaction null
                    }
                    if (!CryptoPrimitives.constantTimeEquals(challenge[OtpChallengesTable.otpHash], expectedHash)) {
                        OtpChallengesTable.update({ OtpChallengesTable.id eq cid }) {
                            it[OtpChallengesTable.attempts] = attempts + 1
                            if (attempts + 1 >= 5) it[consumed] = true
                        }
                        return@transaction null
                    }

                    val phoneTakenByOther = UsersTable.selectAll()
                        .where { (UsersTable.phoneE164 eq e164) and (UsersTable.id neq userId) }
                        .any()
                    if (phoneTakenByOther) {
                        return@transaction null
                    }

                    OtpChallengesTable.update({ OtpChallengesTable.id eq cid }) { it[consumed] = true }
                    UsersTable.update({ UsersTable.id eq userId }) {
                        it[phoneE164] = e164
                        it[countryIso] = normalizedIso
                        it[phoneVerified] = true
                        it[requiresPhoneVerification] = false
                        it[updatedAt] = now
                    }
                    val row = UsersTable.selectAll().where { UsersTable.id eq userId }.firstOrNull()
                        ?: return@transaction null
                    TokenService.toUserProfileDto(row, tokenService.mediaUrlSigner)
                }

                if (updatedProfile == null) {
                    call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "OTP_INVALID"))
                    return@post
                }

                AuditLogger.log(
                    eventType = "PHONE_LINK_VERIFIED",
                    severity = "INFO",
                    outcome = "VERIFIED",
                    detail = "User phone verified & linked",
                    userId = userId,
                    deviceIdHash = deviceHash,
                    ipHash = ipHash
                )
                call.respond(HttpStatusCode.OK, updatedProfile)
            }

            post("/firebase/link-phone") {
                val (req, headers) = call.receiveVerifiedRequest<FirebasePhoneLinkRequest>(
                    signatureVerifier = signatureVerifier,
                    attestationVerifier = attestationVerifier,
                    trustProxyHeaders = config.trustProxyHeaders
                ) ?: return@post

                val principal = call.principal<JWTPrincipal>()
                val userId = principal?.subject?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                val sid = principal?.getClaim("sid", String::class)?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                val did = principal?.getClaim("did", String::class).orEmpty()
                val deviceHash = CryptoPrimitives.sha256Hex(headers.deviceId)
                val ipHash = CryptoPrimitives.sha256Hex(call.clientIpAddress(config.trustProxyHeaders))

                if (userId == null || sid == null ||
                    !CryptoPrimitives.constantTimeEquals(did, deviceHash) ||
                    !tokenService.isSessionActive(sid)
                ) {
                    call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "UNAUTHORIZED"))
                    return@post
                }

                val rl = securityStore.checkRateLimit("firebase_phone_link:$userId:$ipHash", limit = 10, windowSeconds = 900L)
                if (!rl.allowed) {
                    call.respond(
                        HttpStatusCode.TooManyRequests,
                        ApiErrorResponse(code = "RATE_LIMITED", retryAfterSeconds = rl.retryAfterSeconds)
                    )
                    return@post
                }

                val verified = firebaseVerifier.verify(req.firebaseIdToken)
                val verifiedPhone = verified?.phoneNumber
                if (verified == null || verifiedPhone.isNullOrBlank()) {
                    call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "INVALID_FIREBASE_TOKEN"))
                    return@post
                }

                val normalizedIso = req.countryIso?.let { ProfileSanitizer.validateCountryIso(it) }
                val now = Instant.now()

                val updatedProfile = transaction {
                    val userRow = UsersTable.selectAll()
                        .where { UsersTable.id eq userId }
                        .firstOrNull() ?: return@transaction null
                    if (userRow[UsersTable.status] != "ACTIVE") return@transaction null

                    val existingUid = userRow[UsersTable.firebaseUid]
                    if (existingUid != null && existingUid != verified.uid) {
                        return@transaction null
                    }
                    val uidTakenByOther = existingUid == null && UsersTable.selectAll()
                        .where { (UsersTable.firebaseUid eq verified.uid) and (UsersTable.id neq userId) }
                        .any()
                    if (uidTakenByOther) {
                        return@transaction null
                    }
                    val phoneTakenByOther = UsersTable.selectAll()
                        .where { (UsersTable.phoneE164 eq verifiedPhone) and (UsersTable.id neq userId) }
                        .any()
                    if (phoneTakenByOther) {
                        return@transaction null
                    }

                    UsersTable.update({ UsersTable.id eq userId }) {
                        it[firebaseUid] = verified.uid
                        it[phoneE164] = verifiedPhone
                        if (normalizedIso != null) {
                            it[countryIso] = normalizedIso
                        }
                        it[phoneVerified] = true
                        it[requiresPhoneVerification] = false
                        it[updatedAt] = now
                    }
                    val updated = UsersTable.selectAll().where { UsersTable.id eq userId }.firstOrNull()
                        ?: return@transaction null
                    TokenService.toUserProfileDto(updated, tokenService.mediaUrlSigner)
                }

                if (updatedProfile == null) {
                    call.respond(HttpStatusCode.Conflict, ApiErrorResponse(code = "PHONE_LINK_FAILED"))
                    return@post
                }

                AuditLogger.log(
                    eventType = "FIREBASE_PHONE_LINK_VERIFIED",
                    severity = "INFO",
                    outcome = "VERIFIED",
                    detail = "User phone verified & linked via Firebase",
                    userId = userId,
                    deviceIdHash = deviceHash,
                    ipHash = ipHash
                )
                call.respond(HttpStatusCode.OK, updatedProfile)
            }

            post("/logout") {
                val headers = call.verifyAttestedSignedHeadersOnly(
                    signatureVerifier = signatureVerifier,
                    attestationVerifier = attestationVerifier,
                    trustProxyHeaders = config.trustProxyHeaders
                ) ?: return@post

                val principal = call.principal<JWTPrincipal>()
                val sid = principal?.getClaim("sid", String::class)?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                val sub = principal?.subject?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                val tokenDeviceHash = principal?.getClaim("did", String::class).orEmpty()
                val headerDeviceHash = CryptoPrimitives.sha256Hex(headers.deviceId)
                val ipHash = CryptoPrimitives.sha256Hex(call.clientIpAddress(config.trustProxyHeaders))

                if (sid == null || sub == null || !CryptoPrimitives.constantTimeEquals(tokenDeviceHash, headerDeviceHash)) {
                    call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "UNAUTHORIZED"))
                    return@post
                }
                val rl = securityStore.checkRateLimit("logout:$sub:$ipHash", limit = 20, windowSeconds = 900L)
                if (!rl.allowed) {
                    call.respond(HttpStatusCode.TooManyRequests, ApiErrorResponse(code = "RATE_LIMITED", retryAfterSeconds = rl.retryAfterSeconds))
                    return@post
                }

                tokenService.revokeFamily(sid, "USER_LOGOUT")
                AuditLogger.log(
                    eventType = "LOGOUT",
                    severity = "INFO",
                    outcome = "REVOKED",
                    detail = "Session revoked by user",
                    userId = sub,
                    deviceIdHash = headerDeviceHash,
                    ipHash = ipHash
                )
                call.respond(HttpStatusCode.OK, mapOf("ok" to true))
            }
        }
    }
}
