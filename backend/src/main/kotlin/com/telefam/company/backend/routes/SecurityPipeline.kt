package com.telefam.company.backend.routes

import com.telefam.company.backend.config.BackendConfig
import com.telefam.company.backend.models.ApiErrorResponse
import com.telefam.company.backend.security.AttestationOutcome
import com.telefam.company.backend.security.AttestationVerifier
import com.telefam.company.backend.security.AuditLogger
import com.telefam.company.backend.security.CryptoPrimitives
import com.telefam.company.backend.security.RequestSignatureVerifier
import com.telefam.company.backend.security.SecurityStore
import com.telefam.company.backend.security.SignatureVerificationResult
import com.telefam.company.backend.security.SignedRequestHeaders
import com.telefam.company.backend.services.TokenService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.principal
import io.ktor.server.plugins.origin
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import kotlinx.serialization.json.Json
import java.util.UUID

@PublishedApi
internal val strictJson = Json {
    ignoreUnknownKeys = false
    isLenient = false
}

const val MAX_JSON_BODY_BYTES = 64 * 1024

fun ApplicationCall.clientIpAddress(trustProxyHeaders: Boolean): String {
    if (trustProxyHeaders) {
        val forwarded = request.headers["X-Forwarded-For"]?.split(",")?.lastOrNull()?.trim()
        if (!forwarded.isNullOrEmpty() && forwarded.length <= 64) {
            return forwarded
        }
    }
    return request.origin.remoteAddress
}

suspend fun ApplicationCall.receiveBoundedText(maxBytes: Int = MAX_JSON_BODY_BYTES): String? {
    val contentLen = request.headers["Content-Length"]?.toLongOrNull()
    if (contentLen != null && contentLen > maxBytes) {
        return null
    }
    val text = receiveText()
    return if (text.toByteArray(Charsets.UTF_8).size > maxBytes) null else text
}

suspend inline fun <reified T> ApplicationCall.receiveVerifiedRequest(
    signatureVerifier: RequestSignatureVerifier,
    attestationVerifier: AttestationVerifier,
    trustProxyHeaders: Boolean = false,
    requireSignature: Boolean = true
): Pair<T, SignedRequestHeaders>? {
    val deviceId = request.headers["X-Telefam-Device-Id"].orEmpty()
    val timestamp = request.headers["X-Telefam-Timestamp"]?.toLongOrNull() ?: 0L
    val nonce = request.headers["X-Telefam-Nonce"].orEmpty()
    val signature = request.headers["X-Telefam-Signature"].orEmpty()
    val platform = request.headers["X-Telefam-Platform"].orEmpty()
    val tamperFlags = request.headers["X-Telefam-Tamper-Flags"]?.toIntOrNull() ?: -1
    val attestation = request.headers["X-Telefam-Attestation"]

    val headers = SignedRequestHeaders(
        deviceId = deviceId,
        timestampSeconds = timestamp,
        nonce = nonce,
        signatureHex = signature,
        platform = platform,
        tamperFlags = tamperFlags,
        attestationToken = attestation
    )

    val rawBody = receiveBoundedText()
    if (rawBody == null) {
        respond(
            HttpStatusCode.PayloadTooLarge,
            ApiErrorResponse(code = "PAYLOAD_TOO_LARGE", message = "Error has occurred, try again")
        )
        return null
    }
    val bodyBytes = rawBody.toByteArray(Charsets.UTF_8)
    val ipHash = CryptoPrimitives.sha256Hex(clientIpAddress(trustProxyHeaders))
    val deviceHash = CryptoPrimitives.sha256Hex(deviceId)

    when (val attResult = attestationVerifier.verify(platform, tamperFlags, attestation, nonce)) {
        is AttestationOutcome.Blocked -> {
            AuditLogger.log(
                eventType = "DEVICE_ATTESTATION_BLOCKED",
                severity = "HIGH",
                outcome = "BLOCKED",
                detail = attResult.reason,
                deviceIdHash = deviceHash,
                ipHash = ipHash
            )
            respond(
                HttpStatusCode.Forbidden,
                ApiErrorResponse(code = "DEVICE_BLOCKED", message = "Error has occurred, try again")
            )
            return null
        }
        AttestationOutcome.Trusted -> Unit
    }

    if (requireSignature) {
        when (val sigResult = signatureVerifier.verify(headers, request.httpMethod.value, request.path(), bodyBytes)) {
            is SignatureVerificationResult.Rejected -> {
                AuditLogger.log(
                    eventType = "REQUEST_SIGNATURE_REJECTED",
                    severity = "HIGH",
                    outcome = "REJECTED",
                    detail = sigResult.reason,
                    deviceIdHash = deviceHash,
                    ipHash = ipHash
                )
                respond(
                    HttpStatusCode.Unauthorized,
                    ApiErrorResponse(code = "INVALID_SIGNATURE", message = "Error has occurred, try again")
                )
                return null
            }
            SignatureVerificationResult.Valid -> Unit
        }
    }

    val payload = runCatching {
        strictJson.decodeFromString<T>(rawBody)
    }.getOrElse {
        respond(
            HttpStatusCode.BadRequest,
            ApiErrorResponse(code = "INVALID_INPUT", message = "Error has occurred, try again")
        )
        return null
    }

    return payload to headers
}

