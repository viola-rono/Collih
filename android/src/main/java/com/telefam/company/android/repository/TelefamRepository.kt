package com.telefam.company.android.repository

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import com.telefam.company.android.core.NativeCoreBridge
import com.telefam.company.android.local.CachedContactEntity
import com.telefam.company.android.local.CachedProfileEntity
import com.telefam.company.android.local.ContactsSyncStateEntity
import com.telefam.company.android.local.FollowActionType
import com.telefam.company.android.local.PendingFollowActionEntity
import com.telefam.company.android.local.PendingUploadEntity
import com.telefam.company.android.local.TelefamLocalDatabase
import com.telefam.company.android.local.UploadQueueStatus
import com.telefam.company.android.local.UploadTaskType
import com.telefam.company.android.media.ClientMediaSanitizer
import com.telefam.company.android.media.MediaKindSpec
import com.telefam.company.android.media.NormalizedCropRect
import com.telefam.company.android.network.AuthSessionPayload
import com.telefam.company.android.network.ContactDirectoryItem
import com.telefam.company.android.network.ContactRelationshipState
import com.telefam.company.android.network.ContactSortOption
import com.telefam.company.android.network.ContactTabFilter
import com.telefam.company.android.network.CountryCatalog
import com.telefam.company.android.network.CountryDirectoryOption
import com.telefam.company.android.network.CountryOption
import com.telefam.company.android.network.FirebaseAuthExchangePayload
import com.telefam.company.android.network.FirebasePhoneLinkPayload
import com.telefam.company.android.network.FirebasePhonePreflightPayload
import com.telefam.company.android.network.FirebasePhonePreflightResult
import com.telefam.company.android.network.GoogleSignInPayload
import com.telefam.company.android.network.NetworkResult
import com.telefam.company.android.network.SendOtpPayload
import com.telefam.company.android.network.SendOtpResult
import com.telefam.company.android.network.TelefamNetworkClient
import com.telefam.company.android.network.UpdateProfilePayload
import com.telefam.company.android.network.VerifyOtpPayload
import com.telefam.company.android.security.CachedUserProfile
import com.telefam.company.android.security.KeystoreVault
import com.telefam.company.android.security.PlayIntegrityProvider
import com.telefam.company.android.security.ProfileFieldSanitizer
import com.telefam.company.android.security.VaultSessionRecord
import com.telefam.company.android.sync.ContactsSyncWorker
import com.telefam.company.android.sync.FollowQueueFlushOutcome
import com.telefam.company.android.sync.ProfileSyncWorker
import com.telefam.company.android.sync.QueueFlushOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

sealed interface SessionBootstrapState {
    data object Checking : SessionBootstrapState
    data object DeviceTampered : SessionBootstrapState
    data object Unauthenticated : SessionBootstrapState
    data class Authenticated(
        val user: CachedUserProfile,
        val isOfflineCached: Boolean
    ) : SessionBootstrapState
}

sealed interface ContactsLoadOutcome {
    data class Loaded(
        val items: List<ContactDirectoryItem>,
        val hasMore: Boolean,
        val nextPage: Int?,
        val availableCountries: List<CountryDirectoryOption>,
        val syncedAtEpochMillis: Long,
        val fromCache: Boolean
    ) : ContactsLoadOutcome
    data class OfflineCached(
        val cachedItems: List<ContactDirectoryItem>,
        val availableCountries: List<CountryDirectoryOption>,
        val syncedAtEpochMillis: Long
    ) : ContactsLoadOutcome
    data object DeviceBlocked : ContactsLoadOutcome
    data object Unauthorized : ContactsLoadOutcome
    data object ServerError : ContactsLoadOutcome
}

