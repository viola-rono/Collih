package com.telefam.company.backend.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object CryptoPrimitives {
    private val rng = SecureRandom()

    fun sha256Hex(input: String): String = sha256Hex(input.toByteArray(Charsets.UTF_8))

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun hmacSha256Hex(key: ByteArray, message: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        val raw = mac.doFinal(message)
        return raw.joinToString("") { "%02x".format(it) }
    }

    fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    fun generateNumericOtp(digits: Int = 6): String {
        val sb = StringBuilder(digits)
        repeat(digits) {
            sb.append(rng.nextInt(10))
        }
        return sb.toString()
    }

    fun generateOpaqueToken(byteLength: Int = 32): String {
        val bytes = ByteArray(byteLength)
        rng.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun hashOtp(pepper: ByteArray, phoneE164: String, otp: String): String =
        hmacSha256Hex(pepper, "$phoneE164|$otp".toByteArray(Charsets.UTF_8))
}