suspend fun ApplicationCall.verifyAttestedSignedHeadersOnly(
    signatureVerifier: RequestSignatureVerifier,
    attestationVerifier: AttestationVerifier,
    trustProxyHeaders: Boolean = false
): SignedRequestHeaders? {
    val deviceId = request.headers["X-Telefam-Device-Id"].orEmpty()
    val timestamp = request.headers["X-Telefam-Timestamp"]?.toLongOrNull() ?: 0L
    val nonce = request.headers["X-Telefam-Nonce"].orEmpty()
    val signature = request.headers["X-Telefam-Signature"].orEmpty()
    val platform = request.headers["X-Telefam-Platform"].orEmpty()
    val tamperFlags = request.headers["X-Telefam-Tamper-Flags"]?.toIntOrNull() ?: -1
    val attestation = request.headers["X-Telefam-Attestation"]

    val headers = SignedRequestHeaders(
        deviceId = deviceId,
        timestampSeconds = timestamp,
        nonce = nonce,
        signatureHex = signature,
        platform = platform,
        tamperFlags = tamperFlags,
        attestationToken = attestation
    )

    val ipHash = CryptoPrimitives.sha256Hex(clientIpAddress(trustProxyHeaders))
    val deviceHash = CryptoPrimitives.sha256Hex(deviceId)

    when (val attResult = attestationVerifier.verify(platform, tamperFlags, attestation, nonce)) {
        is AttestationOutcome.Blocked -> {
            AuditLogger.log(
                eventType = "DEVICE_ATTESTATION_BLOCKED",
                severity = "HIGH",
                outcome = "BLOCKED",
                detail = attResult.reason,
                deviceIdHash = deviceHash,
                ipHash = ipHash
            )
            respond(
                HttpStatusCode.Forbidden,
                ApiErrorResponse(code = "DEVICE_BLOCKED", message = "Error has occurred, try again")
            )
            return null
        }
        AttestationOutcome.Trusted -> Unit
    }

    when (val sigResult = signatureVerifier.verify(headers, request.httpMethod.value, request.path(), ByteArray(0))) {
        is SignatureVerificationResult.Rejected -> {
            AuditLogger.log(
                eventType = "REQUEST_SIGNATURE_REJECTED",
                severity = "HIGH",
                outcome = "REJECTED",
                detail = sigResult.reason,
                deviceIdHash = deviceHash,
                ipHash = ipHash
            )
            respond(
                HttpStatusCode.Unauthorized,
                ApiErrorResponse(code = "INVALID_SIGNATURE", message = "Error has occurred, try again")
            )
            return null
        }
        SignatureVerificationResult.Valid -> return headers
    }
}