sealed interface FollowToggleOutcome {
    data object Synced : FollowToggleOutcome
    data object QueuedOffline : FollowToggleOutcome
    data class RateLimited(val message: String) : FollowToggleOutcome
    data object DeviceBlocked : FollowToggleOutcome
    data object Unauthorized : FollowToggleOutcome
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TelefamRepository(
    private val context: Context,
    private val baseUrl: String,
    private val isDebugBuild: Boolean
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val vault = KeystoreVault(context)
    private val db = TelefamLocalDatabase.getInstance(context)
    private val dao = db.telefamDao()
    private val integrityProvider = PlayIntegrityProvider(context)
    private val networkClient = TelefamNetworkClient(
        context = context,
        baseUrl = baseUrl,
        vault = vault,
        integrityProvider = integrityProvider,
        isDebugBuild = isDebugBuild
    )

    private val _sessionState = MutableStateFlow<SessionBootstrapState>(SessionBootstrapState.Checking)
    val sessionState: StateFlow<SessionBootstrapState> = _sessionState.asStateFlow()

    val pendingUploads: Flow<List<PendingUploadEntity>> = _sessionState.flatMapLatest { state ->
        if (state is SessionBootstrapState.Authenticated) {
            dao.observePendingUploads(state.user.id)
        } else {
            emptyFlow()
        }
    }

    val offlineCachedProfile: Flow<CachedUserProfile?> = _sessionState.flatMapLatest { state ->
        if (state is SessionBootstrapState.Authenticated) {
            dao.observeProfile(state.user.id).map { entity -> entity?.toCachedUserProfile(json) ?: state.user }
        } else {
            emptyFlow()
        }
    }

    val cachedContacts: Flow<List<ContactDirectoryItem>> = _sessionState.flatMapLatest { state ->
        if (state is SessionBootstrapState.Authenticated) {
            dao.observeCachedContacts(state.user.id).map { list -> list.map { it.toContactDirectoryItem() } }
        } else {
            emptyFlow()
        }
    }

    val pendingFollowCount: Flow<Int> = _sessionState.flatMapLatest { state ->
        if (state is SessionBootstrapState.Authenticated) {
            dao.observePendingFollowCount(state.user.id)
        } else {
            emptyFlow()
        }
    }

    val contactsLastSyncedEpochMillis: Flow<Long?> = _sessionState.flatMapLatest { state ->
        if (state is SessionBootstrapState.Authenticated) {
            dao.observeContactsSyncState(state.user.id).map { it?.lastSyncedEpochMillis }
        } else {
            emptyFlow()
        }
    }

    private var connectivityRegistered = false

    init {
        registerConnectivityAutoRetry()
    }

    private fun registerConnectivityAutoRetry() {
        if (connectivityRegistered) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            .build()
        runCatching {
            cm.registerNetworkCallback(req, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scope.launch {
                        syncInBackgroundOrNow()
                    }
                }
            })
            connectivityRegistered = true
        }
    }

    fun resolveMediaUrl(urlOrPath: String?): String? = networkClient.resolveMediaUrl(urlOrPath)

    fun evaluateSecurityGate(): Boolean {
        val risk = NativeCoreBridge.evaluateTamperRisk(context, isDebugBuild)
        if (risk != NativeCoreBridge.RISK_NONE) {
            _sessionState.value = SessionBootstrapState.DeviceTampered
            return false
        }
        return true
    }

    fun suggestInitialCountry(): CountryOption = CountryCatalog.suggestInitialCountry(context)

    fun validatePhoneNumber(country: CountryOption, rawInput: String): String? =
        NativeCoreBridge.validateAndFormatPhone(country.isoCode, country.dialCode, rawInput)

    suspend fun bootstrapSession() {
        if (!evaluateSecurityGate()) return

        val cached = vault.loadSession()
        if (cached == null) {
            _sessionState.value = SessionBootstrapState.Unauthenticated
            return
        }

        // Hydrate Room if missing so offline UI always sees local edits & avatar/background paths
        val existingRoom = dao.getProfile(cached.user.id)
        if (existingRoom == null) {
            dao.upsertProfile(CachedProfileEntity.fromProfile(cached.user, json = json))
        }
        val activeProfile = existingRoom?.toCachedUserProfile(json) ?: cached.user

        _sessionState.value = SessionBootstrapState.Authenticated(
            user = activeProfile,
            isOfflineCached = !networkClient.isNetworkCurrentlyAvailable()
        )
        ContactsSyncWorker.scheduleHourlyRefresh(context, baseUrl, isDebugBuild)

        syncInBackgroundOrNow()
    }

    suspend fun preflightFirebasePhoneOtp(
        country: CountryOption,
        phone: String
    ): NetworkResult<FirebasePhonePreflightResult> {
        if (!evaluateSecurityGate()) return NetworkResult.DeviceBlocked
        return networkClient.preflightFirebasePhoneOtp(
            FirebasePhonePreflightPayload(country.isoCode, country.dialCode, phone)
        )
    }

    suspend fun authenticateWithFirebaseIdToken(firebaseIdToken: String): NetworkResult<AuthSessionPayload> {
        if (!evaluateSecurityGate()) return NetworkResult.DeviceBlocked
        val suggestedIso = suggestInitialCountry().isoCode
        val result = networkClient.authenticateWithFirebase(
            FirebaseAuthExchangePayload(
                firebaseIdToken = firebaseIdToken,
                suggestedCountryIso = suggestedIso
            )
        )
        if (result is NetworkResult.Success) {
            persistSession(result.data)
        } else if (result is NetworkResult.DeviceBlocked) {
            _sessionState.value = SessionBootstrapState.DeviceTampered
        }
        return result
    }

    suspend fun sendOtp(country: CountryOption, phone: String): NetworkResult<SendOtpResult> {
        if (!evaluateSecurityGate()) return NetworkResult.DeviceBlocked
        return networkClient.sendOtp(SendOtpPayload(country.isoCode, country.dialCode, phone))
    }

    suspend fun verifyOtp(country: CountryOption, phone: String, code: String): NetworkResult<AuthSessionPayload> {
        if (!evaluateSecurityGate()) return NetworkResult.DeviceBlocked
        val result = networkClient.verifyOtp(VerifyOtpPayload(country.isoCode, country.dialCode, phone, code))
        if (result is NetworkResult.Success) {
            persistSession(result.data)
        } else if (result is NetworkResult.DeviceBlocked) {
            _sessionState.value = SessionBootstrapState.DeviceTampered
        }
        return result
    }

    suspend fun authenticateWithGoogle(idToken: String, nonce: String): NetworkResult<AuthSessionPayload> {
        if (!evaluateSecurityGate()) return NetworkResult.DeviceBlocked
        val suggestedIso = suggestInitialCountry().isoCode
        val result = networkClient.verifyGoogleSignIn(GoogleSignInPayload(idToken, nonce, suggestedIso))
        if (result is NetworkResult.Success) {
            persistSession(result.data)
        } else if (result is NetworkResult.DeviceBlocked) {
            _sessionState.value = SessionBootstrapState.DeviceTampered
        }
        return result
    }

    suspend fun queueAndUploadAvatar(uri: Uri, cropRect: NormalizedCropRect): Boolean {
        val current = (_sessionState.value as? SessionBootstrapState.Authenticated)?.user ?: return false
        val sanitizedFile = ClientMediaSanitizer.sanitizeCropAndCompress(
            context = context,
            uri = uri,
            kind = MediaKindSpec.AVATAR,
            cropRect = cropRect
        ).getOrElse { return false }

        val now = System.currentTimeMillis()
        val task = PendingUploadEntity(
            taskId = UUID.randomUUID().toString(),
            userId = current.id,
            taskType = UploadTaskType.AVATAR,
            localFilePath = sanitizedFile.absolutePath,
            payloadJson = null,
            slotIndex = 0,
            status = UploadQueueStatus.QUEUED,
            progressPercent = 0,
            retryCount = 0,
            lastErrorMessage = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now
        )
        dao.upsertUpload(task)

        // Immediately reflect sanitized local avatar offline-first
        val roomEntity = dao.getProfile(current.id) ?: CachedProfileEntity.fromProfile(current, json = json)
        val updatedEntity = roomEntity.copy(
            localAvatarPath = sanitizedFile.absolutePath,
            updatedAtEpochMillis = now
        )
        dao.upsertProfile(updatedEntity)
        updateAuthenticatedProfile(updatedEntity.toCachedUserProfile(json), isOffline = !networkClient.isNetworkCurrentlyAvailable())

        flushOrScheduleSync()
        return true
    }

    suspend fun queueAndUploadBackground(
        uri: Uri,
        cropRect: NormalizedCropRect,
        slotIndex: Int?
    ): Boolean {
        val current = (_sessionState.value as? SessionBootstrapState.Authenticated)?.user ?: return false
        val sanitizedFile = ClientMediaSanitizer.sanitizeCropAndCompress(
            context = context,
            uri = uri,
            kind = MediaKindSpec.BACKGROUND,
            cropRect = cropRect
        ).getOrElse { return false }

        val targetSlot = slotIndex?.coerceIn(0, 4)
        val now = System.currentTimeMillis()
        val task = PendingUploadEntity(
            taskId = UUID.randomUUID().toString(),
            userId = current.id,
            taskType = UploadTaskType.BACKGROUND,
            localFilePath = sanitizedFile.absolutePath,
            payloadJson = null,
            slotIndex = targetSlot ?: -1,
            status = UploadQueueStatus.QUEUED,
            progressPercent = 0,
            retryCount = 0,
            lastErrorMessage = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now
        )
        dao.upsertUpload(task)

        // Update local background list (up to 5 photos) immediately offline-first
        val roomEntity = dao.getProfile(current.id) ?: CachedProfileEntity.fromProfile(current, json = json)
        val currentBgs = roomEntity.toCachedUserProfile(json).backgroundUrls.toMutableList()
        if (targetSlot != null && targetSlot < currentBgs.size) {
            currentBgs[targetSlot] = sanitizedFile.absolutePath
        } else if (currentBgs.size < 5) {
            currentBgs.add(sanitizedFile.absolutePath)
        } else {
            currentBgs[targetSlot ?: 0] = sanitizedFile.absolutePath
        }
        val updatedEntity = roomEntity.copy(
            localBackgroundPathsJson = json.encodeToString(currentBgs.take(5)),
            updatedAtEpochMillis = now
        )
        dao.upsertProfile(updatedEntity)
        updateAuthenticatedProfile(updatedEntity.toCachedUserProfile(json), isOffline = !networkClient.isNetworkCurrentlyAvailable())

        flushOrScheduleSync()
        return true
    }

    suspend fun deleteBackgroundSlot(slotIndex: Int): NetworkResult<CachedUserProfile> {
        val res = networkClient.deleteBackground(slotIndex)
        if (res is NetworkResult.Success) {
            val latest = vault.loadSession()
            if (latest != null) {
                vault.saveSession(latest.copy(user = res.data, lastSyncedEpochMillis = System.currentTimeMillis()))
            }
            dao.upsertProfile(CachedProfileEntity.fromProfile(res.data, json = json))
            updateAuthenticatedProfile(res.data, isOffline = false)
        }
        return res
    }

    suspend fun saveProfileEdit(
        displayName: String,
        handle: String,
        bio: String,
        dobIso: String,
        gender: String,
        countryIso: String
    ): NetworkResult<CachedUserProfile> {
        val current = (_sessionState.value as? SessionBootstrapState.Authenticated)?.user
            ?: return NetworkResult.Unauthorized

        val cleanName = ProfileFieldSanitizer.sanitizeDisplayName(displayName)
        val cleanHandle = ProfileFieldSanitizer.sanitizeUsernameInput(handle)
        val cleanBio = ProfileFieldSanitizer.sanitizeBio(bio)
        val validDob = ProfileFieldSanitizer.validateDobAge13Plus(dobIso)
        val validGender = ProfileFieldSanitizer.normalizeGender(gender)
        val validCountry = ProfileFieldSanitizer.normalizeCountryIso(countryIso)

        if (cleanName.length !in 2..50 ||
            !ProfileFieldSanitizer.isValidUsername(cleanHandle) ||
            validDob == null ||
            validCountry == null
        ) {
            return NetworkResult.ValidationRejected
        }

        val suspiciousSignal = if (
            current.authProvider == "GOOGLE" &&
            !current.phoneVerified &&
            (current.requiresPhoneVerification ||
                ProfileFieldSanitizer.isSuspiciousEditPattern(current.displayName, cleanName, cleanBio))
        ) 1 else 0

        if (suspiciousSignal != 0) {
            val flagged = current.copy(requiresPhoneVerification = true)
            dao.upsertProfile(CachedProfileEntity.fromProfile(flagged, json = json))
            updateAuthenticatedProfile(flagged, isOffline = !networkClient.isNetworkCurrentlyAvailable())
            return NetworkResult.PhoneVerificationRequired
        }

        val payload = UpdateProfilePayload(
            displayName = cleanName,
            handle = cleanHandle,
            bio = cleanBio,
            dateOfBirth = validDob,
            gender = validGender,
            countryIso = validCountry
        )

        val now = System.currentTimeMillis()
        val roomEntity = dao.getProfile(current.id) ?: CachedProfileEntity.fromProfile(current, json = json)
        val optimisticEntity = roomEntity.copy(
            displayName = cleanName,
            handle = cleanHandle,
            bio = cleanBio,
            dateOfBirth = validDob,
            gender = validGender,
            countryIso = validCountry,
            updatedAtEpochMillis = now
        )
        dao.upsertProfile(optimisticEntity)
        updateAuthenticatedProfile(
            optimisticEntity.toCachedUserProfile(json),
            isOffline = !networkClient.isNetworkCurrentlyAvailable()
        )

        val task = PendingUploadEntity(
            taskId = "profile_patch_${current.id}",
            userId = current.id,
            taskType = UploadTaskType.PROFILE_PATCH,
            localFilePath = null,
            payloadJson = json.encodeToString(payload),
            slotIndex = 0,
            status = UploadQueueStatus.QUEUED,
            progressPercent = 0,
            retryCount = 0,
            lastErrorMessage = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now
        )
        dao.upsertUpload(task)

        return when (val flushRes = flushOrScheduleSync()) {
            QueueFlushOutcome.PHONE_VERIFICATION_REQUIRED -> NetworkResult.PhoneVerificationRequired
            QueueFlushOutcome.UNAUTHORIZED -> NetworkResult.Unauthorized
            QueueFlushOutcome.DEVICE_BLOCKED -> NetworkResult.DeviceBlocked
            QueueFlushOutcome.RETRY_LATER -> NetworkResult.NoInternet
            QueueFlushOutcome.ALL_DONE -> {
                val remaining = dao.getUploadById(task.taskId)
                when {
                    remaining == null -> {
                        val refreshed = dao.getProfile(current.id)?.toCachedUserProfile(json)
                            ?: optimisticEntity.toCachedUserProfile(json)
                        NetworkResult.Success(refreshed)
                    }
                    remaining.status == UploadQueueStatus.PHONE_VERIFY_REQUIRED ->
                        NetworkResult.PhoneVerificationRequired
                    remaining.status == UploadQueueStatus.FAILED &&
                        remaining.lastErrorMessage == "Username unavailable" -> {
                        dao.deleteUpload(task.taskId)
                        NetworkResult.UsernameTaken
                    }
                    remaining.status == UploadQueueStatus.FAILED ->
                        NetworkResult.ServerError
                    else -> NetworkResult.NoInternet
                }
            }
        }
    }

    suspend fun retryFailedUploads() {
        val current = (_sessionState.value as? SessionBootstrapState.Authenticated)?.user ?: return
        val existing = dao.getActionableUploads(current.id)
        val now = System.currentTimeMillis()
        existing.filter { it.status == UploadQueueStatus.FAILED }.forEach { task ->
            dao.updateUploadProgress(task.taskId, UploadQueueStatus.QUEUED, 0, null, now)
        }
        flushOrScheduleSync()
    }

    suspend fun dismissQueuedUpload(taskId: String) {
        val current = (_sessionState.value as? SessionBootstrapState.Authenticated)?.user ?: return
        val pending = dao.getActionableUploads(current.id) + dao.getPhoneGatedUploads(current.id)
        pending.firstOrNull { it.taskId == taskId }?.localFilePath?.let { path ->
            runCatching { File(path).delete() }
        }
        dao.deleteUpload(taskId)
    }

    suspend fun linkPhoneViaFirebase(
        firebaseIdToken: String,
        countryIso: String
    ): NetworkResult<CachedUserProfile> {
        if (!evaluateSecurityGate()) return NetworkResult.DeviceBlocked
        val res = networkClient.linkPhoneViaFirebase(
            FirebasePhoneLinkPayload(
                firebaseIdToken = firebaseIdToken,
                countryIso = countryIso
            )
        )
        if (res is NetworkResult.Success) {
            val latest = vault.loadSession()
            if (latest != null) {
                vault.saveSession(
                    latest.copy(
                        user = res.data,
                        needsServerSync = false,
                        lastSyncedEpochMillis = System.currentTimeMillis()
                    )
                )
            }
            dao.upsertProfile(CachedProfileEntity.fromProfile(res.data, json = json))
            dao.releasePhoneGatedUploads(res.data.id, System.currentTimeMillis())
            updateAuthenticatedProfile(res.data, isOffline = false)
            flushOrScheduleSync()
        }
        return res
    }

    suspend fun sendPhoneLinkOtp(country: CountryOption, phone: String): NetworkResult<SendOtpResult> {
        if (!evaluateSecurityGate()) return NetworkResult.DeviceBlocked
        return networkClient.sendPhoneLinkOtp(SendOtpPayload(country.isoCode, country.dialCode, phone))
    }

    suspend fun verifyPhoneLinkOtp(country: CountryOption, phone: String, code: String): NetworkResult<CachedUserProfile> {
        if (!evaluateSecurityGate()) return NetworkResult.DeviceBlocked
        val res = networkClient.verifyPhoneLinkOtp(VerifyOtpPayload(country.isoCode, country.dialCode, phone, code))
        if (res is NetworkResult.Success) {
            val latest = vault.loadSession()
            if (latest != null) {
                vault.saveSession(
                    latest.copy(
                        user = res.data,
                        needsServerSync = false,
                        lastSyncedEpochMillis = System.currentTimeMillis()
                    )
                )
            }
            dao.upsertProfile(CachedProfileEntity.fromProfile(res.data, json = json))
            dao.releasePhoneGatedUploads(res.data.id, System.currentTimeMillis())
            updateAuthenticatedProfile(res.data, isOffline = false)
            flushOrScheduleSync()
        }
        return res
    }

    suspend fun triggerGooglePhoneChallenge(reasonSignal: Boolean = true) {
        val current = (_sessionState.value as? SessionBootstrapState.Authenticated)?.user ?: return
        if (current.authProvider == "GOOGLE" && !current.phoneVerified && reasonSignal) {
            val flagged = current.copy(requiresPhoneVerification = true)
            dao.upsertProfile(CachedProfileEntity.fromProfile(flagged, json = json))
            updateAuthenticatedProfile(flagged, isOffline = !networkClient.isNetworkCurrentlyAvailable())
        }
    }

    private suspend fun flushOrScheduleSync(): QueueFlushOutcome {
        val current = (_sessionState.value as? SessionBootstrapState.Authenticated)?.user
            ?: return QueueFlushOutcome.UNAUTHORIZED
        if (!networkClient.isNetworkCurrentlyAvailable()) {
            ProfileSyncWorker.enqueueWhenConnected(context, baseUrl, isDebugBuild)
            return QueueFlushOutcome.RETRY_LATER
        }
        val outcome = ProfileSyncWorker.flushPendingUploads(
            dao = dao,
            client = networkClient,
            vault = vault,
            userId = current.id
        ) { syncedUser ->
            updateAuthenticatedProfile(syncedUser, isOffline = false)
        }
        when (outcome) {
            QueueFlushOutcome.RETRY_LATER -> ProfileSyncWorker.enqueueWhenConnected(context, baseUrl, isDebugBuild)
            QueueFlushOutcome.UNAUTHORIZED -> {
                vault.clearSession()
                dao.clearAllProfiles()
                dao.clearAllUploads()
                _sessionState.value = SessionBootstrapState.Unauthenticated
            }
            QueueFlushOutcome.DEVICE_BLOCKED -> _sessionState.value = SessionBootstrapState.DeviceTampered
            QueueFlushOutcome.PHONE_VERIFICATION_REQUIRED -> {
                val cur = dao.getProfile(current.id)?.toCachedUserProfile(json) ?: current.copy(requiresPhoneVerification = true)
                updateAuthenticatedProfile(cur.copy(requiresPhoneVerification = true), isOffline = false)
            }
            QueueFlushOutcome.ALL_DONE -> Unit
        }
        return outcome
    }

    suspend fun syncInBackgroundOrNow() {
        val cached = vault.loadSession() ?: return
        when (val followFlush = ContactsSyncWorker.flushPendingFollowActions(dao, networkClient, cached.user.id)) {
            FollowQueueFlushOutcome.RetryLater -> ContactsSyncWorker.enqueueQueuedFollowFlush(context, baseUrl, isDebugBuild)
            FollowQueueFlushOutcome.Unauthorized -> {
                clearAllLocalSessionData()
                _sessionState.value = SessionBootstrapState.Unauthenticated
                return
            }
            FollowQueueFlushOutcome.DeviceBlocked -> {
                _sessionState.value = SessionBootstrapState.DeviceTampered
                return
            }
            else -> Unit
        }

        val outcome = flushOrScheduleSync()
        if (outcome != QueueFlushOutcome.ALL_DONE) return

        when (val res = networkClient.fetchHomeOverview()) {
            is NetworkResult.Success -> {
                val latest = vault.loadSession() ?: cached
                val updated = latest.copy(
                    user = res.data.user,
                    needsServerSync = false,
                    lastSyncedEpochMillis = System.currentTimeMillis()
                )
                vault.saveSession(updated)
                dao.upsertProfile(CachedProfileEntity.fromProfile(res.data.user, json = json))
                _sessionState.value = SessionBootstrapState.Authenticated(updated.user, isOfflineCached = false)
            }
            NetworkResult.NoInternet -> {
                ProfileSyncWorker.enqueueWhenConnected(context, baseUrl, isDebugBuild)
            }
            NetworkResult.Unauthorized -> {
                clearAllLocalSessionData()
                _sessionState.value = SessionBootstrapState.Unauthenticated
            }
            NetworkResult.DeviceBlocked -> {
                _sessionState.value = SessionBootstrapState.DeviceTampered
            }
            else -> Unit
        }
    }

    suspend fun loadContactsDirectory(
        forceRefresh: Boolean = false,
        tab: ContactTabFilter = ContactTabFilter.ALL,
        query: String = "",
        countryIso: String? = null,
        relationship: ContactRelationshipState? = null,
        sort: ContactSortOption = ContactSortOption.DEFAULT,
        page: Int = 0,
        pageSize: Int = 25
    ): ContactsLoadOutcome {
        if (!evaluateSecurityGate()) return ContactsLoadOutcome.DeviceBlocked
        val current = (_sessionState.value as? SessionBootstrapState.Authenticated)?.user
            ?: return ContactsLoadOutcome.Unauthorized

        val now = System.currentTimeMillis()
        val syncState = dao.getContactsSyncState(current.id)
        val cachedCountries = syncState?.availableCountriesJson?.let { raw ->
            runCatching { json.decodeFromString<List<CountryDirectoryOption>>(raw) }.getOrDefault(emptyList())
        }.orEmpty()
        val allCached = dao.getCachedContacts(current.id).map { it.toContactDirectoryItem() }
        val filteredCached = filterAndSortCachedContacts(
            items = allCached,
            ownerCountryIso = current.countryIso,
            tab = tab,
            query = query,
            countryIso = countryIso,
            relationship = relationship,
            sort = sort
        )

        val isDefaultUnfilteredPage0 = page == 0 &&
            tab == ContactTabFilter.ALL &&
            query.isBlank() &&
            countryIso == null &&
            relationship == null &&
            sort == ContactSortOption.DEFAULT

        val cacheIsFresh = syncState != null &&
            (now - syncState.lastSyncedEpochMillis) in 0L until CONTACTS_FRESHNESS_MS

        if (!forceRefresh && isDefaultUnfilteredPage0 && cacheIsFresh) {
            if (networkClient.isNetworkCurrentlyAvailable() && dao.getPendingFollowActions(current.id).isNotEmpty()) {
                ContactsSyncWorker.flushPendingFollowActions(dao, networkClient, current.id)
            }
            val latestCached = dao.getCachedContacts(current.id).map { it.toContactDirectoryItem() }
            return ContactsLoadOutcome.Loaded(
                items = latestCached,
                hasMore = false,
                nextPage = null,
                availableCountries = cachedCountries,
                syncedAtEpochMillis = syncState.lastSyncedEpochMillis,
                fromCache = true
            )
        }

        if (!networkClient.isNetworkCurrentlyAvailable()) {
            return ContactsLoadOutcome.OfflineCached(
                cachedItems = filteredCached,
                availableCountries = cachedCountries,
                syncedAtEpochMillis = syncState?.lastSyncedEpochMillis ?: 0L
            )
        }

        when (ContactsSyncWorker.flushPendingFollowActions(dao, networkClient, current.id)) {
            FollowQueueFlushOutcome.Unauthorized -> {
                clearAllLocalSessionData()
                _sessionState.value = SessionBootstrapState.Unauthenticated
                return ContactsLoadOutcome.Unauthorized
            }
            FollowQueueFlushOutcome.DeviceBlocked -> {
                _sessionState.value = SessionBootstrapState.DeviceTampered
                return ContactsLoadOutcome.DeviceBlocked
            }
            FollowQueueFlushOutcome.RetryLater -> {
                ContactsSyncWorker.enqueueQueuedFollowFlush(context, baseUrl, isDebugBuild)
            }
            else -> Unit
        }

        return when (
            val res = networkClient.fetchContacts(
                tab = tab,
                query = query,
                countryIso = countryIso,
                relationship = relationship,
                sort = sort,
                page = page,
                pageSize = pageSize
            )
        ) {
            is NetworkResult.Success -> {
                val syncedAt = res.data.syncedAtEpochMillis
                val pendingByTarget = dao.getPendingFollowActions(current.id).associateBy { it.targetUserId }
                val entities = res.data.items.map { item ->
                    val pending = pendingByTarget[item.id]
                    val adjusted = if (pending != null) {
                        item.copy(
                            relationship = ContactRelationshipState.entries.firstOrNull {
                                it.name == pending.optimisticRelationship
                            } ?: item.relationship
                        )
                    } else {
                        item
                    }
                    CachedContactEntity.fromDto(current.id, adjusted, cachedAtEpochMillis = now)
                }

                if (isDefaultUnfilteredPage0) {
                    dao.replaceOwnerContactsDirectory(current.id, entities)
                    dao.upsertContactsSyncState(
                        ContactsSyncStateEntity(
                            ownerUserId = current.id,
                            lastSyncedEpochMillis = syncedAt,
                            availableCountriesJson = json.encodeToString(res.data.availableCountries)
                        )
                    )
                } else if (entities.isNotEmpty()) {
                    dao.upsertCachedContacts(entities)
                    if (syncState == null && res.data.availableCountries.isNotEmpty()) {
                        dao.upsertContactsSyncState(
                            ContactsSyncStateEntity(
                                ownerUserId = current.id,
                                lastSyncedEpochMillis = 0L,
                                availableCountriesJson = json.encodeToString(res.data.availableCountries)
                            )
                        )
                    }
                }

                ContactsLoadOutcome.Loaded(
                    items = entities.map { it.toContactDirectoryItem() },
                    hasMore = res.data.hasMore,
                    nextPage = res.data.nextPage,
                    availableCountries = res.data.availableCountries,
                    syncedAtEpochMillis = syncedAt,
                    fromCache = false
                )
            }
            NetworkResult.NoInternet -> {
                ContactsLoadOutcome.OfflineCached(
                    cachedItems = filteredCached,
                    availableCountries = cachedCountries,
                    syncedAtEpochMillis = syncState?.lastSyncedEpochMillis ?: 0L
                )
            }
            NetworkResult.Unauthorized -> {
                clearAllLocalSessionData()
                _sessionState.value = SessionBootstrapState.Unauthenticated
                ContactsLoadOutcome.Unauthorized
            }
            NetworkResult.DeviceBlocked -> {
                _sessionState.value = SessionBootstrapState.DeviceTampered
                ContactsLoadOutcome.DeviceBlocked
            }
            else -> ContactsLoadOutcome.ServerError
        }
    }

    suspend fun toggleFollow(
        targetUserId: String,
        currentRelationshipHint: ContactRelationshipState? = null
    ): FollowToggleOutcome {
        if (!evaluateSecurityGate()) return FollowToggleOutcome.DeviceBlocked
        val current = (_sessionState.value as? SessionBootstrapState.Authenticated)?.user
            ?: return FollowToggleOutcome.Unauthorized

        val existingEntity = dao.getCachedContact(current.id, targetUserId)
        val currentRelationship = existingEntity?.toContactDirectoryItem()?.relationship
            ?: currentRelationshipHint
            ?: ContactRelationshipState.NONE

        val (actionType, optimisticRelationship) = when (currentRelationship) {
            ContactRelationshipState.NONE ->
                FollowActionType.FOLLOW to ContactRelationshipState.FOLLOWING
            ContactRelationshipState.FOLLOW_BACK ->
                FollowActionType.FOLLOW to ContactRelationshipState.FRIENDS
            ContactRelationshipState.FOLLOWING ->
                FollowActionType.UNFOLLOW to ContactRelationshipState.NONE
            ContactRelationshipState.FRIENDS ->
                FollowActionType.UNFOLLOW to ContactRelationshipState.FOLLOW_BACK
        }

        val now = System.currentTimeMillis()
        val targetKey = CachedContactEntity.keyFor(current.id, targetUserId)
        val existingPending = dao.getPendingFollowAction(targetKey)
        val rollbackBaseline = existingPending?.previousRelationship ?: currentRelationship.name

        dao.updateCachedContactRelationship(
            ownerUserId = current.id,
            targetUserId = targetUserId,
            relationship = optimisticRelationship.name,
            updatedAtEpochMillis = now
        )
        dao.upsertPendingFollowAction(
            PendingFollowActionEntity(
                targetKey = targetKey,
                ownerUserId = current.id,
                targetUserId = targetUserId,
                actionType = actionType,
                previousRelationship = rollbackBaseline,
                optimisticRelationship = optimisticRelationship.name,
                createdAtEpochMillis = existingPending?.createdAtEpochMillis ?: now
            )
        )

        if (!networkClient.isNetworkCurrentlyAvailable()) {
            ContactsSyncWorker.enqueueQueuedFollowFlush(context, baseUrl, isDebugBuild)
            return FollowToggleOutcome.QueuedOffline
        }

        return when (val flush = ContactsSyncWorker.flushPendingFollowActions(dao, networkClient, current.id)) {
            FollowQueueFlushOutcome.AllDone -> FollowToggleOutcome.Synced
            FollowQueueFlushOutcome.RetryLater -> {
                ContactsSyncWorker.enqueueQueuedFollowFlush(context, baseUrl, isDebugBuild)
                FollowToggleOutcome.QueuedOffline
            }
            is FollowQueueFlushOutcome.RateLimitedRollback -> {
                FollowToggleOutcome.RateLimited(flush.message)
            }
            FollowQueueFlushOutcome.Unauthorized -> {
                clearAllLocalSessionData()
                _sessionState.value = SessionBootstrapState.Unauthenticated
                FollowToggleOutcome.Unauthorized
            }
            FollowQueueFlushOutcome.DeviceBlocked -> {
                _sessionState.value = SessionBootstrapState.DeviceTampered
                FollowToggleOutcome.DeviceBlocked
            }
        }
    }

    suspend fun logout() {
        networkClient.logout()
        clearAllLocalSessionData()
        _sessionState.value = SessionBootstrapState.Unauthenticated
    }

    private suspend fun clearAllLocalSessionData() {
        vault.clearSession()
        dao.clearAllProfiles()
        dao.clearAllUploads()
        dao.clearAllContacts()
        dao.clearAllContactsSyncStates()
        dao.clearAllPendingFollowActions()
    }

    private fun filterAndSortCachedContacts(
        items: List<ContactDirectoryItem>,
        ownerCountryIso: String,
        tab: ContactTabFilter,
        query: String,
        countryIso: String?,
        relationship: ContactRelationshipState?,
        sort: ContactSortOption
    ): List<ContactDirectoryItem> {
        val cleanQuery = query.trim().lowercase().removePrefix("@")
        val filtered = items.filter { item ->
            val tabMatches = when (tab) {
                ContactTabFilter.ALL -> true
                ContactTabFilter.FOLLOWERS ->
                    item.relationship == ContactRelationshipState.FOLLOW_BACK ||
                        item.relationship == ContactRelationshipState.FRIENDS
                ContactTabFilter.FOLLOWING ->
                    item.relationship == ContactRelationshipState.FOLLOWING ||
                        item.relationship == ContactRelationshipState.FRIENDS
            }
            val countryMatches = countryIso == null || item.countryIso.equals(countryIso, ignoreCase = true)
            val relationshipMatches = relationship == null || item.relationship == relationship
            val queryMatches = cleanQuery.isEmpty() ||
                item.displayName.lowercase().contains(cleanQuery) ||
                item.handle.lowercase().contains(cleanQuery) ||
                item.countryIso.lowercase().contains(cleanQuery) ||
                item.countryName.lowercase().contains(cleanQuery)
            tabMatches && countryMatches && relationshipMatches && queryMatches
        }

        return when (sort) {
            ContactSortOption.DEFAULT -> filtered.sortedWith(
                compareByDescending<ContactDirectoryItem> { it.suggestionScore }
                    .thenByDescending { it.updatedAtEpochMillis }
                    .thenBy { it.displayName.lowercase() }
            )
            ContactSortOption.MUTUALS -> filtered.sortedWith(
                compareByDescending<ContactDirectoryItem> { it.mutualCount }
                    .thenByDescending { it.suggestionScore }
                    .thenBy { it.displayName.lowercase() }
            )
            ContactSortOption.COUNTRY -> filtered.sortedWith(
                compareByDescending<ContactDirectoryItem> { it.countryIso.equals(ownerCountryIso, ignoreCase = true) }
                    .thenBy { it.countryName.lowercase() }
                    .thenByDescending { it.suggestionScore }
                    .thenBy { it.displayName.lowercase() }
            )
            ContactSortOption.NEWEST -> filtered.sortedWith(
                compareByDescending<ContactDirectoryItem> { it.updatedAtEpochMillis }
                    .thenBy { it.displayName.lowercase() }
            )
        }
    }

    private fun updateAuthenticatedProfile(profile: CachedUserProfile, isOffline: Boolean) {
        _sessionState.value = SessionBootstrapState.Authenticated(
            user = profile,
            isOfflineCached = isOffline
        )
    }

    private suspend fun persistSession(payload: AuthSessionPayload) {
        val existingKey = vault.loadSession()?.deviceHmacKeyHex.orEmpty()
        val record = VaultSessionRecord(
            accessToken = payload.accessToken,
            refreshToken = payload.refreshToken,
            expiresAtEpochSeconds = (System.currentTimeMillis() / 1000L) + payload.expiresInSeconds,
            deviceHmacKeyHex = existingKey,
            user = payload.user,
            needsServerSync = false,
            lastSyncedEpochMillis = System.currentTimeMillis()
        )
        vault.saveSession(record)
        dao.upsertProfile(CachedProfileEntity.fromProfile(payload.user, json = json))
        _sessionState.value = SessionBootstrapState.Authenticated(
            user = payload.user,
            isOfflineCached = false
        )
        ContactsSyncWorker.scheduleHourlyRefresh(context, baseUrl, isDebugBuild)
    }

    companion object {
        const val CONTACTS_FRESHNESS_MS: Long = 3_600_000L
    }
}
