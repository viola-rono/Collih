package com.telefam.company.android.network

import com.telefam.company.android.security.CachedUserProfile
import kotlinx.serialization.Serializable

@Serializable
data class ApiErrorPayload(
    val ok: Boolean = false,
    val code: String = "REQUEST_ERROR",
    val message: String = "Error has occurred, try again",
    val retryAfterSeconds: Long? = null
)

@Serializable
data class DeviceKeyBootstrapPayload(
    val deviceId: String,
    val platform: String = "android"
)

@Serializable
data class DeviceKeyBootstrapResult(
    val ok: Boolean = true,
    val deviceKeyHex: String,
    val serverTimeEpochSeconds: Long
)

@Serializable
data class SendOtpPayload(
    val countryIso: String,
    val dialCode: String,
    val phoneNumber: String
)

@Serializable
data class SendOtpResult(
    val ok: Boolean = true,
    val formattedPhone: String,
    val resendCooldownSeconds: Long = 30L,
    val expiresInSeconds: Long = 300L
)

@Serializable
data class VerifyOtpPayload(
    val countryIso: String,
    val dialCode: String,
    val phoneNumber: String,
    val otpCode: String
)

@Serializable
data class GoogleSignInPayload(
    val idToken: String,
    val nonce: String? = null,
    val suggestedCountryIso: String? = null
)

@Serializable
data class FirebaseAuthExchangePayload(
    val firebaseIdToken: String,
    val suggestedCountryIso: String? = null
)

@Serializable
data class FirebasePhonePreflightPayload(
    val countryIso: String,
    val dialCode: String,
    val phoneNumber: String
)

@Serializable
data class FirebasePhonePreflightResult(
    val ok: Boolean = true,
    val formattedPhone: String,
    val resendCooldownSeconds: Long = 30L
)

@Serializable
data class FirebasePhoneLinkPayload(
    val firebaseIdToken: String,
    val countryIso: String? = null
)

@Serializable
data class RefreshPayload(
    val refreshToken: String
)

@Serializable
data class UpdateProfilePayload(
    val displayName: String,
    val handle: String,
    val bio: String = "",
    val dateOfBirth: String? = null,
    val gender: String = "PREFER_NOT_TO_SAY",
    val countryIso: String = "KE"
)

@Serializable
data class MediaUploadResult(
    val ok: Boolean = true,
    val mediaUrl: String,
    val slotIndex: Int = 0,
    val user: CachedUserProfile
)

@Serializable
data class AuthSessionPayload(
    val ok: Boolean = true,
    val accessToken: String,
    val refreshToken: String,
    val expiresInSeconds: Long,
    val user: CachedUserProfile
)

@Serializable
data class HomeOverviewPayload(
    val ok: Boolean = true,
    val user: CachedUserProfile,
    val syncedAtEpochMillis: Long
)

@Serializable
enum class ContactRelationshipState {
    NONE,
    FOLLOW_BACK,
    FOLLOWING,
    FRIENDS
}

@Serializable
enum class ContactTabFilter {
    ALL,
    FOLLOWERS,
    FOLLOWING
}

@Serializable
enum class ContactSortOption {
    DEFAULT,
    MUTUALS,
    COUNTRY,
    NEWEST
}

@Serializable
data class CountryDirectoryOption(
    val iso: String,
    val name: String
)

@Serializable
data class ContactDirectoryItem(
    val id: String,
    val displayName: String,
    val handle: String,
    val avatarUrl: String? = null,
    val countryIso: String,
    val countryName: String,
    val relationship: ContactRelationshipState,
    val mutualCount: Int = 0,
    val suggestionScore: Int = 0,
    val updatedAtEpochMillis: Long
)

@Serializable
data class ContactsPagePayload(
    val ok: Boolean = true,
    val items: List<ContactDirectoryItem>,
    val page: Int,
    val pageSize: Int,
    val hasMore: Boolean,
    val nextPage: Int? = null,
    val syncedAtEpochMillis: Long,
    val availableCountries: List<CountryDirectoryOption> = emptyList()
)

@Serializable
data class ContactFollowMutationPayload(
    val ok: Boolean = true,
    val targetUserId: String,
    val relationship: ContactRelationshipState,
    val mutualCount: Int = 0,
    val serverTimeEpochMillis: Long
)
