package com.telefam.company.android

import com.telefam.company.android.core.NativeCoreBridge
import com.telefam.company.android.network.CountryCatalog
import com.telefam.company.android.security.ProfileFieldSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class TelefamCoreSecurityTest {

    @Test
    fun `hmac sha256 matches RFC 4231 test vector`() {
        val mac = NativeCoreBridge.hmacSha256Hex(
            "Jefe".toByteArray(Charsets.UTF_8),
            "what do ya want for nothing?".toByteArray(Charsets.UTF_8)
        )
        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", mac)
    }

    @Test
    fun `phone validation enforces per-country rules`() {
        assertEquals("+254712345678", NativeCoreBridge.validateAndFormatPhone("KE", "+254", "0712 345678"))
        assertEquals("+254712345678", NativeCoreBridge.validateAndFormatPhone("KE", "+254", "712345678"))
        assertNull(NativeCoreBridge.validateAndFormatPhone("KE", "+254", "512345678"))
        assertNull(NativeCoreBridge.validateAndFormatPhone("KE", "+254", "7123"))

        assertEquals("+12025550143", NativeCoreBridge.validateAndFormatPhone("US", "+1", "202-555-0143"))
        assertNull(NativeCoreBridge.validateAndFormatPhone("US", "+1", "1025550143"))

        assertEquals("+447700900123", NativeCoreBridge.validateAndFormatPhone("GB", "+44", "07700 900123"))
    }

    @Test
    fun `country catalog search matches by name, iso, and dial code`() {
        assertTrue(CountryCatalog.search("kenya").any { it.isoCode == "KE" })
        assertTrue(CountryCatalog.search("+254").any { it.isoCode == "KE" })
        assertTrue(CountryCatalog.search("US").any { it.isoCode == "US" })
    }

    @Test
    fun `profile field sanitizer strips dangerous characters and enforces age 13+`() {
        assertEquals("Telefam User", ProfileFieldSanitizer.sanitizeDisplayName("  <Telefam>\n   'User'  "))
        assertEquals("tele283838", ProfileFieldSanitizer.sanitizeUsernameInput("@Tele283838!#"))
        assertEquals("Dev & Builder", ProfileFieldSanitizer.sanitizeBio("<b>Dev</b> & Builder"))
        assertTrue(ProfileFieldSanitizer.isValidUsername("tele283838"))
        assertFalse(ProfileFieldSanitizer.isValidUsername("ab"))

        val utc = TimeZone.getTimeZone("UTC")
        val cal12 = Calendar.getInstance(utc).apply { add(Calendar.YEAR, -12) }
        val dob12 = String.format(
            "%04d-%02d-%02d",
            cal12.get(Calendar.YEAR),
            cal12.get(Calendar.MONTH) + 1,
            cal12.get(Calendar.DAY_OF_MONTH)
        )
        assertNull(ProfileFieldSanitizer.validateDobAge13Plus(dob12))

        val cal13 = Calendar.getInstance(utc).apply {
            add(Calendar.YEAR, -13)
            add(Calendar.DAY_OF_MONTH, -1)
        }
        val dob13 = String.format(
            "%04d-%02d-%02d",
            cal13.get(Calendar.YEAR),
            cal13.get(Calendar.MONTH) + 1,
            cal13.get(Calendar.DAY_OF_MONTH)
        )
        assertNotNull(ProfileFieldSanitizer.validateDobAge13Plus(dob13))
        assertNull(ProfileFieldSanitizer.validateDobAge13Plus("2099-01-01"))

        assertTrue(
            ProfileFieldSanitizer.isSuspiciousEditPattern(
                originalName = "Google Dev",
                newName = "Google Dev",
                newBio = "<script>alert(1)</script>"
            )
        )
    }
}
