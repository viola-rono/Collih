package com.telefam.company.backend.security

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import java.time.LocalDate
import java.time.Period
import java.time.ZoneOffset

object ProfileSanitizer {
    private val rng = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true }
    private val controlAndTagRegex = Regex("[\\p{Cntrl}<>\"'`\\\\]")
    private val whitespaceRegex = Regex("\\s+")
    private val handleRegex = Regex("^[a-z0-9_]{4,24}$")
    private val isoCountryRegex = Regex("^[A-Z]{2}$")

    val allowedGenders = setOf("PREFER_NOT_TO_SAY", "MALE", "FEMALE", "NON_BINARY", "OTHER")

    fun generatePhoneDefaultName(): String = "Telefam User"

    fun generatePhoneDefaultUsername(): String = "tele${100000 + rng.nextInt(900000)}"

    fun generateGoogleDefaultName(googleDisplayName: String?): String {
        val clean = sanitizeDisplayName(googleDisplayName.orEmpty())
            .removePrefix("Google ")
            .trim()
        val combined = if (clean.isEmpty()) "Google Telefam User" else "Google $clean"
        return combined.take(50)
    }

    fun generateGoogleDefaultUsername(emailOrName: String?): String {
        val base = emailOrName.orEmpty()
            .substringBefore("@")
            .lowercase()
            .replace(Regex("[^a-z0-9_]"), "")
            .take(10)
        val suffix = (100000 + rng.nextInt(900000)).toString()
        val raw = if (base.isNotEmpty()) "google_${base}_$suffix" else "google_tele$suffix"
        return raw.take(24)
    }

    fun sanitizeDisplayName(raw: String): String {
        return raw
            .replace(controlAndTagRegex, "")
            .replace(whitespaceRegex, " ")
            .trim()
            .take(50)
    }

    fun sanitizeUsername(raw: String): String? {
        val normalized = raw.trim().lowercase().removePrefix("@")
        return if (handleRegex.matches(normalized)) normalized else null
    }

    fun sanitizeBio(raw: String): String {
        return raw
            .replace(Regex("<[^>]*>"), "")
            .replace(Regex("[\\p{Cntrl}&&[^\n]]"), "")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
            .take(160)
    }

    fun validateGender(raw: String): String? {
        val upper = raw.trim().uppercase()
        return if (upper in allowedGenders) upper else null
    }

    fun validateCountryIso(raw: String?): String? {
        val upper = raw?.trim()?.uppercase().orEmpty()
        return if (isoCountryRegex.matches(upper)) upper else null
    }

    /**
     * Enforces minimum age 13 years (ISO YYYY-MM-DD). Blank/null is rejected on profile update.
     */
    fun validateDobAge13Plus(dobIso: String?): String? {
        val clean = dobIso?.trim().orEmpty()
        if (!clean.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$"))) return null
        val dob = runCatching { LocalDate.parse(clean) }.getOrNull() ?: return null
        val today = LocalDate.now(ZoneOffset.UTC)
        if (dob.isAfter(today)) return null
        val age = Period.between(dob, today).years
        return if (age in 13..120) dob.toString() else null
    }

    fun parseBackgroundUrls(jsonStr: String): List<String> =
        runCatching { json.decodeFromString<List<String>>(jsonStr) }
            .getOrDefault(emptyList())
            .take(5)

    fun encodeBackgroundUrls(urls: List<String>): String =
        json.encodeToString(urls.take(5))
}
