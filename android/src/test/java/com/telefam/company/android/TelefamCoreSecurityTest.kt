package com.telefam.company.android

import com.telefam.company.android.core.NativeCoreBridge
import com.telefam.company.android.local.CachedContactEntity
import com.telefam.company.android.network.ContactDirectoryItem
import com.telefam.company.android.network.ContactFollowMutationPayload
import com.telefam.company.android.network.ContactRelationshipState
import com.telefam.company.android.network.ContactsPagePayload
import com.telefam.company.android.network.CountryCatalog
import com.telefam.company.android.network.CountryDirectoryOption
import com.telefam.company.android.network.FirebaseAuthExchangePayload
import com.telefam.company.android.network.FirebasePhoneLinkPayload
import com.telefam.company.android.network.FirebasePhonePreflightPayload
import com.telefam.company.android.network.FirebasePhonePreflightResult
import com.telefam.company.android.security.ProfileFieldSanitizer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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

    @Test
    fun `cached contact entity maps dto roundtrip and contracts serialize cleanly`() {
        val dto = ContactDirectoryItem(
            id = "target_42",
            displayName = "Collins Rono",
            handle = "tele12524243",
            avatarUrl = "/api/v1/media/f1?exp=1900000000&sig=abc",
            countryIso = "KE",
            countryName = "Kenya",
            relationship = ContactRelationshipState.FOLLOW_BACK,
            mutualCount = 3,
            suggestionScore = 88,
            updatedAtEpochMillis = 1700000000000L
        )
        val entity = CachedContactEntity.fromDto("owner_1", dto, cachedAtEpochMillis = 1700000100000L)
        assertEquals("owner_1:target_42", entity.cacheKey)
        assertEquals("FOLLOW_BACK", entity.relationship)
        assertEquals(dto, entity.toContactDirectoryItem())

        val unknownStateEntity = entity.copy(relationship = "UNEXPECTED_STATE")
        assertEquals(ContactRelationshipState.NONE, unknownStateEntity.toContactDirectoryItem().relationship)

        val json = Json { ignoreUnknownKeys = true }
        val page = ContactsPagePayload(
            items = listOf(dto),
            page = 1,
            pageSize = 25,
            hasMore = true,
            nextPage = 2,
            syncedAtEpochMillis = 1700000100000L,
            availableCountries = listOf(CountryDirectoryOption("KE", "Kenya"))
        )
        val decodedPage = json.decodeFromString<ContactsPagePayload>(json.encodeToString(page))
        assertEquals(page, decodedPage)

        val mutation = ContactFollowMutationPayload(
            targetUserId = "target_42",
            relationship = ContactRelationshipState.FRIENDS,
            mutualCount = 4,
            serverTimeEpochMillis = 1700000200000L
        )
        val decodedMutation = json.decodeFromString<ContactFollowMutationPayload>(json.encodeToString(mutation))
        assertEquals(mutation, decodedMutation)
    }

    @Test
    fun `firebase auth contracts serialize and deserialize cleanly`() {
        val json = Json { ignoreUnknownKeys = true }

        val preflightReq = FirebasePhonePreflightPayload("KE", "+254", "712345678")
        assertEquals(
            preflightReq,
            json.decodeFromString<FirebasePhonePreflightPayload>(json.encodeToString(preflightReq))
        )

        val preflightRes = FirebasePhonePreflightResult(ok = true, formattedPhone = "+254712345678", resendCooldownSeconds = 30L)
        assertEquals(
            preflightRes,
            json.decodeFromString<FirebasePhonePreflightResult>(json.encodeToString(preflightRes))
        )

        val exchangeReq = FirebaseAuthExchangePayload(firebaseIdToken = "fb-jwt-123", suggestedCountryIso = "KE")
        assertEquals(
            exchangeReq,
            json.decodeFromString<FirebaseAuthExchangePayload>(json.encodeToString(exchangeReq))
        )

        val linkReq = FirebasePhoneLinkPayload(firebaseIdToken = "fb-jwt-link-456", countryIso = "US")
        assertEquals(
            linkReq,
            json.decodeFromString<FirebasePhoneLinkPayload>(json.encodeToString(linkReq))
        )
    }
}
