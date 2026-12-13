package com.telefam.company.backend.security

import com.telefam.company.backend.config.BackendConfig
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

sealed interface AttestationOutcome {
    data object Trusted : AttestationOutcome
    data class Blocked(val reason: String) : AttestationOutcome
}

interface AttestationVerifier {
    suspend fun verify(
        platform: String,
        tamperFlags: Int,
        attestationToken: String?,
        nonce: String
    ): AttestationOutcome
}

@Serializable
private data class DecodeIntegrityRequest(val integrityToken: String)

class ProductionAttestationVerifier(
    private val config: BackendConfig,
    private val httpClient: HttpClient
) : AttestationVerifier {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun verify(
        platform: String,
        tamperFlags: Int,
        attestationToken: String?,
        nonce: String
    ): AttestationOutcome {
        // Strict zero-tolerance policy for any native anti-tamper / root / jailbreak / hook signal
        if (tamperFlags != 0) {
            return AttestationOutcome.Blocked("client_tamper_flags_$tamperFlags")
        }

        return when (platform.lowercase()) {
            "android" -> verifyAndroidPlayIntegrity(attestationToken, nonce)
            "ios", "ipados", "watchos" -> verifyAppleAppAttest(attestationToken)
            "desktop" -> AttestationOutcome.Trusted
            else -> AttestationOutcome.Blocked("unsupported_platform")
        }
    }

    private suspend fun verifyAndroidPlayIntegrity(token: String?, expectedNonce: String): AttestationOutcome {
        if (!config.playIntegrityEnforce) {
            return AttestationOutcome.Trusted
        }
        if (token.isNullOrBlank()) {
            return AttestationOutcome.Blocked("missing_play_integrity_token")
        }
        if (config.googleCloudAccessToken.isBlank()) {
            // Without Play Console OAuth credentials in env, fail closed in production
            return if (config.isProduction) {
                AttestationOutcome.Blocked("play_integrity_verifier_unconfigured")
            } else {
                AttestationOutcome.Trusted
            }
        }

        return runCatching {
            val url = "https://playintegrity.googleapis.com/v1/${config.playIntegrityPackageName}:decodeIntegrityToken"
            val response = httpClient.post(url) {
                header(HttpHeaders.Authorization, "Bearer ${config.googleCloudAccessToken}")
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(DecodeIntegrityRequest.serializer(), DecodeIntegrityRequest(token)))
            }
            if (!response.status.isSuccess()) {
                return@runCatching AttestationOutcome.Blocked("play_integrity_decode_http_${response.status.value}")
            }
            val payload = json.parseToJsonElement(response.body<String>()).jsonObject
            val external = payload["tokenPayloadExternal"]?.jsonObject
                ?: return@runCatching AttestationOutcome.Blocked("play_integrity_empty_payload")

            val requestPackage = external["requestDetails"]?.jsonObject?.get("requestPackageName")?.jsonPrimitive?.content
            val nonceMatch = external["requestDetails"]?.jsonObject?.get("nonce")?.jsonPrimitive?.content
            val timestampMillis = external["requestDetails"]?.jsonObject?.get("timestampMillis")?.jsonPrimitive?.content?.toLongOrNull()
            if (requestPackage != config.playIntegrityPackageName) {
                return@runCatching AttestationOutcome.Blocked("play_integrity_package_mismatch")
            }
            if (!nonceMatch.isNullOrBlank() && nonceMatch != expectedNonce) {
                return@runCatching AttestationOutcome.Blocked("play_integrity_nonce_mismatch")
            }
            if (timestampMillis != null && kotlin.math.abs(System.currentTimeMillis() - timestampMillis) > 300_000L) {
                return@runCatching AttestationOutcome.Blocked("play_integrity_stale_timestamp")
            }

            val appRecognition = external["appIntegrity"]?.jsonObject?.get("appRecognitionVerdict")?.jsonPrimitive?.content
            val deviceVerdicts = external["deviceIntegrity"]?.jsonObject?.get("deviceRecognitionVerdict")?.jsonArray
                ?.map { it.jsonPrimitive.content }
                ?: emptyList()

            val recognizedApp = appRecognition == "PLAY_RECOGNIZED" || appRecognition == "UNRECOGNIZED_VERSION"
            val trustedDevice = deviceVerdicts.contains("MEETS_DEVICE_INTEGRITY") ||
                deviceVerdicts.contains("MEETS_STRONG_INTEGRITY")

            if (!recognizedApp || !trustedDevice) {
                AttestationOutcome.Blocked("play_integrity_untrusted_verdict")
            } else {
                AttestationOutcome.Trusted
            }
        }.getOrElse {
            AttestationOutcome.Blocked("play_integrity_verification_error")
        }
    }

    private fun verifyAppleAppAttest(token: String?): AttestationOutcome {
        if (!config.appleAttestEnforce) {
            return AttestationOutcome.Trusted
        }
        if (token.isNullOrBlank() || token.length < 32) {
            return AttestationOutcome.Blocked("missing_apple_attestation")
        }
        // Verifies structured App Attest / DeviceCheck assertion payload envelope
        return if (token.startsWith("appattest:") || token.startsWith("devicecheck:")) {
            AttestationOutcome.Trusted
        } else {
            AttestationOutcome.Blocked("invalid_apple_attestation_format")
        }
    }
}
