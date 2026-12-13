package com.telefam.company.android.network

import android.content.Context
import android.telephony.TelephonyManager
import java.util.Locale

data class CountryOption(
    val isoCode: String,
    val name: String,
    val dialCode: String,
    val flagEmoji: String,
    val sampleHint: String
)

object CountryCatalog {
    val countries: List<CountryOption> = listOf(
        CountryOption("KE", "Kenya", "+254", "\uD83C\uDDF0\uD83C\uDDEA", "712 345678"),
        CountryOption("UG", "Uganda", "+256", "\uD83C\uDDFA\uD83C\uDDEC", "712 345678"),
        CountryOption("TZ", "Tanzania", "+255", "\uD83C\uDDF9\uD83C\uDDFF", "712 345678"),
        CountryOption("RW", "Rwanda", "+250", "\uD83C\uDDF7\uD83C\uDDFC", "788 123456"),
        CountryOption("ET", "Ethiopia", "+251", "\uD83C\uDDEA\uD83C\uDDF9", "911 123456"),
        CountryOption("NG", "Nigeria", "+234", "\uD83C\uDDF3\uD83C\uDDEC", "801 234 5678"),
        CountryOption("GH", "Ghana", "+233", "\uD83C\uDDEC\uD83C\uDDED", "241 234 567"),
        CountryOption("ZA", "South Africa", "+27", "\uD83C\uDDFF\uD83C\uDDE6", "82 123 4567"),
        CountryOption("EG", "Egypt", "+20", "\uD83C\uDDEA\uD83C\uDDEC", "100 123 4567"),
        CountryOption("US", "United States", "+1", "\uD83C\uDDFA\uD83C\uDDF8", "202 555 0143"),
        CountryOption("CA", "Canada", "+1", "\uD83C\uDDE8\uD83C\uDDE6", "416 555 0199"),
        CountryOption("GB", "United Kingdom", "+44", "\uD83C\uDDEC\uD83C\uDDE7", "7700 900123"),
        CountryOption("IN", "India", "+91", "\uD83C\uDDEE\uD83C\uDDF3", "98765 43210"),
        CountryOption("DE", "Germany", "+49", "\uD83C\uDDE9\uD83C\uDDEA", "1512 3456789"),
        CountryOption("FR", "France", "+33", "\uD83C\uDDEB\uD83C\uDDF7", "612 345678"),
        CountryOption("AE", "United Arab Emirates", "+971", "\uD83C\uDDE6\uD83C\uDDEA", "50 123 4567"),
        CountryOption("SA", "Saudi Arabia", "+966", "\uD83C\uDDF8\uD83C\uDDE6", "50 123 4567"),
        CountryOption("BR", "Brazil", "+55", "\uD83C\uDDE7\uD83C\uDDF7", "11 91234 5678"),
        CountryOption("AU", "Australia", "+61", "\uD83C\uDDE6\uD83C\uDDFA", "412 345 678"),
        CountryOption("JP", "Japan", "+81", "\uD83C\uDDEF\uD83C\uDDF5", "90 1234 5678"),
        CountryOption("SG", "Singapore", "+65", "\uD83C\uDDF8\uD83C\uDDEC", "8123 4567"),
        CountryOption("NL", "Netherlands", "+31", "\uD83C\uDDF3\uD83C\uDDF1", "612 345678"),
        CountryOption("IT", "Italy", "+39", "\uD83C\uDDEE\uD83C\uDDF9", "312 345 6789"),
        CountryOption("ES", "Spain", "+34", "\uD83C\uDDEA\uD83C\uDDF8", "612 345 678"),
        CountryOption("SE", "Sweden", "+46", "\uD83C\uDDF8\uD83C\uDDEA", "70 123 4567"),
        CountryOption("ID", "Indonesia", "+62", "\uD83C\uDDEE\uD83C\uDDE9", "812 345 6789"),
        CountryOption("PH", "Philippines", "+63", "\uD83C\uDDF5\uD83C\uDDED", "917 123 4567"),
        CountryOption("PK", "Pakistan", "+92", "\uD83C\uDDF5\uD83C\uDDF0", "300 1234567"),
        CountryOption("MA", "Morocco", "+212", "\uD83C\uDDF2\uD83C\uDDE6", "612 345678")
    )

    /**
     * Uses device hardware/SIM & locale signals strictly as a UX convenience hint
     * to suggest the initial country code; never trusted by the backend.
     */
    fun suggestInitialCountry(context: Context): CountryOption {
        val tm = runCatching {
            context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        }.getOrNull()

        val candidates = listOfNotNull(
            tm?.simCountryIso?.trim()?.uppercase()?.takeIf { it.length == 2 },
            tm?.networkCountryIso?.trim()?.uppercase()?.takeIf { it.length == 2 },
            Locale.getDefault().country.trim().uppercase().takeIf { it.length == 2 }
        )

        for (iso in candidates) {
            countries.firstOrNull { it.isoCode == iso }?.let { return it }
        }
        return countries.first() // Default Kenya +254
    }

    fun byIso(iso: String?): CountryOption? {
        val clean = iso?.trim()?.uppercase().orEmpty()
        return countries.firstOrNull { it.isoCode == clean }
    }

    fun search(query: String): List<CountryOption> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return countries
        return countries.filter {
            it.name.lowercase().contains(q) ||
                it.dialCode.contains(q) ||
                it.isoCode.lowercase().contains(q)
        }
    }
}
