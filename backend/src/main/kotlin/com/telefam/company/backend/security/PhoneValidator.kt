package com.telefam.company.backend.security

object PhoneValidator {
    private data class Rule(
        val minLen: Int,
        val maxLen: Int,
        val stripLeadingZero: Boolean,
        val allowedStarts: Set<Char>
    )

    private val countryRules = mapOf(
        "KE" to Rule(9, 9, true, setOf('1', '7')),
        "UG" to Rule(9, 9, true, setOf('3', '4', '7')),
        "TZ" to Rule(9, 9, true, setOf('6', '7')),
        "RW" to Rule(9, 9, true, setOf('7')),
        "ET" to Rule(9, 9, true, setOf('7', '9')),
        "NG" to Rule(10, 10, true, setOf('7', '8', '9')),
        "GH" to Rule(9, 9, true, setOf('2', '3', '5')),
        "ZA" to Rule(9, 9, true, setOf('6', '7', '8')),
        "EG" to Rule(10, 10, true, setOf('1')),
        "US" to Rule(10, 10, false, ('2'..'9').toSet()),
        "CA" to Rule(10, 10, false, ('2'..'9').toSet()),
        "GB" to Rule(10, 10, true, setOf('7')),
        "IN" to Rule(10, 10, true, setOf('6', '7', '8', '9')),
        "DE" to Rule(10, 11, true, setOf('1')),
        "FR" to Rule(9, 9, true, setOf('6', '7')),
        "AE" to Rule(9, 9, true, setOf('5')),
        "SA" to Rule(9, 9, true, setOf('5')),
        "BR" to Rule(10, 11, true, ('1'..'9').toSet()),
        "AU" to Rule(9, 9, true, setOf('4')),
        "JP" to Rule(10, 10, true, setOf('7', '8', '9')),
        "SG" to Rule(8, 8, false, setOf('8', '9'))
    )

    fun validateAndNormalize(isoCountry: String, dialCode: String, rawNumber: String): String? {
        val iso = isoCountry.trim().uppercase()
        if (!iso.matches(Regex("^[A-Z]{2}$"))) return null

        val dial = dialCode.filter { it.isDigit() }
        if (dial.isEmpty() || dial.length > 3 || dial.startsWith('0')) return null

        var subscriber = rawNumber.filter { it.isDigit() }
        if (subscriber.length > dial.length + 6 && subscriber.startsWith(dial)) {
            subscriber = subscriber.substring(dial.length)
        }

        val rule = countryRules[iso]
        if (rule != null) {
            if (rule.stripLeadingZero && subscriber.length == rule.maxLen + 1 && subscriber.startsWith('0')) {
                subscriber = subscriber.substring(1)
            }
            if (subscriber.length !in rule.minLen..rule.maxLen) return null
            if (rule.allowedStarts.isNotEmpty() && subscriber.first() !in rule.allowedStarts) return null
        } else {
            if (subscriber.startsWith('0')) {
                subscriber = subscriber.substring(1)
            }
            val total = dial.length + subscriber.length
            if (subscriber.length < 5 || total !in 7..15) return null
        }

        val e164 = "+$dial$subscriber"
        return if (e164.matches(Regex("^\\+[1-9][0-9]{6,14}$"))) e164 else null
    }
}
