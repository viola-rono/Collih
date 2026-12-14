package com.telefam.company.backend.models

import kotlinx.serialization.Serializable

@Serializable
data class ApiErrorResponse(
    val ok: Boolean = false,
    val code: String = "REQUEST_ERROR",
    val message: String = "Error has occurred, try again",
    val retryAfterSeconds: Long? = null
)

@Serializable
data class SendOtpRequest(
    val countryIso: String,
    val dialCode: String,
    val phoneNumber: String
)

@Serializable
data class SendOtpResponse(
    val ok: Boolean = true,
    val formattedPhone: String,
    val resendCooldownSeconds: Long = 30L,
    val expiresInSeconds: Long = 300L
)

@Serializable
data class VerifyOtpRequest(
    val countryIso: String,
    val dialCode: String,
    val phoneNumber: String,
    val otpCode: String
)

@Serializable
data class GoogleSignInRequest(
    val idToken: String,
    val nonce: String? = null,
    val suggestedCountryIso: String? = null
)

@Serializable
data class FirebaseAuthExchangeRequest(
    val firebaseIdToken: String,
    val suggestedCountryIso: String? = null
)

@Serializable
data class FirebasePhonePreflightRequest(
    val countryIso: String,
    val dialCode: String,
    val phoneNumber: String
)

@Serializable
data class FirebasePhonePreflightResponse(
    val ok: Boolean = true,
    val formattedPhone: String,
    val resendCooldownSeconds: Long = 30L
)

@Serializable
data class FirebasePhoneLinkRequest(
    val firebaseIdToken: String,
    val countryIso: String? = null
)

@Serializable
data class RefreshTokenRequest(
    val refreshToken: String
)

@Serializable
data class UserProfileDto(
    val id: String,
    val handle: String,
    val displayName: String,
    val bio: String = "",
    val dateOfBirth: String? = null,
    val gender: String = "PREFER_NOT_TO_SAY",
    val countryIso: String = "KE",
    val authProvider: String = "PHONE",
    val phoneVerified: Boolean = false,
    val requiresPhoneVerification: Boolean = false,
    val phoneMasked: String? = null,
    val avatarUrl: String? = null,
    val backgroundUrls: List<String> = emptyList(),
    val verified: Boolean = false
)

@Serializable
data class UpdateProfileRequest(
    val displayName: String,
    val handle: String,
    val bio: String = "",
    val dateOfBirth: String? = null,
    val gender: String = "PREFER_NOT_TO_SAY",
    val countryIso: String = "KE"
)

@Serializable
data class MediaUploadResponse(
    val ok: Boolean = true,
    val mediaUrl: String,
    val slotIndex: Int = 0,
    val user: UserProfileDto
)

@Serializable
data class AuthSessionResponse(
    val ok: Boolean = true,
    val accessToken: String,
    val refreshToken: String,
    val expiresInSeconds: Long,
    val user: UserProfileDto
)

@Serializable
data class ComingSoonModulesDto(
    val stories: String = "coming_soon",
    val posts: String = "coming_soon",
    val reels: String = "coming_soon",
    val createPost: String = "coming_soon",
    val chats: String = "coming_soon",
    val profile: String = "coming_soon",
    val search: String = "coming_soon",
    val notifications: String = "coming_soon",
    val contacts: String = "coming_soon"
)

@Serializable
data class HomeOverviewResponse(
    val ok: Boolean = true,
    val user: UserProfileDto,
    val modules: ComingSoonModulesDto = ComingSoonModulesDto(),
    val syncedAtEpochMillis: Long
)

@Serializable
data class DeviceKeyBootstrapRequest(
    val deviceId: String,
    val platform: String
)

@Serializable
data class DeviceKeyBootstrapResponse(
    val ok: Boolean = true,
    val deviceKeyHex: String,
    val serverTimeEpochSeconds: Long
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
data class CountryOptionDto(
    val iso: String,
    val name: String
)

@Serializable
data class ContactDirectoryItemDto(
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
data class ContactsPageResponse(
    val ok: Boolean = true,
    val items: List<ContactDirectoryItemDto>,
    val page: Int,
    val pageSize: Int,
    val hasMore: Boolean,
    val nextPage: Int? = null,
    val syncedAtEpochMillis: Long,
    val availableCountries: List<CountryOptionDto> = emptyList()
)

@Serializable
data class ContactFollowMutationResponse(
    val ok: Boolean = true,
    val targetUserId: String,
    val relationship: ContactRelationshipState,
    val mutualCount: Int = 0,
    val serverTimeEpochMillis: Long
)
