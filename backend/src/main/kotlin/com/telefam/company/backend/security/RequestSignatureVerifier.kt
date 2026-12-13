package com.telefam.company.backend.security

import com.telefam.company.backend.config.BackendConfig
import java.time.Instant
import kotlin.math.abs

data class SignedRequestHeaders(
    val deviceId: String,
    val timestampSeconds: Long,
    val nonce: String,
    val signatureHex: String,
    val platform: String,
    val tamperFlags: Int,
    val attestationToken: String?
)

sealed interface SignatureVerificationResult {
    data object Valid : SignatureVerificationResult
    data class Rejected(val reason: String) : SignatureVerificationResult
}

class RequestSignatureVerifier(
    private val config: BackendConfig,
    private val securityStore: SecurityStore,
    private val clockEpochSeconds: () -> Long = { Instant.now().epochSecond }
) {
    fun deriveDeviceKey(deviceId: String): ByteArray {
        val hex = CryptoPrimitives.hmacSha256Hex(
            config.hmacRequestKey,
            "telefam-device-v1|$deviceId".toByteArray(Charsets.UTF_8)
        )
        return hex.toByteArray(Charsets.UTF_8)
    }

    fun computeExpectedSignature(
        deviceId: String,
        method: String,
        path: String,
        timestampSeconds: Long,
        nonce: String,
        bodyBytes: ByteArray
    ): String {
        val bodyHash = CryptoPrimitives.sha256Hex(bodyBytes)
        val canonical = "$method\n$path\n$timestampSeconds\n$nonce\n$deviceId\n$bodyHash"
        return CryptoPrimitives.hmacSha256Hex(
            deriveDeviceKey(deviceId),
            canonical.toByteArray(Charsets.UTF_8)
        )
    }

    fun verify(
        headers: SignedRequestHeaders,
        method: String,
        path: String,
        bodyBytes: ByteArray
    ): SignatureVerificationResult {
        if (headers.deviceId.length !in 16..128 || !headers.deviceId.matches(Regex("^[A-Za-z0-9_.:-]+$"))) {
            return SignatureVerificationResult.Rejected("invalid_device_id")
        }
        if (headers.nonce.length !in 16..128 || !headers.nonce.matches(Regex("^[A-Za-z0-9_.:-]+$"))) {
            return SignatureVerificationResult.Rejected("invalid_nonce")
        }
        val now = clockEpochSeconds()
        if (abs(now - headers.timestampSeconds) > 300L) {
            return SignatureVerificationResult.Rejected("timestamp_expired")
        }
        if (!securityStore.consumeNonceIfFresh("${headers.deviceId}:${headers.nonce}", 360L)) {
            return SignatureVerificationResult.Rejected("nonce_replayed")
        }
        if (!config.enforceHmacSignatures && headers.signatureHex.isBlank()) {
            return SignatureVerificationResult.Valid
        }
        val expected = computeExpectedSignature(
            deviceId = headers.deviceId,
            method = method,
            path = path,
            timestampSeconds = headers.timestampSeconds,
            nonce = headers.nonce,
            bodyBytes = bodyBytes
        )
        if (!CryptoPrimitives.constantTimeEquals(expected, headers.signatureHex.lowercase())) {
            return SignatureVerificationResult.Rejected("signature_mismatch")
        }
        return SignatureVerificationResult.Valid
    }
}