internal suspend fun ApplicationCall.authorizeAuthenticatedCall(
    config: BackendConfig,
    securityStore: SecurityStore,
    signatureVerifier: RequestSignatureVerifier,
    attestationVerifier: AttestationVerifier,
    tokenService: TokenService,
    bodyBytes: ByteArray = ByteArray(0),
    rateLimitBucketPrefix: String,
    rateLimitMax: Int,
    rateLimitWindowSeconds: Long
): Triple<UUID, SignedRequestHeaders, String>? {
    val deviceId = request.headers["X-Telefam-Device-Id"].orEmpty()
    val timestamp = request.headers["X-Telefam-Timestamp"]?.toLongOrNull() ?: 0L
    val nonce = request.headers["X-Telefam-Nonce"].orEmpty()
    val signature = request.headers["X-Telefam-Signature"].orEmpty()
    val platform = request.headers["X-Telefam-Platform"].orEmpty()
    val tamperFlags = request.headers["X-Telefam-Tamper-Flags"]?.toIntOrNull() ?: -1
    val attestation = request.headers["X-Telefam-Attestation"]

    val headers = SignedRequestHeaders(
        deviceId = deviceId,
        timestampSeconds = timestamp,
        nonce = nonce,
        signatureHex = signature,
        platform = platform,
        tamperFlags = tamperFlags,
        attestationToken = attestation
    )

    val ipHash = CryptoPrimitives.sha256Hex(clientIpAddress(config.trustProxyHeaders))
    val deviceHash = CryptoPrimitives.sha256Hex(deviceId)

    when (val attResult = attestationVerifier.verify(platform, tamperFlags, attestation, nonce)) {
        is AttestationOutcome.Blocked -> {
            AuditLogger.log(
                eventType = "DEVICE_ATTESTATION_BLOCKED",
                severity = "HIGH",
                outcome = "BLOCKED",
                detail = attResult.reason,
                deviceIdHash = deviceHash,
                ipHash = ipHash
            )
            respond(HttpStatusCode.Forbidden, ApiErrorResponse(code = "DEVICE_BLOCKED"))
            return null
        }
        AttestationOutcome.Trusted -> Unit
    }

    when (val sigResult = signatureVerifier.verify(headers, request.httpMethod.value, request.path(), bodyBytes)) {
        is SignatureVerificationResult.Rejected -> {
            AuditLogger.log(
                eventType = "REQUEST_SIGNATURE_REJECTED",
                severity = "HIGH",
                outcome = "REJECTED",
                detail = sigResult.reason,
                deviceIdHash = deviceHash,
                ipHash = ipHash
            )
            respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "INVALID_SIGNATURE"))
            return null
        }
        SignatureVerificationResult.Valid -> Unit
    }

    val principal = principal<JWTPrincipal>()
    val userId = principal?.subject?.let { runCatching { UUID.fromString(it) }.getOrNull() }
    val sid = principal?.getClaim("sid", String::class)?.let { runCatching { UUID.fromString(it) }.getOrNull() }
    val did = principal?.getClaim("did", String::class).orEmpty()

    if (userId == null || sid == null ||
        !CryptoPrimitives.constantTimeEquals(did, deviceHash) ||
        !tokenService.isSessionActive(sid)
    ) {
        respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "UNAUTHORIZED"))
        return null
    }

    val rl = securityStore.checkRateLimit("$rateLimitBucketPrefix:$userId:$deviceHash:$ipHash", rateLimitMax, rateLimitWindowSeconds)
    if (!rl.allowed) {
        respond(
            HttpStatusCode.TooManyRequests,
            ApiErrorResponse(code = "RATE_LIMITED", retryAfterSeconds = rl.retryAfterSeconds)
        )
        return null
    }

    return Triple(userId, headers, ipHash)
}
