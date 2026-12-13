package com.telefam.company.android.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.telefam.company.android.local.CachedContactEntity
import com.telefam.company.android.local.ContactsSyncStateEntity
import com.telefam.company.android.local.FollowActionType
import com.telefam.company.android.local.TelefamLocalDao
import com.telefam.company.android.local.TelefamLocalDatabase
import com.telefam.company.android.network.ContactSortOption
import com.telefam.company.android.network.ContactTabFilter
import com.telefam.company.android.network.NetworkResult
import com.telefam.company.android.network.TelefamNetworkClient
import com.telefam.company.android.security.KeystoreVault
import com.telefam.company.android.security.PlayIntegrityProvider
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit

sealed interface FollowQueueFlushOutcome {
    data object AllDone : FollowQueueFlushOutcome
    data object RetryLater : FollowQueueFlushOutcome
    data class RateLimitedRollback(val message: String) : FollowQueueFlushOutcome
    data object Unauthorized : FollowQueueFlushOutcome
    data object DeviceBlocked : FollowQueueFlushOutcome
}

class ContactsSyncWorker(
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

        val flushOutcome = flushPendingFollowActions(dao, client, existing.user.id)
        return when (flushOutcome) {
            FollowQueueFlushOutcome.RetryLater -> Result.retry()
            FollowQueueFlushOutcome.Unauthorized,
            FollowQueueFlushOutcome.DeviceBlocked -> Result.failure()
            is FollowQueueFlushOutcome.RateLimitedRollback,
            FollowQueueFlushOutcome.AllDone -> {
                refreshDefaultDirectoryToCache(dao, client, existing.user.id)
            }
        }
    }

    private suspend fun refreshDefaultDirectoryToCache(
        dao: TelefamLocalDao,
        client: TelefamNetworkClient,
        ownerUserId: String
    ): Result {
        return when (
            val page = client.fetchContacts(
                tab = ContactTabFilter.ALL,
                sort = ContactSortOption.DEFAULT,
                page = 0,
                pageSize = 25
            )
        ) {
            is NetworkResult.Success -> {
                val now = System.currentTimeMillis()
                val pendingByTarget = dao.getPendingFollowActions(ownerUserId)
                    .associateBy { it.targetUserId }
                val entities = page.data.items.map { item ->
                    val pending = pendingByTarget[item.id]
                    val adjusted = if (pending != null) {
                        item.copy(
                            relationship = runCatching {
                                com.telefam.company.android.network.ContactRelationshipState.valueOf(pending.optimisticRelationship)
                            }.getOrDefault(item.relationship)
                        )
                    } else {
                        item
                    }
                    CachedContactEntity.fromDto(ownerUserId, adjusted, cachedAtEpochMillis = now)
                }
                dao.replaceOwnerContactsDirectory(ownerUserId, entities)
                dao.upsertContactsSyncState(
                    ContactsSyncStateEntity(
                        ownerUserId = ownerUserId,
                        lastSyncedEpochMillis = page.data.syncedAtEpochMillis,
                        availableCountriesJson = json.encodeToString(page.data.availableCountries)
                    )
                )
                Result.success()
            }
            NetworkResult.NoInternet -> Result.retry()
            NetworkResult.Unauthorized,
            NetworkResult.DeviceBlocked -> Result.failure()
            else -> Result.retry()
        }
    }

    companion object {
        const val UNIQUE_HOURLY_CONTACTS_WORK = "telefam_contacts_hourly_refresh"
        const val UNIQUE_FOLLOW_FLUSH_WORK = "telefam_contacts_follow_flush"
        const val KEY_BASE_URL = "base_url"
        const val KEY_IS_DEBUG = "is_debug"
        private val json = Json { ignoreUnknownKeys = true }

        suspend fun flushPendingFollowActions(
            dao: TelefamLocalDao,
            client: TelefamNetworkClient,
            ownerUserId: String
        ): FollowQueueFlushOutcome {
            val actions = dao.getPendingFollowActions(ownerUserId)
            if (actions.isEmpty()) return FollowQueueFlushOutcome.AllDone

            var rateLimitedMessage: String? = null
            for (action in actions) {
                val res = if (action.actionType == FollowActionType.FOLLOW) {
                    client.followUser(action.targetUserId)
                } else {
                    client.unfollowUser(action.targetUserId)
                }
                when (res) {
                    is NetworkResult.Success -> {
                        dao.deletePendingFollowAction(action.targetKey)
                        dao.updateCachedContactRelationshipAndMutuals(
                            ownerUserId = ownerUserId,
                            targetUserId = action.targetUserId,
                            relationship = res.data.relationship.name,
                            mutualCount = res.data.mutualCount,
                            updatedAtEpochMillis = res.data.serverTimeEpochMillis
                        )
                    }
                    NetworkResult.NoInternet,
                    NetworkResult.ServerError -> {
                        return FollowQueueFlushOutcome.RetryLater
                    }
                    is NetworkResult.RateLimited -> {
                        dao.deletePendingFollowAction(action.targetKey)
                        dao.updateCachedContactRelationship(
                            ownerUserId = ownerUserId,
                            targetUserId = action.targetUserId,
                            relationship = action.previousRelationship,
                            updatedAtEpochMillis = System.currentTimeMillis()
                        )
                        rateLimitedMessage = "Error has occurred, try again later"
                    }
                    NetworkResult.ValidationRejected -> {
                        dao.deletePendingFollowAction(action.targetKey)
                        dao.updateCachedContactRelationship(
                            ownerUserId = ownerUserId,
                            targetUserId = action.targetUserId,
                            relationship = action.previousRelationship,
                            updatedAtEpochMillis = System.currentTimeMillis()
                        )
                    }
                    NetworkResult.Unauthorized -> return FollowQueueFlushOutcome.Unauthorized
                    NetworkResult.DeviceBlocked -> return FollowQueueFlushOutcome.DeviceBlocked
                    else -> {
                        dao.deletePendingFollowAction(action.targetKey)
                    }
                }
            }

            return if (rateLimitedMessage != null) {
                FollowQueueFlushOutcome.RateLimitedRollback(rateLimitedMessage)
            } else {
                FollowQueueFlushOutcome.AllDone
            }
        }

        fun scheduleHourlyRefresh(context: Context, baseUrl: String, isDebug: Boolean) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val data = Data.Builder()
                    .putString(KEY_BASE_URL, baseUrl)
                    .putBoolean(KEY_IS_DEBUG, isDebug)
                    .build()
                val periodic = PeriodicWorkRequestBuilder<ContactsSyncWorker>(1L, TimeUnit.HOURS)
                    .setConstraints(constraints)
                    .setInputData(data)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build()
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    UNIQUE_HOURLY_CONTACTS_WORK,
                    ExistingPeriodicWorkPolicy.KEEP,
                    periodic
                )
            }
        }

        fun enqueueQueuedFollowFlush(context: Context, baseUrl: String, isDebug: Boolean) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val data = Data.Builder()
                    .putString(KEY_BASE_URL, baseUrl)
                    .putBoolean(KEY_IS_DEBUG, isDebug)
                    .build()
                val oneTime = OneTimeWorkRequestBuilder<ContactsSyncWorker>()
                    .setConstraints(constraints)
                    .setInputData(data)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    UNIQUE_FOLLOW_FLUSH_WORK,
                    ExistingWorkPolicy.REPLACE,
                    oneTime
                )
            }
        }
    }
}
