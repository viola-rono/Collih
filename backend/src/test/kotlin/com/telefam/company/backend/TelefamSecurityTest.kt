package com.telefam.company.backend

import com.telefam.company.backend.config.BackendConfig
import com.telefam.company.backend.models.AuthSessionResponse
import com.telefam.company.backend.models.ContactFollowMutationResponse
import com.telefam.company.backend.models.ContactRelationshipState
import com.telefam.company.backend.models.ContactsPageResponse
import com.telefam.company.backend.models.DeviceKeyBootstrapRequest
import com.telefam.company.backend.models.DeviceKeyBootstrapResponse
import com.telefam.company.backend.models.FirebaseAuthExchangeRequest
import com.telefam.company.backend.models.FirebasePhoneLinkRequest
import com.telefam.company.backend.models.FirebasePhonePreflightRequest
import com.telefam.company.backend.models.FirebasePhonePreflightResponse
import com.telefam.company.backend.models.GoogleSignInRequest
import com.telefam.company.backend.models.HomeOverviewResponse
import com.telefam.company.backend.models.MediaUploadResponse
import com.telefam.company.backend.models.RefreshTokenRequest
import com.telefam.company.backend.models.SendOtpRequest
import com.telefam.company.backend.models.UpdateProfileRequest
import com.telefam.company.backend.models.UserProfileDto
import com.telefam.company.backend.models.VerifyOtpRequest
import com.telefam.company.backend.security.AttestationOutcome
import com.telefam.company.backend.security.AttestationVerifier
import com.telefam.company.backend.security.InMemorySecurityStore
import com.telefam.company.backend.security.RequestSignatureVerifier
import com.telefam.company.backend.services.FirebaseIdTokenVerifier
import com.telefam.company.backend.services.GoogleIdTokenVerifier
import com.telefam.company.backend.services.SmsDeliveryService
import com.telefam.company.backend.services.SmsDispatchResult
import com.telefam.company.backend.services.VerifiedFirebaseIdentity
import com.telefam.company.backend.services.VerifiedGoogleIdentity
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import javax.imageio.ImageIO

class TelefamSecurityTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun createValidSamplePng(width: Int = 256, height: Int = 256): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = Color(217, 4, 22)
        g.fillRect(0, 0, width, height)
        g.dispose()
        val out = ByteArrayOutputStream()
        ImageIO.write(img, "png", out)
        return out.toByteArray()
    }

    private class CapturingSmsService : SmsDeliveryService {
        val sentCodes = mutableListOf<Pair<String, String>>()
        override suspend fun sendOtp(phoneE164: String, code: String): SmsDispatchResult {
            sentCodes += phoneE164 to code
            return SmsDispatchResult.Sent
        }
    }

    private class FakeGoogleVerifier(private val validToken: String) : GoogleIdTokenVerifier {
        override fun verify(idToken: String, expectedNonce: String?): VerifiedGoogleIdentity? {
            if (idToken != validToken) return null
            return VerifiedGoogleIdentity(
                subject = "google-sub-12345",
                email = "dev@telefam.company",
                emailVerified = true,
                displayName = "Telefam Dev",
                avatarUrl = null
            )
        }
    }

    private val strictTestAttestation = object : AttestationVerifier {
        override suspend fun verify(
            platform: String,
            tamperFlags: Int,
            attestationToken: String?,
            nonce: String
        ): AttestationOutcome {
            if (tamperFlags != 0) return AttestationOutcome.Blocked("tamper_detected")
            if (attestationToken.isNullOrBlank()) return AttestationOutcome.Blocked("missing_attestation")
            return AttestationOutcome.Trusted
        }
    }

    private suspend fun ApplicationTestBuilder.signedPost(
        verifier: RequestSignatureVerifier,
        deviceId: String,
        path: String,
        bodyJson: String,
        bearerToken: String? = null,
        tamperFlags: Int = 0,
        attestation: String = "valid-play-integrity-token-1234567890",
        nonceOverride: String? = null,
        platform: String = "android",
        riskSignal: Int = 0
    ) = client.post(path) {
        val nonce = nonceOverride ?: UUID.randomUUID().toString().replace("-", "")
        val ts = Instant.now().epochSecond
        val sig = verifier.computeExpectedSignature(
            deviceId = deviceId,
            method = "POST",
            path = path,
            timestampSeconds = ts,
            nonce = nonce,
            bodyBytes = bodyJson.toByteArray(Charsets.UTF_8)
        )
        contentType(ContentType.Application.Json)
        header("X-Telefam-Device-Id", deviceId)
        header("X-Telefam-Timestamp", ts.toString())
        header("X-Telefam-Nonce", nonce)
        header("X-Telefam-Signature", sig)
        header("X-Telefam-Platform", platform)
        header("X-Telefam-Tamper-Flags", tamperFlags.toString())
        header("X-Telefam-Attestation", attestation)
        if (riskSignal != 0) header("X-Telefam-Risk-Signal", riskSignal.toString())
        if (bearerToken != null) {
            header(HttpHeaders.Authorization, "Bearer $bearerToken")
        }
        setBody(bodyJson)
    }

    private suspend fun ApplicationTestBuilder.signedPatch(
        verifier: RequestSignatureVerifier,
        deviceId: String,
        path: String,
        bodyJson: String,
        bearerToken: String,
        riskSignal: Int = 0
    ) = client.patch(path) {
        val nonce = UUID.randomUUID().toString().replace("-", "")
        val ts = Instant.now().epochSecond
        val sig = verifier.computeExpectedSignature(
            deviceId = deviceId,
            method = "PATCH",
            path = path,
            timestampSeconds = ts,
            nonce = nonce,
            bodyBytes = bodyJson.toByteArray(Charsets.UTF_8)
        )
        contentType(ContentType.Application.Json)
        header("X-Telefam-Device-Id", deviceId)
        header("X-Telefam-Timestamp", ts.toString())
        header("X-Telefam-Nonce", nonce)
        header("X-Telefam-Signature", sig)
        header("X-Telefam-Platform", "android")
        header("X-Telefam-Tamper-Flags", "0")
        header("X-Telefam-Attestation", "valid-play-integrity-token-1234567890")
        if (riskSignal != 0) header("X-Telefam-Risk-Signal", riskSignal.toString())
        header(HttpHeaders.Authorization, "Bearer $bearerToken")
        setBody(bodyJson)
    }

    private suspend fun ApplicationTestBuilder.signedBinaryPost(
        verifier: RequestSignatureVerifier,
        deviceId: String,
        path: String,
        bytes: ByteArray,
        bearerToken: String,
        contentTypeHeader: ContentType = ContentType.Image.JPEG
    ) = client.post(path) {
        val cleanPath = path.substringBefore("?")
        val nonce = UUID.randomUUID().toString().replace("-", "")
        val ts = Instant.now().epochSecond
        val sig = verifier.computeExpectedSignature(
            deviceId = deviceId,
            method = "POST",
            path = cleanPath,
            timestampSeconds = ts,
            nonce = nonce,
            bodyBytes = bytes
        )
        contentType(contentTypeHeader)
        header("X-Telefam-Device-Id", deviceId)
        header("X-Telefam-Timestamp", ts.toString())
        header("X-Telefam-Nonce", nonce)
        header("X-Telefam-Signature", sig)
        header("X-Telefam-Platform", "android")
        header("X-Telefam-Tamper-Flags", "0")
        header("X-Telefam-Attestation", "valid-play-integrity-token-1234567890")
        header(HttpHeaders.Authorization, "Bearer $bearerToken")
        setBody(bytes)
    }

    private suspend fun ApplicationTestBuilder.signedDelete(
        verifier: RequestSignatureVerifier,
        deviceId: String,
        path: String,
        bearerToken: String
    ) = client.delete(path) {
        val cleanPath = path.substringBefore("?")
        val nonce = UUID.randomUUID().toString().replace("-", "")
        val ts = Instant.now().epochSecond
        val sig = verifier.computeExpectedSignature(
            deviceId = deviceId,
            method = "DELETE",
            path = cleanPath,
            timestampSeconds = ts,
            nonce = nonce,
            bodyBytes = ByteArray(0)
        )
        header("X-Telefam-Device-Id", deviceId)
        header("X-Telefam-Timestamp", ts.toString())
        header("X-Telefam-Nonce", nonce)
        header("X-Telefam-Signature", sig)
        header("X-Telefam-Platform", "android")
        header("X-Telefam-Tamper-Flags", "0")
        header("X-Telefam-Attestation", "valid-play-integrity-token-1234567890")
        header(HttpHeaders.Authorization, "Bearer $bearerToken")
    }

    private suspend fun ApplicationTestBuilder.signedGet(
        verifier: RequestSignatureVerifier,
        deviceId: String,
        path: String,
        bearerToken: String
    ) = client.get(path) {
        val cleanPath = path.substringBefore("?")
        val nonce = UUID.randomUUID().toString().replace("-", "")
        val ts = Instant.now().epochSecond
        val sig = verifier.computeExpectedSignature(
            deviceId = deviceId,
            method = "GET",
            path = cleanPath,
            timestampSeconds = ts,
            nonce = nonce,
            bodyBytes = ByteArray(0)
        )
        header("X-Telefam-Device-Id", deviceId)
        header("X-Telefam-Timestamp", ts.toString())
        header("X-Telefam-Nonce", nonce)
        header("X-Telefam-Signature", sig)
        header("X-Telefam-Platform", "android")
        header("X-Telefam-Tamper-Flags", "0")
        header("X-Telefam-Attestation", "valid-play-integrity-token-1234567890")
        header(HttpHeaders.Authorization, "Bearer $bearerToken")
    }

    @Test
    fun `otp rate limits strictly at 2 per hour per phone, device, and ip`() = testApplication {
        val config = BackendConfig.forTesting()
        val store = InMemorySecurityStore()
        val sms = CapturingSmsService()
        val verifier = RequestSignatureVerifier(config, store)

        application {
            telefamModule(
                config = config,
                securityStoreOverride = store,
                smsServiceOverride = sms,
                googleVerifierOverride = FakeGoogleVerifier("good-google-jwt"),
                attestationVerifierOverride = strictTestAttestation
            )
        }

        val dev1 = "device-hardware-id-00001"
        val body1 = json.encodeToString(SendOtpRequest("KE", "+254", "0712345678"))

        // 1st send succeeds
        val r1 = signedPost(verifier, dev1, "/api/v1/auth/otp/send", body1)
        assertEquals(HttpStatusCode.OK, r1.status)

        // 2nd send succeeds
        val r2 = signedPost(verifier, dev1, "/api/v1/auth/otp/send", body1)
        assertEquals(HttpStatusCode.OK, r2.status)

        // 3rd send on same device/IP/phone is blocked with masked message and retryAfterSeconds
        val r3 = signedPost(verifier, dev1, "/api/v1/auth/otp/send", body1)
        assertEquals(HttpStatusCode.TooManyRequests, r3.status)
        assertTrue(r3.bodyAsText().contains("Error has occurred, try again"))
        assertTrue(r3.bodyAsText().contains("retryAfterSeconds"))

        // Even with a DIFFERENT device ID, same phone number cannot bypass 2/hr phone bucket
        val dev2 = "device-hardware-id-00002"
        val r4 = signedPost(verifier, dev2, "/api/v1/auth/otp/send", body1)
        assertEquals(HttpStatusCode.TooManyRequests, r4.status)
    }

    @Test
    fun `tampered devices and replayed nonces are strictly blocked`() = testApplication {
        val config = BackendConfig.forTesting()
        val store = InMemorySecurityStore()
        val sms = CapturingSmsService()
        val verifier = RequestSignatureVerifier(config, store)

        application {
            telefamModule(
                config = config,
                securityStoreOverride = store,
                smsServiceOverride = sms,
                googleVerifierOverride = FakeGoogleVerifier("good-google-jwt"),
                attestationVerifierOverride = strictTestAttestation
            )
        }

        val dev = "device-hardware-id-00003"
        val body = json.encodeToString(SendOtpRequest("KE", "+254", "712345678"))

        // Tamper flags != 0 must be blocked with 403
        val tampered = signedPost(verifier, dev, "/api/v1/auth/otp/send", body, tamperFlags = 4)
        assertEquals(HttpStatusCode.Forbidden, tampered.status)
        assertTrue(tampered.bodyAsText().contains("Error has occurred, try again"))

        // Nonce replay must be rejected
        val fixedNonce = "fixed-nonce-value-1234567890"
        val first = signedPost(verifier, dev, "/api/v1/auth/otp/send", body, nonceOverride = fixedNonce)
        assertEquals(HttpStatusCode.OK, first.status)
        val replay = signedPost(verifier, dev, "/api/v1/auth/otp/send", body, nonceOverride = fixedNonce)
        assertEquals(HttpStatusCode.Unauthorized, replay.status)
    }

    @Test
    fun `otp verification, refresh token rotation, and reuse family revocation work end to end`() = testApplication {
        val config = BackendConfig.forTesting()
        val store = InMemorySecurityStore()
        val sms = CapturingSmsService()
        val verifier = RequestSignatureVerifier(config, store)

        application {
            telefamModule(
                config = config,
                securityStoreOverride = store,
                smsServiceOverride = sms,
                googleVerifierOverride = FakeGoogleVerifier("good-google-jwt"),
                attestationVerifierOverride = strictTestAttestation
            )
        }

        val dev = "device-hardware-id-00004"

        // Device key bootstrap works
        val keyResp = client.post("/api/v1/security/device-key") {
            contentType(ContentType.Application.Json)
            header("X-Telefam-Nonce", "bootstrap-nonce-12345678")
            header("X-Telefam-Tamper-Flags", "0")
            header("X-Telefam-Attestation", "valid-play-integrity-token-1234567890")
            setBody(json.encodeToString(DeviceKeyBootstrapRequest(dev, "android")))
        }
        assertEquals(HttpStatusCode.OK, keyResp.status)
        val keyPayload = json.decodeFromString<DeviceKeyBootstrapResponse>(keyResp.bodyAsText())
        assertTrue(keyPayload.deviceKeyHex.length == 64)

        // Send OTP
        val sendResp = signedPost(
            verifier,
            dev,
            "/api/v1/auth/otp/send",
            json.encodeToString(SendOtpRequest("KE", "+254", "712345678"))
        )
        assertEquals(HttpStatusCode.OK, sendResp.status)
        val otpCode = sms.sentCodes.single().second

        // Wrong OTP fails safely with masked message
        val badVerify = signedPost(
            verifier,
            dev,
            "/api/v1/auth/otp/verify",
            json.encodeToString(VerifyOtpRequest("KE", "+254", "712345678", "000000"))
        )
        assertEquals(HttpStatusCode.Unauthorized, badVerify.status)
        assertFalse(badVerify.bodyAsText().contains("challenge"))

        // Correct OTP succeeds & populates phone defaults without verification badge
        val goodVerify = signedPost(
            verifier,
            dev,
            "/api/v1/auth/otp/verify",
            json.encodeToString(VerifyOtpRequest("KE", "+254", "712345678", otpCode))
        )
        assertEquals(HttpStatusCode.OK, goodVerify.status)
        val session1 = json.decodeFromString<AuthSessionResponse>(goodVerify.bodyAsText())
        assertEquals("Telefam User", session1.user.displayName)
        assertTrue(session1.user.handle.matches(Regex("^tele\\d{6}$")))
        assertFalse(session1.user.verified)

        // Authenticated home overview succeeds
        val homeResp = signedGet(verifier, dev, "/api/v1/home/overview", session1.accessToken)
        assertEquals(HttpStatusCode.OK, homeResp.status)
        val overview = json.decodeFromString<HomeOverviewResponse>(homeResp.bodyAsText())
        assertEquals("coming_soon", overview.modules.posts)

        // Rotate refresh token
        val rotResp = signedPost(
            verifier,
            dev,
            "/api/v1/auth/refresh",
            json.encodeToString(RefreshTokenRequest(session1.refreshToken))
        )
        assertEquals(HttpStatusCode.OK, rotResp.status)
        val session2 = json.decodeFromString<AuthSessionResponse>(rotResp.bodyAsText())
        assertNotEquals(session1.refreshToken, session2.refreshToken)

        // Replaying old refresh token revokes the ENTIRE token family
        val reuseResp = signedPost(
            verifier,
            dev,
            "/api/v1/auth/refresh",
            json.encodeToString(RefreshTokenRequest(session1.refreshToken))
        )
        assertEquals(HttpStatusCode.Unauthorized, reuseResp.status)

        // Even the newer token in that compromised family is now revoked
        val afterRevoke = signedGet(verifier, dev, "/api/v1/me/profile", session2.accessToken)
        assertEquals(HttpStatusCode.Unauthorized, afterRevoke.status)
    }

    @Test
    fun `google id token is verified server-side, sets Google defaults and suggested country`() = testApplication {
        val config = BackendConfig.forTesting()
        val store = InMemorySecurityStore()
        val sms = CapturingSmsService()
        val verifier = RequestSignatureVerifier(config, store)

        application {
            telefamModule(
                config = config,
                securityStoreOverride = store,
                smsServiceOverride = sms,
                googleVerifierOverride = FakeGoogleVerifier("valid-google-id-token"),
                attestationVerifierOverride = strictTestAttestation
            )
        }

        val dev = "device-hardware-id-00005"
        val badGoogle = signedPost(
            verifier,
            dev,
            "/api/v1/auth/google",
            json.encodeToString(GoogleSignInRequest("forged-token", "nonce-1"))
        )
        assertEquals(HttpStatusCode.Unauthorized, badGoogle.status)

        val goodGoogle = signedPost(
            verifier,
            dev,
            "/api/v1/auth/google",
            json.encodeToString(GoogleSignInRequest("valid-google-id-token", "nonce-1", "US"))
        )
        assertEquals(HttpStatusCode.OK, goodGoogle.status)
        val session = json.decodeFromString<AuthSessionResponse>(goodGoogle.bodyAsText())
        assertTrue(session.user.displayName.startsWith("Google "))
        assertTrue(session.user.handle.startsWith("google_"))
        assertEquals("US", session.user.countryIso)
        assertEquals("GOOGLE", session.user.authProvider)
        assertFalse(session.user.phoneVerified)
        assertFalse(session.user.verified)
    }

    @Test
    fun `edit profile sanitizes fields and enforces age 13 plus`() = testApplication {
        val config = BackendConfig.forTesting()
        val store = InMemorySecurityStore()
        val sms = CapturingSmsService()
        val verifier = RequestSignatureVerifier(config, store)

        application {
            telefamModule(
                config = config,
                securityStoreOverride = store,
                smsServiceOverride = sms,
                googleVerifierOverride = FakeGoogleVerifier("valid-google-id-token"),
                attestationVerifierOverride = strictTestAttestation
            )
        }

        val dev = "device-hardware-id-profile-1"
        signedPost(verifier, dev, "/api/v1/auth/otp/send", json.encodeToString(SendOtpRequest("KE", "+254", "712345679")))
        val otp = sms.sentCodes.single().second
        val verifyResp = signedPost(
            verifier,
            dev,
            "/api/v1/auth/otp/verify",
            json.encodeToString(VerifyOtpRequest("KE", "+254", "712345679", otp))
        )
        val session = json.decodeFromString<AuthSessionResponse>(verifyResp.bodyAsText())

        // Age < 13 rejected
        val underageDob = LocalDate.now().minusYears(12).toString()
        val underageResp = signedPatch(
            verifier,
            dev,
            "/api/v1/me/profile",
            json.encodeToString(
                UpdateProfileRequest(
                    displayName = "Young User",
                    handle = "younguser1",
                    bio = "Hello",
                    dateOfBirth = underageDob,
                    gender = "MALE",
                    countryIso = "KE"
                )
            ),
            bearerToken = session.accessToken
        )
        assertEquals(HttpStatusCode.BadRequest, underageResp.status)

        // Valid age >= 13 succeeds & strips dangerous XSS characters
        val adultDob = LocalDate.now().minusYears(22).toString()
        val validResp = signedPatch(
            verifier,
            dev,
            "/api/v1/me/profile",
            json.encodeToString(
                UpdateProfileRequest(
                    displayName = "Collins <script>Rono</script>",
                    handle = "CollinsRono_1",
                    bio = "<b>Developer</b>\nTelefam Builder",
                    dateOfBirth = adultDob,
                    gender = "MALE",
                    countryIso = "KE"
                )
            ),
            bearerToken = session.accessToken
        )
        assertEquals(HttpStatusCode.OK, validResp.status)
        val updated = json.decodeFromString<UserProfileDto>(validResp.bodyAsText())
        assertEquals("Collins scriptRono/script", updated.displayName)
        assertEquals("collinsrono_1", updated.handle)
        assertEquals("Developer\nTelefam Builder", updated.bio)
        assertEquals(adultDob, updated.dateOfBirth)
        assertEquals("MALE", updated.gender)
        assertFalse(updated.verified)
    }

    @Test
    fun `media sanitizer rejects spoofed svg, re-encodes clean jpeg, caps 5 backgrounds, and serves safely`() = testApplication {
        val config = BackendConfig.forTesting()
        val store = InMemorySecurityStore()
        val sms = CapturingSmsService()
        val verifier = RequestSignatureVerifier(config, store)

        application {
            telefamModule(
                config = config,
                securityStoreOverride = store,
                smsServiceOverride = sms,
                googleVerifierOverride = FakeGoogleVerifier("valid-google-id-token"),
                attestationVerifierOverride = strictTestAttestation
            )
        }

        val dev = "device-hardware-id-media-1"
        signedPost(verifier, dev, "/api/v1/auth/otp/send", json.encodeToString(SendOtpRequest("KE", "+254", "712345680")))
        val otp = sms.sentCodes.single().second
        val verifyResp = signedPost(
            verifier,
            dev,
            "/api/v1/auth/otp/verify",
            json.encodeToString(VerifyOtpRequest("KE", "+254", "712345680", otp))
        )
        val session = json.decodeFromString<AuthSessionResponse>(verifyResp.bodyAsText())

        // Spoofed SVG masquerading as image must be rejected
        val svgSpoof = "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".toByteArray()
        val spoofResp = signedBinaryPost(verifier, dev, "/api/v1/me/media/avatar", svgSpoof, session.accessToken)
        assertEquals(HttpStatusCode.BadRequest, spoofResp.status)

        // Valid PNG avatar is decoded, re-encoded cleanly as srv_<uuid>.jpg, and served with JPEG magic bytes
        val pngBytes = createValidSamplePng(300, 300)
        val avatarResp = signedBinaryPost(verifier, dev, "/api/v1/me/media/avatar", pngBytes, session.accessToken)
        assertEquals(HttpStatusCode.OK, avatarResp.status)
        val avatarPayload = json.decodeFromString<MediaUploadResponse>(avatarResp.bodyAsText())
        assertTrue(
            avatarPayload.mediaUrl.matches(
                Regex("^/api/v1/media/srv_[a-f0-9]{32}\\.jpg\\?exp=\\d+&sig=[a-f0-9]{64}$")
            )
        )

        // Unsigned or tampered media URLs must be rejected with 403 Forbidden
        val unsignedPath = avatarPayload.mediaUrl.substringBefore("?")
        assertEquals(HttpStatusCode.Forbidden, client.get(unsignedPath).status)
        assertEquals(
            HttpStatusCode.Forbidden,
            client.get("$unsignedPath?exp=${Instant.now().epochSecond - 60}&sig=${"a".repeat(64)}").status
        )

        val fetchedAvatar = client.get(avatarPayload.mediaUrl)
        assertEquals(HttpStatusCode.OK, fetchedAvatar.status)
        val servedBytes = fetchedAvatar.bodyAsBytes()
        assertEquals(0xFF.toByte(), servedBytes[0])
        assertEquals(0xD8.toByte(), servedBytes[1])
        assertEquals(0xFF.toByte(), servedBytes[2])

        // Upload 6 background photos -> max 5 retained
        var latestBgUser: UserProfileDto? = null
        repeat(6) { idx ->
            val bgResp = signedBinaryPost(
                verifier,
                dev,
                "/api/v1/me/media/background",
                createValidSamplePng(400, 200),
                session.accessToken
            )
            assertEquals(HttpStatusCode.OK, bgResp.status)
            latestBgUser = json.decodeFromString<MediaUploadResponse>(bgResp.bodyAsText()).user
        }
        assertEquals(5, latestBgUser!!.backgroundUrls.size)

        // Delete slot 1 -> drops to 4
        val delResp = signedDelete(verifier, dev, "/api/v1/me/media/background/1", session.accessToken)
        assertEquals(HttpStatusCode.OK, delResp.status)
        val afterDel = json.decodeFromString<UserProfileDto>(delResp.bodyAsText())
        assertEquals(4, afterDel.backgroundUrls.size)
    }

    @Test
    fun `google suspicious signal triggers 428 phone verification gate and clears on phone otp link`() = testApplication {
        val config = BackendConfig.forTesting()
        val store = InMemorySecurityStore()
        val sms = CapturingSmsService()
        val verifier = RequestSignatureVerifier(config, store)

        application {
            telefamModule(
                config = config,
                securityStoreOverride = store,
                smsServiceOverride = sms,
                googleVerifierOverride = FakeGoogleVerifier("valid-google-id-token"),
                attestationVerifierOverride = strictTestAttestation
            )
        }

        val dev = "device-hardware-id-google-gate"
        val gResp = signedPost(
            verifier,
            dev,
            "/api/v1/auth/google",
            json.encodeToString(GoogleSignInRequest("valid-google-id-token", "nonce-g", "KE"))
        )
        val session = json.decodeFromString<AuthSessionResponse>(gResp.bodyAsText())

        // Suspicious signal on profile edit triggers HTTP 428 PHONE_VERIFICATION_REQUIRED
        val blockedEdit = signedPatch(
            verifier,
            dev,
            "/api/v1/me/profile",
            json.encodeToString(
                UpdateProfileRequest(
                    displayName = "Google Dev",
                    handle = "google_dev_01",
                    bio = "Bio",
                    dateOfBirth = "1999-05-12",
                    gender = "MALE",
                    countryIso = "KE"
                )
            ),
            bearerToken = session.accessToken,
            riskSignal = 1
        )
        assertEquals(HttpStatusCode(428, "Precondition Required"), blockedEdit.status)
        assertTrue(blockedEdit.bodyAsText().contains("PHONE_VERIFICATION_REQUIRED"))

        // Link phone via OTP
        val sendLink = signedPost(
            verifier,
            dev,
            "/api/v1/auth/phone/link/send",
            json.encodeToString(SendOtpRequest("KE", "+254", "712345681")),
            bearerToken = session.accessToken
        )
        assertEquals(HttpStatusCode.OK, sendLink.status)
        val linkOtp = sms.sentCodes.single().second

        val verifyLink = signedPost(
            verifier,
            dev,
            "/api/v1/auth/phone/link/verify",
            json.encodeToString(VerifyOtpRequest("KE", "+254", "712345681", linkOtp)),
            bearerToken = session.accessToken
        )
        assertEquals(HttpStatusCode.OK, verifyLink.status)
        val linkedUser = json.decodeFromString<UserProfileDto>(verifyLink.bodyAsText())
        assertTrue(linkedUser.phoneVerified)
        assertFalse(linkedUser.requiresPhoneVerification)

        // Now profile edit succeeds
        val okEdit = signedPatch(
            verifier,
            dev,
            "/api/v1/me/profile",
            json.encodeToString(
                UpdateProfileRequest(
                    displayName = "Google Dev Verified",
                    handle = "google_dev_01",
                    bio = "Verified Phone",
                    dateOfBirth = "1999-05-12",
                    gender = "MALE",
                    countryIso = "KE"
                )
            ),
            bearerToken = session.accessToken
        )
        assertEquals(HttpStatusCode.OK, okEdit.status)
    }

    @Test
    fun `spoofed forwarded headers cannot bypass otp rate limit and bootstrap nonce replay is rejected`() = testApplication {
        val config = BackendConfig.forTesting()
        val store = InMemorySecurityStore()
        val sms = CapturingSmsService()
        val verifier = RequestSignatureVerifier(config, store)

        application {
            telefamModule(
                config = config,
                securityStoreOverride = store,
                smsServiceOverride = sms,
                googleVerifierOverride = FakeGoogleVerifier("valid-google-id-token"),
                attestationVerifierOverride = strictTestAttestation
            )
        }

        // Replaying the same device-key bootstrap nonce must be rejected
        val bootstrapNonce = "unique-bootstrap-nonce-123456"
        val firstKey = client.post("/api/v1/security/device-key") {
            contentType(ContentType.Application.Json)
            header("X-Telefam-Nonce", bootstrapNonce)
            header("X-Telefam-Tamper-Flags", "0")
            header("X-Telefam-Attestation", "valid-play-integrity-token-1234567890")
            setBody(json.encodeToString(DeviceKeyBootstrapRequest("device-hardware-id-00006", "android")))
        }
        assertEquals(HttpStatusCode.OK, firstKey.status)

        val replayKey = client.post("/api/v1/security/device-key") {
            contentType(ContentType.Application.Json)
            header("X-Telefam-Nonce", bootstrapNonce)
            header("X-Telefam-Tamper-Flags", "0")
            header("X-Telefam-Attestation", "valid-play-integrity-token-1234567890")
            setBody(json.encodeToString(DeviceKeyBootstrapRequest("device-hardware-id-00006", "android")))
        }
        assertEquals(HttpStatusCode.Unauthorized, replayKey.status)

        // Spoofed X-Forwarded-For headers must not bypass per-IP 2/hr rate limit when trustProxyHeaders is false
        val phoneNumbers = listOf("712345670", "712345671", "712345672")
        phoneNumbers.forEachIndexed { idx, num ->
            val resp = client.post("/api/v1/auth/otp/send") {
                val dev = "device-hardware-id-ip-00$idx"
                val body = json.encodeToString(SendOtpRequest("KE", "+254", num))
                val nonce = UUID.randomUUID().toString().replace("-", "")
                val ts = Instant.now().epochSecond
                val sig = verifier.computeExpectedSignature(dev, "POST", "/api/v1/auth/otp/send", ts, nonce, body.toByteArray())
                contentType(ContentType.Application.Json)
                header("X-Forwarded-For", "198.51.100.${idx + 10}")
                header("X-Telefam-Device-Id", dev)
                header("X-Telefam-Timestamp", ts.toString())
                header("X-Telefam-Nonce", nonce)
                header("X-Telefam-Signature", sig)
                header("X-Telefam-Platform", "android")
                header("X-Telefam-Tamper-Flags", "0")
                header("X-Telefam-Attestation", "valid-play-integrity-token-1234567890")
                setBody(body)
            }
            if (idx < 2) {
                assertEquals(HttpStatusCode.OK, resp.status)
            } else {
                assertEquals(HttpStatusCode.TooManyRequests, resp.status)
            }
        }
    }

    @Test
    fun `contacts discovery ranks suggestions, handles follow to friends transitions, excludes pii, and rate limits follows`() = testApplication {
        var nowMillis = 1_750_000_000_000L
        val config = BackendConfig.forTesting()
        val store = InMemorySecurityStore(clockMillis = { nowMillis })
        val sms = CapturingSmsService()
        val verifier = RequestSignatureVerifier(config, store)

        application {
            telefamModule(
                config = config,
                securityStoreOverride = store,
                smsServiceOverride = sms,
                googleVerifierOverride = FakeGoogleVerifier("valid-google-id-token"),
                attestationVerifierOverride = strictTestAttestation
            )
        }

        suspend fun registerPhoneUser(
            deviceId: String,
            countryIso: String,
            dialCode: String,
            phone: String,
            displayName: String,
            handle: String
        ): AuthSessionResponse {
            val send = signedPost(verifier, deviceId, "/api/v1/auth/otp/send", json.encodeToString(SendOtpRequest(countryIso, dialCode, phone)))
            assertEquals(HttpStatusCode.OK, send.status)
            val otp = sms.sentCodes.last().second
            val verify = signedPost(verifier, deviceId, "/api/v1/auth/otp/verify", json.encodeToString(VerifyOtpRequest(countryIso, dialCode, phone, otp)))
            assertEquals(HttpStatusCode.OK, verify.status)
            val session = json.decodeFromString<AuthSessionResponse>(verify.bodyAsText())
            val patched = signedPatch(
                verifier,
                deviceId,
                "/api/v1/me/profile",
                json.encodeToString(
                    UpdateProfileRequest(
                        displayName = displayName,
                        handle = handle,
                        bio = "Telefam member",
                        dateOfBirth = "1998-04-14",
                        gender = "MALE",
                        countryIso = countryIso
                    )
                ),
                bearerToken = session.accessToken
            )
            assertEquals(HttpStatusCode.OK, patched.status)
            return session
        }

        val alice = registerPhoneUser("device-contact-alice-01", "KE", "+254", "712300001", "Alice Wanjiku", "alice_ke")
        val bob = registerPhoneUser("device-contact-bob-002", "KE", "+254", "712300002", "Bob Ochieng", "bob_ke")
        nowMillis += 3_601_000L
        val carol = registerPhoneUser("device-contact-carol-03", "US", "+1", "4155550103", "Carol Adams", "carol_us")

        // Upload avatar for Bob so Contacts returns a 15-min signed avatar URL
        val bobAvatar = signedBinaryPost(verifier, "device-contact-bob-002", "/api/v1/me/media/avatar", createValidSamplePng(128, 128), bob.accessToken)
        assertEquals(HttpStatusCode.OK, bobAvatar.status)

        // Bob follows Alice -> Alice should see Bob as FOLLOW_BACK and ranked higher than Carol (same country + follow-back)
        val bobFollowsAlice = signedPost(verifier, "device-contact-bob-002", "/api/v1/contacts/${alice.user.id}/follow", "", bearerToken = bob.accessToken)
        assertEquals(HttpStatusCode.OK, bobFollowsAlice.status)

        val aliceContactsResp = signedGet(verifier, "device-contact-alice-01", "/api/v1/contacts?page=0&pageSize=10", alice.accessToken)
        assertEquals(HttpStatusCode.OK, aliceContactsResp.status)
        val rawContactsText = aliceContactsResp.bodyAsText()
        assertFalse(rawContactsText.contains("+254"))
        assertFalse(rawContactsText.contains("google_sub"))
        assertFalse(rawContactsText.contains("712300002"))

        val contactsPage = json.decodeFromString<ContactsPageResponse>(rawContactsText)
        assertEquals(2, contactsPage.items.size)
        assertEquals(bob.user.id, contactsPage.items.first().id)
        assertEquals(ContactRelationshipState.FOLLOW_BACK, contactsPage.items.first().relationship)
        assertTrue(contactsPage.items.first().avatarUrl!!.contains("?exp="))
        assertEquals(ContactRelationshipState.NONE, contactsPage.items[1].relationship)

        // Alice follows Bob back -> relationship upgrades to FRIENDS
        val aliceFollowsBob = signedPost(verifier, "device-contact-alice-01", "/api/v1/contacts/${bob.user.id}/follow", "", bearerToken = alice.accessToken)
        assertEquals(HttpStatusCode.OK, aliceFollowsBob.status)
        val friendMutation = json.decodeFromString<ContactFollowMutationResponse>(aliceFollowsBob.bodyAsText())
        assertEquals(ContactRelationshipState.FRIENDS, friendMutation.relationship)

        // Search by country name ("United States") finds Carol only
        val usSearch = signedGet(verifier, "device-contact-alice-01", "/api/v1/contacts?q=United%20States", alice.accessToken)
        val usPage = json.decodeFromString<ContactsPageResponse>(usSearch.bodyAsText())
        assertEquals(1, usPage.items.size)
        assertEquals(carol.user.id, usPage.items.single().id)

        // Tab FOLLOWERS shows Bob (FRIENDS) and not Carol (NONE)
        val followersResp = signedGet(verifier, "device-contact-alice-01", "/api/v1/contacts?tab=FOLLOWERS", alice.accessToken)
        val followersPage = json.decodeFromString<ContactsPageResponse>(followersResp.bodyAsText())
        assertEquals(listOf(bob.user.id), followersPage.items.map { it.id })

        // Pagination slice check (pageSize = 1)
        val page0 = json.decodeFromString<ContactsPageResponse>(
            signedGet(verifier, "device-contact-alice-01", "/api/v1/contacts?page=0&pageSize=1", alice.accessToken).bodyAsText()
        )
        assertTrue(page0.hasMore)
        assertEquals(1, page0.nextPage)
        assertEquals(1, page0.items.size)

        // Self-follow rejected with 400
        val selfFollow = signedPost(verifier, "device-contact-alice-01", "/api/v1/contacts/${alice.user.id}/follow", "", bearerToken = alice.accessToken)
        assertEquals(HttpStatusCode.BadRequest, selfFollow.status)

        // Unfollow Bob transitions FRIENDS -> FOLLOW_BACK
        val unfollowBob = signedDelete(verifier, "device-contact-alice-01", "/api/v1/contacts/${bob.user.id}/follow", alice.accessToken)
        assertEquals(HttpStatusCode.OK, unfollowBob.status)
        val unfollowPayload = json.decodeFromString<ContactFollowMutationResponse>(unfollowBob.bodyAsText())
        assertEquals(ContactRelationshipState.FOLLOW_BACK, unfollowPayload.relationship)

        // Strict per-account follow/unfollow rate limit: 20/min, 120/hr, 500/day
        // Carol has made 0 follow actions so far -> 20 succeed, 21st returns 429 with masked message
        repeat(20) { idx ->
            val ok = signedPost(verifier, "device-contact-carol-03", "/api/v1/contacts/${bob.user.id}/follow", "", bearerToken = carol.accessToken)
            assertEquals(HttpStatusCode.OK, ok.status, "Follow #${idx + 1} should succeed")
        }
        val limitedMin = signedPost(verifier, "device-contact-carol-03", "/api/v1/contacts/${bob.user.id}/follow", "", bearerToken = carol.accessToken)
        assertEquals(HttpStatusCode.TooManyRequests, limitedMin.status)
        assertTrue(limitedMin.bodyAsText().contains("Error has occurred, try again later"))

        // Advance clock 61s repeatedly across hours to verify 120/hr cap on Carol
        repeat(5) {
            nowMillis += 61_000L
            repeat(20) {
                val ok = signedPost(verifier, "device-contact-carol-03", "/api/v1/contacts/${bob.user.id}/follow", "", bearerToken = carol.accessToken)
                assertEquals(HttpStatusCode.OK, ok.status)
            }
        }
        // Carol has now done 120 actions in < 6 minutes -> advancing 61s (still within 1hr) still blocks at 120/hr!
        nowMillis += 61_000L
        val limitedHr = signedPost(verifier, "device-contact-carol-03", "/api/v1/contacts/${bob.user.id}/follow", "", bearerToken = carol.accessToken)
        assertEquals(HttpStatusCode.TooManyRequests, limitedHr.status)
        assertTrue(limitedHr.bodyAsText().contains("Error has occurred, try again later"))
    }

    @Test
    fun `firebase preflight rate limits and firebase auth auto-links legacy phone and google users`() = testApplication {
        var nowMillis = 1_750_000_000_000L
        val config = BackendConfig.forTesting()
        val store = InMemorySecurityStore(clockMillis = { nowMillis })
        val sms = CapturingSmsService()
        val verifier = RequestSignatureVerifier(config, store)

        val tokenMap = mapOf(
            "fb-phone-new" to VerifiedFirebaseIdentity(
                uid = "fb-uid-phone-new",
                signInProvider = "phone",
                phoneNumber = "+254712345701"
            ),
            "fb-google-new" to VerifiedFirebaseIdentity(
                uid = "fb-uid-google-new",
                signInProvider = "google.com",
                googleSubject = "google-sub-fb-new",
                email = "newgoogle@telefam.company",
                emailVerified = true,
                displayName = "Alex Kim"
            ),
            "fb-phone-legacy" to VerifiedFirebaseIdentity(
                uid = "fb-uid-legacy-phone",
                signInProvider = "phone",
                phoneNumber = "+254712345700"
            ),
            "fb-phone-other-uid" to VerifiedFirebaseIdentity(
                uid = "fb-uid-attacker-phone",
                signInProvider = "phone",
                phoneNumber = "+254712345700"
            ),
            "fb-google-legacy" to VerifiedFirebaseIdentity(
                uid = "fb-uid-legacy-google",
                signInProvider = "google.com",
                googleSubject = "google-sub-12345",
                email = "dev@telefam.company",
                emailVerified = true,
                displayName = "Telefam Dev"
            ),
            "fb-anon-blocked" to VerifiedFirebaseIdentity(
                uid = "fb-uid-anon",
                signInProvider = "anonymous"
            ),
            "fb-google-link-phone" to VerifiedFirebaseIdentity(
                uid = "fb-uid-google-new",
                signInProvider = "phone",
                phoneNumber = "+254712345702",
                googleSubject = "google-sub-fb-new",
                email = "newgoogle@telefam.company",
                emailVerified = true
            ),
            "fb-google-link-taken-phone" to VerifiedFirebaseIdentity(
                uid = "fb-uid-google-new",
                signInProvider = "phone",
                phoneNumber = "+254712345700"
            )
        )
        val fakeFirebaseVerifier = object : FirebaseIdTokenVerifier {
            override suspend fun verify(idToken: String): VerifiedFirebaseIdentity? = tokenMap[idToken]
        }

        application {
            telefamModule(
                config = config,
                securityStoreOverride = store,
                smsServiceOverride = sms,
                googleVerifierOverride = FakeGoogleVerifier("valid-google-id-token"),
                firebaseVerifierOverride = fakeFirebaseVerifier,
                attestationVerifierOverride = strictTestAttestation
            )
        }

        val dev = "device-hardware-fb-0001"

        // 1. Firebase OTP preflight normalizes phone and strictly enforces 2/hr bucket limit
        val pre1 = signedPost(
            verifier,
            dev,
            "/api/v1/auth/firebase/otp/preflight",
            json.encodeToString(FirebasePhonePreflightRequest("KE", "+254", "0712345701"))
        )
        assertEquals(HttpStatusCode.OK, pre1.status)
        val pre1Body = json.decodeFromString<FirebasePhonePreflightResponse>(pre1.bodyAsText())
        assertEquals("+254712345701", pre1Body.formattedPhone)
        assertEquals(30L, pre1Body.resendCooldownSeconds)

        val pre2 = signedPost(
            verifier,
            dev,
            "/api/v1/auth/firebase/otp/preflight",
            json.encodeToString(FirebasePhonePreflightRequest("KE", "+254", "712345701"))
        )
        assertEquals(HttpStatusCode.OK, pre2.status)

        val pre3 = signedPost(
            verifier,
            dev,
            "/api/v1/auth/firebase/otp/preflight",
            json.encodeToString(FirebasePhonePreflightRequest("KE", "+254", "712345701"))
        )
        assertEquals(HttpStatusCode.TooManyRequests, pre3.status)

        // 2. Forged/invalid Firebase token is rejected with 401
        val invalidFb = signedPost(
            verifier,
            dev,
            "/api/v1/auth/firebase",
            json.encodeToString(FirebaseAuthExchangeRequest("forged-firebase-jwt", "KE"))
        )
        assertEquals(HttpStatusCode.Unauthorized, invalidFb.status)

        // 3. Unsupported Firebase provider (anonymous) is strictly forbidden with 403
        val anonBlocked = signedPost(
            verifier,
            dev,
            "/api/v1/auth/firebase",
            json.encodeToString(FirebaseAuthExchangeRequest("fb-anon-blocked", "KE"))
        )
        assertEquals(HttpStatusCode.Forbidden, anonBlocked.status)

        // 4. New Firebase Phone user receives Telefam User + teleXXXXXX handle + verified phone
        val newPhoneSession = json.decodeFromString<AuthSessionResponse>(
            signedPost(
                verifier,
                dev,
                "/api/v1/auth/firebase",
                json.encodeToString(FirebaseAuthExchangeRequest("fb-phone-new", "KE"))
            ).also { assertEquals(HttpStatusCode.OK, it.status) }.bodyAsText()
        )
        assertEquals("Telefam User", newPhoneSession.user.displayName)
        assertTrue(newPhoneSession.user.handle.matches(Regex("^tele\\d{6}$")))
        assertEquals("PHONE", newPhoneSession.user.authProvider)
        assertTrue(newPhoneSession.user.phoneVerified)

        // 5. Legacy Phone user created via /otp/verify auto-links seamlessly when signing in with Firebase Phone
        nowMillis += 3_601_000L
        val devLegacy = "device-hardware-legacy-1"
        assertEquals(
            HttpStatusCode.OK,
            signedPost(verifier, devLegacy, "/api/v1/auth/otp/send", json.encodeToString(SendOtpRequest("KE", "+254", "712345700"))).status
        )
        val legacyOtp = sms.sentCodes.last().second
        val legacyPhoneSession = json.decodeFromString<AuthSessionResponse>(
            signedPost(verifier, devLegacy, "/api/v1/auth/otp/verify", json.encodeToString(VerifyOtpRequest("KE", "+254", "712345700", legacyOtp))).bodyAsText()
        )
        val migratedPhoneSession = json.decodeFromString<AuthSessionResponse>(
            signedPost(
                verifier,
                devLegacy,
                "/api/v1/auth/firebase",
                json.encodeToString(FirebaseAuthExchangeRequest("fb-phone-legacy", "KE"))
            ).also { assertEquals(HttpStatusCode.OK, it.status) }.bodyAsText()
        )
        assertEquals(legacyPhoneSession.user.id, migratedPhoneSession.user.id)
        assertEquals(legacyPhoneSession.user.handle, migratedPhoneSession.user.handle)

        // Different Firebase UID attempting to claim that same phone is rejected with 409 Conflict
        val phoneConflict = signedPost(
            verifier,
            devLegacy,
            "/api/v1/auth/firebase",
            json.encodeToString(FirebaseAuthExchangeRequest("fb-phone-other-uid", "KE"))
        )
        assertEquals(HttpStatusCode.Conflict, phoneConflict.status)

        // 6. Legacy Google user auto-links seamlessly via googleSub when signing in with Firebase Google
        val legacyGoogleSession = json.decodeFromString<AuthSessionResponse>(
            signedPost(verifier, devLegacy, "/api/v1/auth/google", json.encodeToString(GoogleSignInRequest("valid-google-id-token", "n1", "KE"))).bodyAsText()
        )
        val migratedGoogleSession = json.decodeFromString<AuthSessionResponse>(
            signedPost(
                verifier,
                devLegacy,
                "/api/v1/auth/firebase",
                json.encodeToString(FirebaseAuthExchangeRequest("fb-google-legacy", "KE"))
            ).also { assertEquals(HttpStatusCode.OK, it.status) }.bodyAsText()
        )
        assertEquals(legacyGoogleSession.user.id, migratedGoogleSession.user.id)
        assertEquals(legacyGoogleSession.user.handle, migratedGoogleSession.user.handle)

        // 7. New Firebase Google user -> triggers 428 phone challenge -> resolves via /api/v1/auth/firebase/link-phone
        val fbGoogleSession = json.decodeFromString<AuthSessionResponse>(
            signedPost(
                verifier,
                dev,
                "/api/v1/auth/firebase",
                json.encodeToString(FirebaseAuthExchangeRequest("fb-google-new", "US"))
            ).also { assertEquals(HttpStatusCode.OK, it.status) }.bodyAsText()
        )
        assertTrue(fbGoogleSession.user.displayName.startsWith("Google "))
        assertTrue(fbGoogleSession.user.handle.startsWith("google_"))
        assertEquals("US", fbGoogleSession.user.countryIso)
        assertFalse(fbGoogleSession.user.phoneVerified)

        val gatedEdit = signedPatch(
            verifier,
            dev,
            "/api/v1/me/profile",
            json.encodeToString(UpdateProfileRequest("Alex Kim", fbGoogleSession.user.handle, "Builder", "1997-03-04", "MALE", "US")),
            bearerToken = fbGoogleSession.accessToken,
            riskSignal = 1
        )
        assertEquals(HttpStatusCode(428, "Precondition Required"), gatedEdit.status)

        // Linking a phone already owned by legacyPhoneSession returns 409 Conflict
        val duplicatePhoneLink = signedPost(
            verifier,
            dev,
            "/api/v1/auth/firebase/link-phone",
            json.encodeToString(FirebasePhoneLinkRequest("fb-google-link-taken-phone", "KE")),
            bearerToken = fbGoogleSession.accessToken
        )
        assertEquals(HttpStatusCode.Conflict, duplicatePhoneLink.status)

        // Linking a clean phone via Firebase ID token succeeds and clears requiresPhoneVerification
        val okLink = signedPost(
            verifier,
            dev,
            "/api/v1/auth/firebase/link-phone",
            json.encodeToString(FirebasePhoneLinkRequest("fb-google-link-phone", "KE")),
            bearerToken = fbGoogleSession.accessToken
        )
        assertEquals(HttpStatusCode.OK, okLink.status)
        val linkedProfile = json.decodeFromString<UserProfileDto>(okLink.bodyAsText())
        assertTrue(linkedProfile.phoneVerified)
        assertFalse(linkedProfile.requiresPhoneVerification)
        assertEquals("KE", linkedProfile.countryIso)
    }
}
