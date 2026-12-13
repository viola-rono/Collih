package com.telefam.company.android.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.telefam.company.android.local.CachedProfileEntity
import com.telefam.company.android.local.TelefamLocalDao
import com.telefam.company.android.local.TelefamLocalDatabase
import com.telefam.company.android.local.UploadQueueStatus
import com.telefam.company.android.local.UploadTaskType
import com.telefam.company.android.network.NetworkResult
import com.telefam.company.android.network.TelefamNetworkClient
import com.telefam.company.android.network.UpdateProfilePayload
import com.telefam.company.android.security.CachedUserProfile
import com.telefam.company.android.security.KeystoreVault
import com.telefam.company.android.security.PlayIntegrityProvider
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.TimeUnit

enum class QueueFlushOutcome {
    ALL_DONE,
    RETRY_LATER,
    PHONE_VERIFICATION_REQUIRED,
    UNAUTHORIZED,
    DEVICE_BLOCKED
}

class ProfileSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val baseUrl = inputData.getString(KEY_BASE_URL) ?: return Result.failure()
        val isDebug = inputData.getBoolean(KEY_IS_DEBUG, false)
        val vault = KeystoreVault(applicationContext)
        val existing = vault.loadSession() ?: return Result.success()
        val dao = TelefamLocalDatabase.getInstance(applicationContext).telefamDao()

        val client = TelefamNetworkClient(
            context = applicationContext,
            baseUrl = baseUrl,
            vault = vault,
            integrityProvider = PlayIntegrityProvider(applicationContext),
            isDebugBuild = isDebug
        )

        return when (flushPendingUploads(dao, client, vault, existing.user.id)) {
            QueueFlushOutcome.RETRY_LATER -> Result.retry()
            QueueFlushOutcome.UNAUTHORIZED -> Result.failure()
            QueueFlushOutcome.DEVICE_BLOCKED -> Result.failure()
            QueueFlushOutcome.PHONE_VERIFICATION_REQUIRED -> Result.success()
            QueueFlushOutcome.ALL_DONE -> {
                when (val overview = client.fetchHomeOverview()) {
                    is NetworkResult.Success -> {
                        val latest = vault.loadSession() ?: existing
                        val syncedUser = overview.data.user
                        vault.saveSession(
                            latest.copy(
                                user = syncedUser,
                                needsServerSync = false,
                                lastSyncedEpochMillis = System.currentTimeMillis()
                            )
                        )
                        dao.upsertProfile(CachedProfileEntity.fromProfile(syncedUser))
                        Result.success()
                    }
                    NetworkResult.NoInternet -> Result.retry()
                    NetworkResult.Unauthorized -> Result.failure()
                    else -> Result.retry()
                }
            }
        }
    }

    companion object {
        const val UNIQUE_SYNC_WORK = "telefam_profile_background_sync"
        const val KEY_BASE_URL = "base_url"
        const val KEY_IS_DEBUG = "is_debug"
        private val json = Json { ignoreUnknownKeys = true }

        suspend fun flushPendingUploads(
            dao: TelefamLocalDao,
            client: TelefamNetworkClient,
            vault: KeystoreVault,
            userId: String,
            onProfileUpdated: ((CachedUserProfile) -> Unit)? = null
        ): QueueFlushOutcome {
            val tasks = dao.getActionableUploads(userId)
            for (task in tasks) {
                val now = System.currentTimeMillis()
                dao.updateUploadProgress(task.taskId, UploadQueueStatus.UPLOADING, 5, null, now)

                val result: NetworkResult<CachedUserProfile> = when (task.taskType) {
                    UploadTaskType.AVATAR -> {
                        val file = task.localFilePath?.let { File(it) }
                        if (file == null || !file.exists()) {
                            dao.deleteUpload(task.taskId)
                            continue
                        }
                        val bytes = file.readBytes()
                        when (val up = client.uploadAvatar(bytes) { pct ->
                            runBlocking {
                                dao.updateUploadProgress(
                                    task.taskId,
                                    UploadQueueStatus.UPLOADING,
                                    pct,
                                    null,
                                    System.currentTimeMillis()
                                )
                            }
                        }) {
                            is NetworkResult.Success -> {
                                file.delete()
                                NetworkResult.Success(up.data.user)
                            }
                            is NetworkResult.RateLimited -> NetworkResult.RateLimited(up.retryAfterSeconds)
                            NetworkResult.PhoneVerificationRequired -> NetworkResult.PhoneVerificationRequired
                            NetworkResult.UsernameTaken -> NetworkResult.UsernameTaken
                            NetworkResult.ValidationRejected -> NetworkResult.ValidationRejected
                            NetworkResult.NoInternet -> NetworkResult.NoInternet
                            NetworkResult.DeviceBlocked -> NetworkResult.DeviceBlocked
                            NetworkResult.Unauthorized -> NetworkResult.Unauthorized
                            NetworkResult.ServerError -> NetworkResult.ServerError
                        }
                    }

                    UploadTaskType.BACKGROUND -> {
                        val file = task.localFilePath?.let { File(it) }
                        if (file == null || !file.exists()) {
                            dao.deleteUpload(task.taskId)
                            continue
                        }
                        val bytes = file.readBytes()
                        val slotArg = if (task.slotIndex in 0..4) task.slotIndex else null
                        when (val up = client.uploadBackground(bytes, slotArg) { pct ->
                            runBlocking {
                                dao.updateUploadProgress(
                                    task.taskId,
                                    UploadQueueStatus.UPLOADING,
                                    pct,
                                    null,
                                    System.currentTimeMillis()
                                )
                            }
                        }) {
                            is NetworkResult.Success -> {
                                file.delete()
                                NetworkResult.Success(up.data.user)
                            }
                            is NetworkResult.RateLimited -> NetworkResult.RateLimited(up.retryAfterSeconds)
                            NetworkResult.PhoneVerificationRequired -> NetworkResult.PhoneVerificationRequired
                            NetworkResult.UsernameTaken -> NetworkResult.UsernameTaken
                            NetworkResult.ValidationRejected -> NetworkResult.ValidationRejected
                            NetworkResult.NoInternet -> NetworkResult.NoInternet
                            NetworkResult.DeviceBlocked -> NetworkResult.DeviceBlocked
                            NetworkResult.Unauthorized -> NetworkResult.Unauthorized
                            NetworkResult.ServerError -> NetworkResult.ServerError
                        }
                    }

                    UploadTaskType.PROFILE_PATCH -> {
                        val payload = task.payloadJson?.let {
                            runCatching { json.decodeFromString<UpdateProfilePayload>(it) }.getOrNull()
                        }
                        if (payload == null) {
                            dao.deleteUpload(task.taskId)
                            continue
                        }
                        dao.updateUploadProgress(task.taskId, UploadQueueStatus.UPLOADING, 45, null, now)
                        client.updateProfile(payload)
                    }

                    else -> {
                        dao.deleteUpload(task.taskId)
                        continue
                    }
                }

                when (result) {
                    is NetworkResult.Success -> {
                        dao.updateUploadProgress(
                            task.taskId,
                            UploadQueueStatus.COMPLETED,
                            100,
                            null,
                            System.currentTimeMillis()
                        )
                        dao.deleteUpload(task.taskId)
                        val latest = vault.loadSession()
                        if (latest != null) {
                            vault.saveSession(
                                latest.copy(
                                    user = result.data,
                                    needsServerSync = false,
                                    lastSyncedEpochMillis = System.currentTimeMillis()
                                )
                            )
                        }
                        val existingEntity = dao.getProfile(userId)
                        val remainingUploads = dao.getActionableUploads(userId)
                        val stillPendingAvatar = remainingUploads.any { it.taskType == UploadTaskType.AVATAR }
                        val stillPendingBgs = remainingUploads.any { it.taskType == UploadTaskType.BACKGROUND }
                        dao.upsertProfile(
                            CachedProfileEntity.fromProfile(
                                profile = result.data,
                                localAvatarPath = if (stillPendingAvatar) existingEntity?.localAvatarPath else null,
                                localBackgroundPaths = if (stillPendingBgs) {
                                    runCatching {
                                        json.decodeFromString<List<String>>(existingEntity?.localBackgroundPathsJson ?: "[]")
                                    }.getOrDefault(emptyList())
                                } else {
                                    emptyList()
                                }
                            )
                        )
                        onProfileUpdated?.invoke(result.data)
                    }

                    NetworkResult.NoInternet -> {
                        dao.updateUploadProgress(
                            task.taskId,
                            UploadQueueStatus.QUEUED,
                            0,
                            "No internet, try again",
                            System.currentTimeMillis()
                        )
                        return QueueFlushOutcome.RETRY_LATER
                    }

                    NetworkResult.PhoneVerificationRequired -> {
                        dao.markUploadFailed(
                            task.taskId,
                            UploadQueueStatus.PHONE_VERIFY_REQUIRED,
                            "Verify phone number",
                            System.currentTimeMillis()
                        )
                        val cur = dao.getProfile(userId)
                        if (cur != null) {
                            dao.upsertProfile(cur.copy(requiresPhoneVerification = true))
                        }
                        return QueueFlushOutcome.PHONE_VERIFICATION_REQUIRED
                    }

                    NetworkResult.Unauthorized -> return QueueFlushOutcome.UNAUTHORIZED
                    NetworkResult.DeviceBlocked -> return QueueFlushOutcome.DEVICE_BLOCKED

                    NetworkResult.UsernameTaken -> {
                        dao.markUploadFailed(
                            task.taskId,
                            UploadQueueStatus.FAILED,
                            "Username unavailable",
                            System.currentTimeMillis()
                        )
                    }

                    NetworkResult.ValidationRejected,
                    is NetworkResult.RateLimited,
                    NetworkResult.ServerError -> {
                        dao.markUploadFailed(
                            task.taskId,
                            UploadQueueStatus.FAILED,
                            "Error has occurred, try again",
                            System.currentTimeMillis()
                        )
                        if (result is NetworkResult.ServerError || result is NetworkResult.RateLimited) {
                            return QueueFlushOutcome.RETRY_LATER
                        }
                    }
                }
            }
            return QueueFlushOutcome.ALL_DONE
        }

        fun enqueueWhenConnected(context: Context, baseUrl: String, isDebug: Boolean) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()

                val data = Data.Builder()
                    .putString(KEY_BASE_URL, baseUrl)
                    .putBoolean(KEY_IS_DEBUG, isDebug)
                    .build()

                val request = OneTimeWorkRequestBuilder<ProfileSyncWorker>()
                    .setConstraints(constraints)
                    .setInputData(data)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                    .build()

                WorkManager.getInstance(context).enqueueUniqueWork(
                    UNIQUE_SYNC_WORK,
                    ExistingWorkPolicy.REPLACE,
                    request
                )
            }
        }
    }
}
