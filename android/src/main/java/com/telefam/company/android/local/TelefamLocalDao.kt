package com.telefam.company.android.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface TelefamLocalDao {

    @Query("SELECT * FROM cached_owner_profile WHERE userId = :userId LIMIT 1")
    fun observeProfile(userId: String): Flow<CachedProfileEntity?>

    @Query("SELECT * FROM cached_owner_profile WHERE userId = :userId LIMIT 1")
    suspend fun getProfile(userId: String): CachedProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(entity: CachedProfileEntity)

    @Query("DELETE FROM cached_owner_profile")
    suspend fun clearAllProfiles()

    @Query(
        "SELECT * FROM pending_upload_queue " +
            "WHERE userId = :userId AND status != 'COMPLETED' " +
            "ORDER BY createdAtEpochMillis ASC"
    )
    fun observePendingUploads(userId: String): Flow<List<PendingUploadEntity>>

    @Query(
        "SELECT * FROM pending_upload_queue " +
            "WHERE userId = :userId AND status IN ('QUEUED', 'FAILED') " +
            "ORDER BY createdAtEpochMillis ASC"
    )
    suspend fun getActionableUploads(userId: String): List<PendingUploadEntity>

    @Query(
        "SELECT * FROM pending_upload_queue " +
            "WHERE userId = :userId AND status = 'PHONE_VERIFY_REQUIRED' " +
            "ORDER BY createdAtEpochMillis ASC"
    )
    suspend fun getPhoneGatedUploads(userId: String): List<PendingUploadEntity>

    @Query("SELECT * FROM pending_upload_queue WHERE taskId = :taskId LIMIT 1")
    suspend fun getUploadById(taskId: String): PendingUploadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUpload(task: PendingUploadEntity)

    @Query(
        "UPDATE pending_upload_queue SET status = :status, progressPercent = :progress, " +
            "lastErrorMessage = :errorMessage, updatedAtEpochMillis = :updatedAt WHERE taskId = :taskId"
    )
    suspend fun updateUploadProgress(
        taskId: String,
        status: String,
        progress: Int,
        errorMessage: String?,
        updatedAt: Long
    )

    @Query(
        "UPDATE pending_upload_queue SET status = :status, retryCount = retryCount + 1, " +
            "lastErrorMessage = :errorMessage, updatedAtEpochMillis = :updatedAt WHERE taskId = :taskId"
    )
    suspend fun markUploadFailed(
        taskId: String,
        status: String,
        errorMessage: String?,
        updatedAt: Long
    )

    @Query(
        "UPDATE pending_upload_queue SET status = 'QUEUED', lastErrorMessage = NULL, " +
            "updatedAtEpochMillis = :updatedAt WHERE userId = :userId AND status = 'PHONE_VERIFY_REQUIRED'"
    )
    suspend fun releasePhoneGatedUploads(userId: String, updatedAt: Long)

    @Query("DELETE FROM pending_upload_queue WHERE taskId = :taskId")
    suspend fun deleteUpload(taskId: String)

    @Query("DELETE FROM pending_upload_queue")
    suspend fun clearAllUploads()

    // Contacts directory offline cache
    @Query(
        "SELECT * FROM cached_contacts " +
            "WHERE ownerUserId = :ownerUserId " +
            "ORDER BY suggestionScore DESC, updatedAtEpochMillis DESC, displayName ASC"
    )
    fun observeCachedContacts(ownerUserId: String): Flow<List<CachedContactEntity>>

    @Query(
        "SELECT * FROM cached_contacts " +
            "WHERE ownerUserId = :ownerUserId " +
            "ORDER BY suggestionScore DESC, updatedAtEpochMillis DESC, displayName ASC"
    )
    suspend fun getCachedContacts(ownerUserId: String): List<CachedContactEntity>

    @Query("SELECT * FROM cached_contacts WHERE ownerUserId = :ownerUserId AND targetUserId = :targetUserId LIMIT 1")
    suspend fun getCachedContact(ownerUserId: String, targetUserId: String): CachedContactEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedContacts(items: List<CachedContactEntity>)

    @Query(
        "UPDATE cached_contacts SET relationship = :relationship, updatedAtEpochMillis = :updatedAtEpochMillis " +
            "WHERE ownerUserId = :ownerUserId AND targetUserId = :targetUserId"
    )
    suspend fun updateCachedContactRelationship(
        ownerUserId: String,
        targetUserId: String,
        relationship: String,
        updatedAtEpochMillis: Long
    )

    @Query(
        "UPDATE cached_contacts SET relationship = :relationship, mutualCount = :mutualCount, " +
            "updatedAtEpochMillis = :updatedAtEpochMillis " +
            "WHERE ownerUserId = :ownerUserId AND targetUserId = :targetUserId"
    )
    suspend fun updateCachedContactRelationshipAndMutuals(
        ownerUserId: String,
        targetUserId: String,
        relationship: String,
        mutualCount: Int,
        updatedAtEpochMillis: Long
    )

    @Query("DELETE FROM cached_contacts WHERE ownerUserId = :ownerUserId")
    suspend fun deleteContactsForOwner(ownerUserId: String)

    @Transaction
    suspend fun replaceOwnerContactsDirectory(ownerUserId: String, items: List<CachedContactEntity>) {
        deleteContactsForOwner(ownerUserId)
        if (items.isNotEmpty()) {
            upsertCachedContacts(items)
        }
    }

    @Query("DELETE FROM cached_contacts")
    suspend fun clearAllContacts()

    @Query("SELECT * FROM contacts_sync_state WHERE ownerUserId = :ownerUserId LIMIT 1")
    fun observeContactsSyncState(ownerUserId: String): Flow<ContactsSyncStateEntity?>

    @Query("SELECT * FROM contacts_sync_state WHERE ownerUserId = :ownerUserId LIMIT 1")
    suspend fun getContactsSyncState(ownerUserId: String): ContactsSyncStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertContactsSyncState(state: ContactsSyncStateEntity)

    @Query("DELETE FROM contacts_sync_state")
    suspend fun clearAllContactsSyncStates()

    // Offline follow/unfollow queue
    @Query("SELECT COUNT(*) FROM pending_follow_actions WHERE ownerUserId = :ownerUserId")
    fun observePendingFollowCount(ownerUserId: String): Flow<Int>

    @Query("SELECT * FROM pending_follow_actions WHERE targetKey = :targetKey LIMIT 1")
    suspend fun getPendingFollowAction(targetKey: String): PendingFollowActionEntity?

    @Query("SELECT * FROM pending_follow_actions WHERE ownerUserId = :ownerUserId ORDER BY createdAtEpochMillis ASC")
    suspend fun getPendingFollowActions(ownerUserId: String): List<PendingFollowActionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPendingFollowAction(action: PendingFollowActionEntity)

    @Query("DELETE FROM pending_follow_actions WHERE targetKey = :targetKey")
    suspend fun deletePendingFollowAction(targetKey: String)

    @Query("DELETE FROM pending_follow_actions WHERE ownerUserId = :ownerUserId")
    suspend fun clearPendingFollowActionsForOwner(ownerUserId: String)

    @Query("DELETE FROM pending_follow_actions")
    suspend fun clearAllPendingFollowActions()
}
