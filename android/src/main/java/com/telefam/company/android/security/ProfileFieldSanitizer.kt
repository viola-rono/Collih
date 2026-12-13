package com.telefam.company.android.security

import java.util.Calendar
import java.util.TimeZone

object ProfileFieldSanitizer {
    private val controlAndTagRegex = Regex("[\\p{Cntrl}<>\"'`\\\\]")
    private val whitespaceRegex = Regex("\\s+")
    private val handleRegex = Regex("^[a-z0-9_]{4,24}$")
    private val isoCountryRegex = Regex("^[A-Z]{2}$")
    private val dobRegex = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")

    val allowedGenders = listOf("PREFER_NOT_TO_SAY", "MALE", "FEMALE", "NON_BINARY", "OTHER")

    fun sanitizeDisplayName(raw: String): String =
        raw.replace(controlAndTagRegex, "")
            .replace(whitespaceRegex, " ")
            .trim()
            .take(50)

    fun sanitizeUsernameInput(raw: String): String =
        raw.lowercase()
            .removePrefix("@")
            .replace(Regex("[^a-z0-9_]"), "")
            .take(24)

    fun isValidUsername(handle: String): Boolean =
        handleRegex.matches(handle.trim().lowercase().removePrefix("@"))

    fun sanitizeBio(raw: String): String =
        raw.replace(Regex("<[^>]*>"), "")
            .replace(Regex("[\\p{Cntrl}&&[^\n]]"), "")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
            .take(160)

    fun normalizeGender(raw: String): String {
        val upper = raw.trim().uppercase()
        return if (upper in allowedGenders) upper else "PREFER_NOT_TO_SAY"
    }

    fun normalizeCountryIso(raw: String?): String? {
        val upper = raw?.trim()?.uppercase().orEmpty()
        return if (isoCountryRegex.matches(upper)) upper else null
    }

    /**
     * Validates YYYY-MM-DD against UTC calendar and enforces age 13..120 (API 24+ compatible).
     */
    fun validateDobAge13Plus(dobIso: String?): String? {
        val clean = dobIso?.trim().orEmpty()
        val match = dobRegex.matchEntire(clean) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        if (month !in 1..12 || day !in 1..31) return null

        val utc = TimeZone.getTimeZone("UTC")
        val cal = Calendar.getInstance(utc).apply {
            isLenient = false
            clear()
            set(year, month - 1, day, 0, 0, 0)
        }
        val validDate = runCatching { cal.timeInMillis }.isSuccess
        if (!validDate) return null

        val today = Calendar.getInstance(utc)
        if (cal.after(today)) return null

        var age = today.get(Calendar.YEAR) - year
        val currentMonth = today.get(Calendar.MONTH) + 1
        val currentDay = today.get(Calendar.DAY_OF_MONTH)
        if (currentMonth < month || (currentMonth == month && currentDay < day)) {
            age -= 1
        }
        return if (age in 13..120) String.format("%04d-%02d-%02d", year, month, day) else null
    }

    fun isSuspiciousEditPattern(
        originalName: String,
        newName: String,
        newBio: String
    ): Boolean {
        val combined = "$newName $newBio".lowercase()
        val hasInjectionAttempt = combined.contains("<script") ||
            combined.contains("javascript:") ||
            combined.contains("onerror=")
        val dramaticChange = originalName.isNotBlank() &&
            newName.isNotBlank() &&
            originalName != newName &&
            combined.contains("http://")
        return hasInjectionAttempt || dramaticChange
    }
}
