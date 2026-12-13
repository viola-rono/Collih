package com.telefam.company.android.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.telefam.company.android.network.ContactDirectoryItem
import com.telefam.company.android.network.ContactRelationshipState
import com.telefam.company.android.security.CachedUserProfile
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object UploadQueueStatus {
    const val QUEUED = "QUEUED"
    const val UPLOADING = "UPLOADING"
    const val FAILED = "FAILED"
    const val PHONE_VERIFY_REQUIRED = "PHONE_VERIFY_REQUIRED"
    const val COMPLETED = "COMPLETED"
}

object UploadTaskType {
    const val AVATAR = "AVATAR"
    const val BACKGROUND = "BACKGROUND"
    const val PROFILE_PATCH = "PROFILE_PATCH"
}

@Entity(tableName = "cached_owner_profile")
data class CachedProfileEntity(
    @PrimaryKey val userId: String,
    val handle: String,
    val displayName: String,
    val bio: String,
    val dateOfBirth: String?,
    val gender: String,
    val countryIso: String,
    val authProvider: String,
    val phoneVerified: Boolean,
    val requiresPhoneVerification: Boolean,
    val phoneMasked: String?,
    val avatarUrl: String?,
    val localAvatarPath: String?,
    val backgroundUrlsJson: String,
    val localBackgroundPathsJson: String,
    val updatedAtEpochMillis: Long
) {
    fun toCachedUserProfile(json: Json = Json { ignoreUnknownKeys = true }): CachedUserProfile {
        val remoteBgs = runCatching { json.decodeFromString<List<String>>(backgroundUrlsJson) }.getOrDefault(emptyList())
        val localBgs = runCatching { json.decodeFromString<List<String>>(localBackgroundPathsJson) }.getOrDefault(emptyList())
        val mergedBgs = if (localBgs.isNotEmpty()) localBgs else remoteBgs
        return CachedUserProfile(
            id = userId,
            handle = handle,
            displayName = displayName,
            bio = bio,
            dateOfBirth = dateOfBirth,
            gender = gender,
            countryIso = countryIso,
            authProvider = authProvider,
            phoneVerified = phoneVerified,
            requiresPhoneVerification = requiresPhoneVerification,
            phoneMasked = phoneMasked,
            avatarUrl = localAvatarPath ?: avatarUrl,
            backgroundUrls = mergedBgs.take(5),
            verified = false
        )
    }

    companion object {
        fun fromProfile(
            profile: CachedUserProfile,
            localAvatarPath: String? = null,
            localBackgroundPaths: List<String> = emptyList(),
            json: Json = Json { ignoreUnknownKeys = true }
        ): CachedProfileEntity = CachedProfileEntity(
            userId = profile.id,
            handle = profile.handle,
            displayName = profile.displayName,
            bio = profile.bio,
            dateOfBirth = profile.dateOfBirth,
            gender = profile.gender,
            countryIso = profile.countryIso,
            authProvider = profile.authProvider,
            phoneVerified = profile.phoneVerified,
            requiresPhoneVerification = profile.requiresPhoneVerification,
            phoneMasked = profile.phoneMasked,
            avatarUrl = profile.avatarUrl,
            localAvatarPath = localAvatarPath,
            backgroundUrlsJson = json.encodeToString(profile.backgroundUrls.take(5)),
            localBackgroundPathsJson = json.encodeToString(localBackgroundPaths.take(5)),
            updatedAtEpochMillis = System.currentTimeMillis()
        )
    }
}

@Entity(tableName = "pending_upload_queue")
data class PendingUploadEntity(
    @PrimaryKey val taskId: String,
    val userId: String,
    val taskType: String,
    val localFilePath: String?,
    val payloadJson: String?,
    val slotIndex: Int,
    val status: String,
    val progressPercent: Int,
    val retryCount: Int,
    val lastErrorMessage: String?,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long
)

object FollowActionType {
    const val FOLLOW = "FOLLOW"
    const val UNFOLLOW = "UNFOLLOW"
}

@Entity(
    tableName = "cached_contacts",
    indices = [
        Index(value = ["ownerUserId", "relationship"]),
        Index(value = ["ownerUserId", "countryIso"]),
        Index(value = ["ownerUserId", "suggestionScore"])
    ]
)
data class CachedContactEntity(
    @PrimaryKey val cacheKey: String,
    val ownerUserId: String,
    val targetUserId: String,
    val displayName: String,
    val handle: String,
    val avatarUrl: String?,
    val countryIso: String,
    val countryName: String,
    val relationship: String,
    val mutualCount: Int,
    val suggestionScore: Int,
    val updatedAtEpochMillis: Long,
    val cachedAtEpochMillis: Long
) {
    fun toContactDirectoryItem(): ContactDirectoryItem = ContactDirectoryItem(
        id = targetUserId,
        displayName = displayName,
        handle = handle,
        avatarUrl = avatarUrl,
        countryIso = countryIso,
        countryName = countryName,
        relationship = ContactRelationshipState.entries.firstOrNull { it.name == relationship }
            ?: ContactRelationshipState.NONE,
        mutualCount = mutualCount,
        suggestionScore = suggestionScore,
        updatedAtEpochMillis = updatedAtEpochMillis
    )

    companion object {
        fun keyFor(ownerUserId: String, targetUserId: String): String = "$ownerUserId:$targetUserId"

        fun fromDto(
            ownerUserId: String,
            dto: ContactDirectoryItem,
            cachedAtEpochMillis: Long
        ): CachedContactEntity = CachedContactEntity(
            cacheKey = keyFor(ownerUserId, dto.id),
            ownerUserId = ownerUserId,
            targetUserId = dto.id,
            displayName = dto.displayName,
            handle = dto.handle,
            avatarUrl = dto.avatarUrl,
            countryIso = dto.countryIso,
            countryName = dto.countryName,
            relationship = dto.relationship.name,
            mutualCount = dto.mutualCount,
            suggestionScore = dto.suggestionScore,
            updatedAtEpochMillis = dto.updatedAtEpochMillis,
            cachedAtEpochMillis = cachedAtEpochMillis
        )
    }
}

@Entity(tableName = "contacts_sync_state")
data class ContactsSyncStateEntity(
    @PrimaryKey val ownerUserId: String,
    val lastSyncedEpochMillis: Long,
    val availableCountriesJson: String
)

@Entity(
    tableName = "pending_follow_actions",
    indices = [
        Index(value = ["ownerUserId", "createdAtEpochMillis"])
    ]
)
data class PendingFollowActionEntity(
    @PrimaryKey val targetKey: String,
    val ownerUserId: String,
    val targetUserId: String,
    val actionType: String,
    val previousRelationship: String,
    val optimisticRelationship: String,
    val createdAtEpochMillis: Long
)
