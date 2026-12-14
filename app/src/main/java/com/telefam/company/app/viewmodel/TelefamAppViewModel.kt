package com.telefam.company.app.viewmodel

import android.app.Activity
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthProvider
import com.telefam.company.android.local.PendingUploadEntity
import com.telefam.company.android.media.NormalizedCropRect
import com.telefam.company.android.network.ContactDirectoryItem
import com.telefam.company.android.network.ContactRelationshipState
import com.telefam.company.android.network.ContactSortOption
import com.telefam.company.android.network.ContactTabFilter
import com.telefam.company.android.network.CountryCatalog
import com.telefam.company.android.network.CountryDirectoryOption
import com.telefam.company.android.network.CountryOption
import com.telefam.company.android.network.NetworkResult
import com.telefam.company.android.repository.ContactsLoadOutcome
import com.telefam.company.android.repository.FollowToggleOutcome
import com.telefam.company.android.repository.SessionBootstrapState
import com.telefam.company.android.repository.TelefamRepository
import com.telefam.company.app.BuildConfig
import com.telefam.company.app.auth.FirebaseAuthCoordinator
import com.telefam.company.app.auth.FirebasePhoneStartOutcome
import com.telefam.company.app.auth.FirebaseTokenOutcome
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TelefamNavTab {
    HOME,
    REELS,
    POST,
    CHATS,
    PROFILE
}

enum class AuthFeedbackType {
    NONE,
    GENERIC_ERROR,
    NO_INTERNET,
    RATE_LIMITED
}

data class TelefamUiState(
    val selectedCountry: CountryOption,
    val detectedCountryIso: String = selectedCountry.isoCode,
    val countrySearchQuery: String = "",
    val filteredCountries: List<CountryOption> = CountryCatalog.countries,
    val phoneNumberInput: String = "",
    val isPhoneValid: Boolean = false,
    val formattedE164: String = "",
    val otpCode: String = "",
    val isSendingOtp: Boolean = false,
    val isVerifyingOtp: Boolean = false,
    val isGoogleSigningIn: Boolean = false,
    val resendCountdownSeconds: Long = 0L,
    val feedbackType: AuthFeedbackType = AuthFeedbackType.NONE,
    val rateLimitSeconds: Long = 0L,
    val navigateToOtpEvent: Boolean = false,
    val activeNavTab: TelefamNavTab = TelefamNavTab.HOME,
    val comingSoonSheetFeature: String? = null,
    val isSavingProfile: Boolean = false,
    val profileEditError: String? = null,
    val navigateBackFromEditEvent: Boolean = false,
    val navigateToPhoneLinkEvent: Boolean = false,
    val linkPhoneOtpSentFormatted: String? = null,
    val linkPhoneCountdownSeconds: Long = 0L,
    val isLinkPhoneBusy: Boolean = false,
    val linkPhoneError: String? = null,
    val linkPhoneSuccessEvent: Boolean = false
)

data class ContactsUiState(
    val items: List<ContactDirectoryItem> = emptyList(),
    val isInitialLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val nextPage: Int? = null,
    val activeTab: ContactTabFilter = ContactTabFilter.ALL,
    val searchQuery: String = "",
    val selectedCountryIso: String? = null,
    val selectedRelationship: ContactRelationshipState? = null,
    val sortOption: ContactSortOption = ContactSortOption.DEFAULT,
    val availableCountries: List<CountryDirectoryOption> = emptyList(),
    val isOfflineUnreachable: Boolean = false,
    val errorBanner: String? = null,
    val hasLoadedOnce: Boolean = false,
    val comingSoonFeature: String? = null,
    val pendingToggleIds: Set<String> = emptySet()
)

class TelefamAppViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = TelefamRepository(
        context = application.applicationContext,
        baseUrl = BuildConfig.TELEFAM_API_BASE_URL,
        isDebugBuild = BuildConfig.DEBUG
    )
    private val firebaseAuth = FirebaseAuthCoordinator(application.applicationContext)

    private var activeVerificationId: String? = null
    private var activeResendToken: PhoneAuthProvider.ForceResendingToken? = null
    private var activeLinkVerificationId: String? = null
    private var activeLinkResendToken: PhoneAuthProvider.ForceResendingToken? = null

    val sessionState: StateFlow<SessionBootstrapState> = repository.sessionState

    val pendingUploads: StateFlow<List<PendingUploadEntity>> = repository.pendingUploads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val pendingFollowCount: StateFlow<Int> = repository.pendingFollowCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), 0)

    private val initialCountry = repository.suggestInitialCountry()
    private val _uiState = MutableStateFlow(
        TelefamUiState(
            selectedCountry = initialCountry,
            detectedCountryIso = initialCountry.isoCode
        )
    )
    val uiState: StateFlow<TelefamUiState> = _uiState.asStateFlow()

    private val _contactsState = MutableStateFlow(ContactsUiState())
    val contactsState: StateFlow<ContactsUiState> = _contactsState.asStateFlow()

    private var countdownJob: Job? = null
    private var linkCountdownJob: Job? = null
    private var contactsLoadJob: Job? = null
    private var contactsSearchJob: Job? = null

    init {
        viewModelScope.launch {
            repository.bootstrapSession()
        }
    }

    fun resolveMediaUrl(urlOrPath: String?): String? = repository.resolveMediaUrl(urlOrPath)

    fun onAppResumed() {
        viewModelScope.launch {
            if (repository.evaluateSecurityGate()) {
                repository.syncInBackgroundOrNow()
            }
        }
    }

    fun onCountrySearchChanged(query: String) {
        _uiState.update {
            it.copy(
                countrySearchQuery = query,
                filteredCountries = CountryCatalog.search(query)
            )
        }
    }

    fun onCountrySelected(country: CountryOption) {
        _uiState.update { state ->
            val validated = repository.validatePhoneNumber(country, state.phoneNumberInput)
            state.copy(
                selectedCountry = country,
                countrySearchQuery = "",
                filteredCountries = CountryCatalog.countries,
                isPhoneValid = validated != null,
                formattedE164 = validated.orEmpty(),
                feedbackType = AuthFeedbackType.NONE,
                linkPhoneError = null
            )
        }
    }

    fun onPhoneNumberChanged(input: String) {
        val sanitized = input.filter { it.isDigit() || it == ' ' || it == '-' }.take(18)
        _uiState.update { state ->
            val validated = repository.validatePhoneNumber(state.selectedCountry, sanitized)
            state.copy(
                phoneNumberInput = sanitized,
                isPhoneValid = validated != null,
                formattedE164 = validated.orEmpty(),
                feedbackType = AuthFeedbackType.NONE,
                linkPhoneError = null
            )
        }
    }

    fun onOtpChanged(input: String) {
        val digits = input.filter { it.isDigit() }.take(6)
        _uiState.update {
            it.copy(
                otpCode = digits,
                feedbackType = AuthFeedbackType.NONE,
                linkPhoneError = null
            )
        }
    }

    fun clearFeedback() {
        _uiState.update { it.copy(feedbackType = AuthFeedbackType.NONE) }
    }

    fun consumeOtpNavigationEvent() {
        _uiState.update { it.copy(navigateToOtpEvent = false) }
    }

    fun consumeEditBackEvent() {
        _uiState.update { it.copy(navigateBackFromEditEvent = false) }
    }

    fun consumePhoneLinkNavEvent() {
        _uiState.update { it.copy(navigateToPhoneLinkEvent = false) }
    }

    fun consumePhoneLinkSuccessEvent() {
        _uiState.update { it.copy(linkPhoneSuccessEvent = false) }
    }

    fun sendOtp(activity: Activity?, isResend: Boolean = false) {
        val current = _uiState.value
        if (current.isSendingOtp || current.isVerifyingOtp || current.isGoogleSigningIn) return
        if (isResend && current.resendCountdownSeconds > 0L) return
        if (!current.isPhoneValid) return
        if (activity == null) {
            _uiState.update { it.copy(feedbackType = AuthFeedbackType.GENERIC_ERROR) }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSendingOtp = true, feedbackType = AuthFeedbackType.NONE) }
            when (val preflight = repository.preflightFirebasePhoneOtp(current.selectedCountry, current.phoneNumberInput)) {
                is NetworkResult.Success -> {
                    when (
                        val fbStart = firebaseAuth.startPhoneNumberVerification(
                            activity = activity,
                            e164Phone = preflight.data.formattedPhone,
                            resendToken = if (isResend) activeResendToken else null
                        )
                    ) {
                        is FirebasePhoneStartOutcome.CodeSent -> {
                            activeVerificationId = fbStart.verificationId
                            activeResendToken = fbStart.resendToken
                            _uiState.update {
                                it.copy(
                                    isSendingOtp = false,
                                    formattedE164 = preflight.data.formattedPhone,
                                    otpCode = if (isResend) "" else it.otpCode,
                                    navigateToOtpEvent = !isResend
                                )
                            }
                            startCountdown(preflight.data.resendCooldownSeconds)
                        }
                        is FirebasePhoneStartOutcome.AutoVerified -> {
                            completeAutoPhoneSignIn(fbStart.credential)
                        }
                        FirebasePhoneStartOutcome.RateLimited -> {
                            _uiState.update {
                                it.copy(
                                    isSendingOtp = false,
                                    feedbackType = AuthFeedbackType.RATE_LIMITED,
                                    rateLimitSeconds = 60L
                                )
                            }
                            startCountdown(60L)
                        }
                        FirebasePhoneStartOutcome.NoInternet -> {
                            _uiState.update {
                                it.copy(isSendingOtp = false, feedbackType = AuthFeedbackType.NO_INTERNET)
                            }
                        }
                        FirebasePhoneStartOutcome.Failed -> {
                            _uiState.update {
                                it.copy(isSendingOtp = false, feedbackType = AuthFeedbackType.GENERIC_ERROR)
                            }
                        }
                    }
                }
                is NetworkResult.RateLimited -> {
                    _uiState.update {
                        it.copy(
                            isSendingOtp = false,
                            feedbackType = AuthFeedbackType.RATE_LIMITED,
                            rateLimitSeconds = preflight.retryAfterSeconds
                        )
                    }
                    startCountdown(preflight.retryAfterSeconds)
                }
                NetworkResult.NoInternet -> {
                    _uiState.update {
                        it.copy(isSendingOtp = false, feedbackType = AuthFeedbackType.NO_INTERNET)
                    }
                }
                NetworkResult.DeviceBlocked -> {
                    _uiState.update { it.copy(isSendingOtp = false) }
                }
                else -> {
                    _uiState.update {
                        it.copy(isSendingOtp = false, feedbackType = AuthFeedbackType.GENERIC_ERROR)
                    }
                }
            }
        }
    }

    private suspend fun completeAutoPhoneSignIn(credential: PhoneAuthCredential) {
        when (val tokenRes = firebaseAuth.signInWithPhoneCredential(credential)) {
            is FirebaseTokenOutcome.Success -> exchangeFirebaseTokenForSession(tokenRes.idToken, fromOtpVerify = false)
            FirebaseTokenOutcome.NoInternet -> {
                _uiState.update { it.copy(isSendingOtp = false, feedbackType = AuthFeedbackType.NO_INTERNET) }
            }
            FirebaseTokenOutcome.Failed -> {
                _uiState.update { it.copy(isSendingOtp = false, feedbackType = AuthFeedbackType.GENERIC_ERROR) }
            }
        }
    }

    fun verifyOtp() {
        val current = _uiState.value
        val verificationId = activeVerificationId
        if (current.isVerifyingOtp || current.otpCode.length != 6) return
        if (verificationId.isNullOrBlank()) {
            _uiState.update { it.copy(feedbackType = AuthFeedbackType.GENERIC_ERROR) }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isVerifyingOtp = true, feedbackType = AuthFeedbackType.NONE) }
            when (val tokenRes = firebaseAuth.signInWithPhoneCode(verificationId, current.otpCode)) {
                is FirebaseTokenOutcome.Success -> {
                    exchangeFirebaseTokenForSession(tokenRes.idToken, fromOtpVerify = true)
                }
                FirebaseTokenOutcome.NoInternet -> {
                    _uiState.update {
                        it.copy(isVerifyingOtp = false, feedbackType = AuthFeedbackType.NO_INTERNET)
                    }
                }
                FirebaseTokenOutcome.Failed -> {
                    _uiState.update {
                        it.copy(isVerifyingOtp = false, feedbackType = AuthFeedbackType.GENERIC_ERROR)
                    }
                }
            }
        }
    }

    private suspend fun exchangeFirebaseTokenForSession(firebaseIdToken: String, fromOtpVerify: Boolean) {
        when (val res = repository.authenticateWithFirebaseIdToken(firebaseIdToken)) {
            is NetworkResult.Success -> {
                countdownJob?.cancel()
                activeVerificationId = null
                activeResendToken = null
                _uiState.update {
                    it.copy(
                        isSendingOtp = false,
                        isVerifyingOtp = false,
                        isGoogleSigningIn = false,
                        otpCode = ""
                    )
                }
            }
            is NetworkResult.RateLimited -> {
                _uiState.update {
                    it.copy(
                        isSendingOtp = false,
                        isVerifyingOtp = false,
                        isGoogleSigningIn = false,
                        feedbackType = AuthFeedbackType.RATE_LIMITED,
                        rateLimitSeconds = res.retryAfterSeconds
                    )
                }
            }
            NetworkResult.NoInternet -> {
                _uiState.update {
                    it.copy(
                        isSendingOtp = false,
                        isVerifyingOtp = false,
                        isGoogleSigningIn = false,
                        feedbackType = AuthFeedbackType.NO_INTERNET
                    )
                }
            }
            NetworkResult.DeviceBlocked -> {
                _uiState.update {
                    it.copy(isSendingOtp = false, isVerifyingOtp = false, isGoogleSigningIn = false)
                }
            }
            else -> {
                _uiState.update {
                    it.copy(
                        isSendingOtp = false,
                        isVerifyingOtp = false,
                        isGoogleSigningIn = false,
                        feedbackType = AuthFeedbackType.GENERIC_ERROR
                    )
                }
            }
        }
    }

    fun setGoogleSignInBusy(busy: Boolean) {
        _uiState.update { it.copy(isGoogleSigningIn = busy, feedbackType = AuthFeedbackType.NONE) }
    }

    fun cancelGoogleSignIn() {
        _uiState.update { it.copy(isGoogleSigningIn = false) }
    }

    fun showNoInternetError() {
        _uiState.update {
            it.copy(
                isSendingOtp = false,
                isVerifyingOtp = false,
                isGoogleSigningIn = false,
                feedbackType = AuthFeedbackType.NO_INTERNET
            )
        }
    }

    fun showGenericError() {
        _uiState.update {
            it.copy(
                isSendingOtp = false,
                isVerifyingOtp = false,
                isGoogleSigningIn = false,
                feedbackType = AuthFeedbackType.GENERIC_ERROR
            )
        }
    }

    fun submitGoogleIdToken(firebaseIdToken: String, @Suppress("UNUSED_PARAMETER") nonce: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isGoogleSigningIn = true, feedbackType = AuthFeedbackType.NONE) }
            exchangeFirebaseTokenForSession(firebaseIdToken, fromOtpVerify = false)
        }
    }

    fun onNavTabSelected(tab: TelefamNavTab) {
        _uiState.update {
            it.copy(
                activeNavTab = tab,
                comingSoonSheetFeature = when (tab) {
                    TelefamNavTab.HOME, TelefamNavTab.PROFILE -> null
                    else -> tab.name
                }
            )
        }
    }

    fun openComingSoonFeature(featureKey: String) {
        _uiState.update { it.copy(comingSoonSheetFeature = featureKey) }
    }

    fun dismissComingSoonSheet() {
        _uiState.update {
            it.copy(
                comingSoonSheetFeature = null,
                activeNavTab = if (it.activeNavTab == TelefamNavTab.PROFILE) TelefamNavTab.PROFILE else TelefamNavTab.HOME
            )
        }
    }

    fun onAvatarCropped(uri: Uri, cropRect: NormalizedCropRect) {
        viewModelScope.launch {
            repository.queueAndUploadAvatar(uri, cropRect)
        }
    }

    fun onBackgroundCropped(uri: Uri, cropRect: NormalizedCropRect, slotIndex: Int?) {
        viewModelScope.launch {
            repository.queueAndUploadBackground(uri, cropRect, slotIndex)
        }
    }

    fun onDeleteBackgroundSlot(slotIndex: Int) {
        viewModelScope.launch {
            repository.deleteBackgroundSlot(slotIndex)
        }
    }

    fun retryFailedUploads() {
        viewModelScope.launch {
            repository.retryFailedUploads()
        }
    }

    fun dismissQueuedUpload(taskId: String) {
        viewModelScope.launch {
            repository.dismissQueuedUpload(taskId)
        }
    }

    fun saveProfileEdit(
        displayName: String,
        handle: String,
        bio: String,
        dobIso: String,
        gender: String,
        countryIso: String
    ) {
        if (_uiState.value.isSavingProfile) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingProfile = true, profileEditError = null) }
            when (val res = repository.saveProfileEdit(displayName, handle, bio, dobIso, gender, countryIso)) {
                is NetworkResult.Success, NetworkResult.NoInternet -> {
                    // Saved online OR persisted offline-first in Room and queued for auto-sync
                    _uiState.update {
                        it.copy(
                            isSavingProfile = false,
                            profileEditError = null,
                            navigateBackFromEditEvent = true
                        )
                    }
                }
                NetworkResult.UsernameTaken -> {
                    _uiState.update {
                        it.copy(isSavingProfile = false, profileEditError = "Username unavailable")
                    }
                }
                NetworkResult.PhoneVerificationRequired -> {
                    _uiState.update {
                        it.copy(isSavingProfile = false, profileEditError = null)
                    }
                }
                NetworkResult.DeviceBlocked -> {
                    _uiState.update { it.copy(isSavingProfile = false) }
                }
                else -> {
                    _uiState.update {
                        it.copy(isSavingProfile = false, profileEditError = "Error has occurred, try again")
                    }
                }
            }
        }
    }

    fun onChangeCountryOrPhoneFromEdit() {
        _uiState.update {
            it.copy(
                linkPhoneOtpSentFormatted = null,
                linkPhoneError = null,
                otpCode = "",
                phoneNumberInput = "",
                isPhoneValid = false,
                navigateToPhoneLinkEvent = true
            )
        }
    }

    fun sendPhoneLinkOtp(activity: Activity?, isResend: Boolean = false) {
        val current = _uiState.value
        if (current.isLinkPhoneBusy || !current.isPhoneValid) return
        if (activity == null) {
            _uiState.update { it.copy(linkPhoneError = "Error has occurred, try again") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLinkPhoneBusy = true, linkPhoneError = null) }
            when (val preflight = repository.preflightFirebasePhoneOtp(current.selectedCountry, current.phoneNumberInput)) {
                is NetworkResult.Success -> {
                    when (
                        val fbStart = firebaseAuth.startPhoneNumberVerification(
                            activity = activity,
                            e164Phone = preflight.data.formattedPhone,
                            resendToken = if (isResend) activeLinkResendToken else null
                        )
                    ) {
                        is FirebasePhoneStartOutcome.CodeSent -> {
                            activeLinkVerificationId = fbStart.verificationId
                            activeLinkResendToken = fbStart.resendToken
                            _uiState.update {
                                it.copy(
                                    isLinkPhoneBusy = false,
                                    linkPhoneOtpSentFormatted = preflight.data.formattedPhone,
                                    otpCode = "",
                                    linkPhoneError = null
                                )
                            }
                            startLinkCountdown(preflight.data.resendCooldownSeconds)
                        }
                        is FirebasePhoneStartOutcome.AutoVerified -> {
                            completePhoneLinkCredential(fbStart.credential, current.selectedCountry.isoCode)
                        }
                        FirebasePhoneStartOutcome.RateLimited -> {
                            _uiState.update {
                                it.copy(isLinkPhoneBusy = false, linkPhoneError = "Error has occurred, try again")
                            }
                            startLinkCountdown(60L)
                        }
                        FirebasePhoneStartOutcome.NoInternet -> {
                            _uiState.update {
                                it.copy(isLinkPhoneBusy = false, linkPhoneError = "No internet, try again")
                            }
                        }
                        FirebasePhoneStartOutcome.Failed -> {
                            _uiState.update {
                                it.copy(isLinkPhoneBusy = false, linkPhoneError = "Error has occurred, try again")
                            }
                        }
                    }
                }
                is NetworkResult.RateLimited -> {
                    _uiState.update {
                        it.copy(
                            isLinkPhoneBusy = false,
                            linkPhoneError = "Error has occurred, try again"
                        )
                    }
                    startLinkCountdown(preflight.retryAfterSeconds)
                }
                NetworkResult.NoInternet -> {
                    _uiState.update {
                        it.copy(isLinkPhoneBusy = false, linkPhoneError = "No internet, try again")
                    }
                }
                else -> {
                    _uiState.update {
                        it.copy(isLinkPhoneBusy = false, linkPhoneError = "Error has occurred, try again")
                    }
                }
            }
        }
    }

    private suspend fun completePhoneLinkCredential(credential: PhoneAuthCredential, countryIso: String) {
        when (val tokenRes = firebaseAuth.linkPhoneCredentialToCurrentUser(credential)) {
            is FirebaseTokenOutcome.Success -> submitPhoneLinkFirebaseToken(tokenRes.idToken, countryIso)
            FirebaseTokenOutcome.NoInternet -> {
                _uiState.update { it.copy(isLinkPhoneBusy = false, linkPhoneError = "No internet, try again") }
            }
            FirebaseTokenOutcome.Failed -> {
                _uiState.update { it.copy(isLinkPhoneBusy = false, linkPhoneError = "Error has occurred, try again") }
            }
        }
    }

    fun verifyPhoneLinkOtp() {
        val current = _uiState.value
        val verificationId = activeLinkVerificationId
        if (current.isLinkPhoneBusy || current.otpCode.length != 6) return
        if (verificationId.isNullOrBlank()) {
            _uiState.update { it.copy(linkPhoneError = "Error has occurred, try again") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLinkPhoneBusy = true, linkPhoneError = null) }
            when (val tokenRes = firebaseAuth.linkPhoneCodeToCurrentUser(verificationId, current.otpCode)) {
                is FirebaseTokenOutcome.Success -> {
                    submitPhoneLinkFirebaseToken(tokenRes.idToken, current.selectedCountry.isoCode)
                }
                FirebaseTokenOutcome.NoInternet -> {
                    _uiState.update { it.copy(isLinkPhoneBusy = false, linkPhoneError = "No internet, try again") }
                }
                FirebaseTokenOutcome.Failed -> {
                    _uiState.update { it.copy(isLinkPhoneBusy = false, linkPhoneError = "Error has occurred, try again") }
                }
            }
        }
    }

    private suspend fun submitPhoneLinkFirebaseToken(firebaseIdToken: String, countryIso: String) {
        when (repository.linkPhoneViaFirebase(firebaseIdToken, countryIso)) {
            is NetworkResult.Success -> {
                linkCountdownJob?.cancel()
                activeLinkVerificationId = null
                activeLinkResendToken = null
                _uiState.update {
                    it.copy(
                        isLinkPhoneBusy = false,
                        otpCode = "",
                        phoneNumberInput = "",
                        linkPhoneOtpSentFormatted = null,
                        linkPhoneError = null,
                        linkPhoneSuccessEvent = true
                    )
                }
            }
            NetworkResult.NoInternet -> {
                _uiState.update {
                    it.copy(isLinkPhoneBusy = false, linkPhoneError = "No internet, try again")
                }
            }
            else -> {
                _uiState.update {
                    it.copy(isLinkPhoneBusy = false, linkPhoneError = "Error has occurred, try again")
                }
            }
        }
    }

    fun resetPhoneLinkEntry() {
        activeLinkVerificationId = null
        activeLinkResendToken = null
        _uiState.update {
            it.copy(
                linkPhoneOtpSentFormatted = null,
                otpCode = "",
                linkPhoneError = null
            )
        }
    }

    fun openContactsScreen() {
        loadContactsDirectory(forceRefresh = false, showRefreshingSpinner = false)
    }

    fun refreshContacts() {
        loadContactsDirectory(forceRefresh = true, showRefreshingSpinner = true)
    }

    fun onContactsTabSelected(tab: ContactTabFilter) {
        if (_contactsState.value.activeTab == tab && _contactsState.value.hasLoadedOnce) return
        _contactsState.update { it.copy(activeTab = tab, errorBanner = null) }
        loadContactsDirectory(forceRefresh = false, showRefreshingSpinner = false)
    }

    fun openContactsComingSoon(featureKey: String) {
        _contactsState.update { it.copy(comingSoonFeature = featureKey) }
    }

    fun dismissContactsComingSoon() {
        _contactsState.update { it.copy(comingSoonFeature = null) }
    }

    fun onContactsSearchChanged(query: String) {
        val sanitized = query.take(64)
        if (_contactsState.value.searchQuery == sanitized) return
        _contactsState.update { it.copy(searchQuery = sanitized, errorBanner = null) }
        contactsSearchJob?.cancel()
        contactsSearchJob = viewModelScope.launch {
            delay(300L)
            loadContactsDirectory(forceRefresh = false, showRefreshingSpinner = false)
        }
    }

    fun onContactsFiltersApplied(countryIso: String?, relationship: ContactRelationshipState?) {
        _contactsState.update {
            it.copy(
                selectedCountryIso = countryIso,
                selectedRelationship = relationship,
                errorBanner = null
            )
        }
        loadContactsDirectory(forceRefresh = false, showRefreshingSpinner = false)
    }

    fun onContactsSortSelected(sort: ContactSortOption) {
        if (_contactsState.value.sortOption == sort) return
        _contactsState.update { it.copy(sortOption = sort, errorBanner = null) }
        loadContactsDirectory(forceRefresh = false, showRefreshingSpinner = false)
    }

    fun dismissContactsError() {
        _contactsState.update { it.copy(errorBanner = null) }
    }

    fun loadNextContactsPage() {
        val snap = _contactsState.value
        val targetPage = snap.nextPage ?: return
        if (!snap.hasMore || snap.isLoadingMore || snap.isInitialLoading || snap.isRefreshing) return

        viewModelScope.launch {
            _contactsState.update { it.copy(isLoadingMore = true) }
            when (
                val res = repository.loadContactsDirectory(
                    forceRefresh = false,
                    tab = snap.activeTab,
                    query = snap.searchQuery,
                    countryIso = snap.selectedCountryIso,
                    relationship = snap.selectedRelationship,
                    sort = snap.sortOption,
                    page = targetPage
                )
            ) {
                is ContactsLoadOutcome.Loaded -> {
                    _contactsState.update { cur ->
                        val seenIds = cur.items.mapTo(HashSet(cur.items.size)) { it.id }
                        val merged = cur.items + res.items.filter { seenIds.add(it.id) }
                        cur.copy(
                            items = merged,
                            isLoadingMore = false,
                            hasMore = res.hasMore,
                            nextPage = res.nextPage,
                            availableCountries = res.availableCountries.ifEmpty { cur.availableCountries },
                            isOfflineUnreachable = false
                        )
                    }
                }
                is ContactsLoadOutcome.OfflineCached -> {
                    _contactsState.update {
                        it.copy(isLoadingMore = false, hasMore = false, isOfflineUnreachable = true)
                    }
                }
                else -> {
                    _contactsState.update {
                        it.copy(isLoadingMore = false, errorBanner = "Error has occurred, try again")
                    }
                }
            }
        }
    }

    fun onContactFollowToggle(targetUserId: String) {
        val snap = _contactsState.value
        if (snap.pendingToggleIds.contains(targetUserId)) return
        val targetItem = snap.items.firstOrNull { it.id == targetUserId } ?: return
        val previousRelationship = targetItem.relationship
        val optimisticRelationship = when (previousRelationship) {
            ContactRelationshipState.NONE -> ContactRelationshipState.FOLLOWING
            ContactRelationshipState.FOLLOW_BACK -> ContactRelationshipState.FRIENDS
            ContactRelationshipState.FOLLOWING -> ContactRelationshipState.NONE
            ContactRelationshipState.FRIENDS -> ContactRelationshipState.FOLLOW_BACK
        }

        _contactsState.update { cur ->
            cur.copy(
                items = cur.items.map { item ->
                    if (item.id == targetUserId) item.copy(relationship = optimisticRelationship) else item
                },
                pendingToggleIds = cur.pendingToggleIds + targetUserId,
                errorBanner = null
            )
        }

        viewModelScope.launch {
            when (val res = repository.toggleFollow(targetUserId, previousRelationship)) {
                FollowToggleOutcome.Synced -> {
                    _contactsState.update { cur ->
                        cur.copy(
                            pendingToggleIds = cur.pendingToggleIds - targetUserId,
                            isOfflineUnreachable = false
                        )
                    }
                }
                FollowToggleOutcome.QueuedOffline -> {
                    _contactsState.update { cur ->
                        cur.copy(
                            pendingToggleIds = cur.pendingToggleIds - targetUserId,
                            isOfflineUnreachable = true
                        )
                    }
                }
                is FollowToggleOutcome.RateLimited -> {
                    _contactsState.update { cur ->
                        cur.copy(
                            items = cur.items.map { item ->
                                if (item.id == targetUserId) item.copy(relationship = previousRelationship) else item
                            },
                            pendingToggleIds = cur.pendingToggleIds - targetUserId,
                            errorBanner = res.message
                        )
                    }
                }
                else -> {
                    _contactsState.update { cur ->
                        cur.copy(
                            items = cur.items.map { item ->
                                if (item.id == targetUserId) item.copy(relationship = previousRelationship) else item
                            },
                            pendingToggleIds = cur.pendingToggleIds - targetUserId
                        )
                    }
                }
            }
        }
    }

    private fun loadContactsDirectory(forceRefresh: Boolean, showRefreshingSpinner: Boolean) {
        contactsLoadJob?.cancel()
        val snap = _contactsState.value
        _contactsState.update { cur ->
            cur.copy(
                isInitialLoading = !showRefreshingSpinner && (!cur.hasLoadedOnce || cur.items.isEmpty()),
                isRefreshing = showRefreshingSpinner,
                isLoadingMore = false,
                errorBanner = null
            )
        }
        contactsLoadJob = viewModelScope.launch {
            when (
                val res = repository.loadContactsDirectory(
                    forceRefresh = forceRefresh,
                    tab = snap.activeTab,
                    query = snap.searchQuery,
                    countryIso = snap.selectedCountryIso,
                    relationship = snap.selectedRelationship,
                    sort = snap.sortOption,
                    page = 0
                )
            ) {
                is ContactsLoadOutcome.Loaded -> {
                    _contactsState.update { cur ->
                        cur.copy(
                            items = res.items,
                            isInitialLoading = false,
                            isRefreshing = false,
                            hasMore = res.hasMore,
                            nextPage = res.nextPage,
                            availableCountries = res.availableCountries.ifEmpty { cur.availableCountries },
                            isOfflineUnreachable = false,
                            errorBanner = null,
                            hasLoadedOnce = true
                        )
                    }
                }
                is ContactsLoadOutcome.OfflineCached -> {
                    _contactsState.update { cur ->
                        cur.copy(
                            items = res.cachedItems,
                            isInitialLoading = false,
                            isRefreshing = false,
                            hasMore = false,
                            nextPage = null,
                            availableCountries = res.availableCountries.ifEmpty { cur.availableCountries },
                            isOfflineUnreachable = true,
                            errorBanner = null,
                            hasLoadedOnce = true
                        )
                    }
                }
                ContactsLoadOutcome.ServerError -> {
                    _contactsState.update { cur ->
                        cur.copy(
                            isInitialLoading = false,
                            isRefreshing = false,
                            errorBanner = "Error has occurred, try again",
                            hasLoadedOnce = true
                        )
                    }
                }
                ContactsLoadOutcome.DeviceBlocked,
                ContactsLoadOutcome.Unauthorized -> {
                    _contactsState.update { cur ->
                        cur.copy(isInitialLoading = false, isRefreshing = false)
                    }
                }
            }
        }
    }

    fun logout() {
        contactsLoadJob?.cancel()
        contactsSearchJob?.cancel()
        activeVerificationId = null
        activeResendToken = null
        activeLinkVerificationId = null
        activeLinkResendToken = null
        viewModelScope.launch {
            firebaseAuth.signOutFirebaseAndCredentials()
            repository.logout()
            _contactsState.value = ContactsUiState()
            _uiState.update {
                it.copy(
                    otpCode = "",
                    activeNavTab = TelefamNavTab.HOME,
                    comingSoonSheetFeature = null,
                    linkPhoneOtpSentFormatted = null,
                    profileEditError = null
                )
            }
        }
    }

    private fun startCountdown(initialSeconds: Long) {
        countdownJob?.cancel()
        val start = initialSeconds.coerceAtLeast(0L)
        _uiState.update { it.copy(resendCountdownSeconds = start) }
        if (start == 0L) return
        countdownJob = viewModelScope.launch {
            var remaining = start
            while (remaining > 0L) {
                delay(1000L)
                remaining -= 1L
                _uiState.update { it.copy(resendCountdownSeconds = remaining) }
            }
        }
    }

    private fun startLinkCountdown(initialSeconds: Long) {
        linkCountdownJob?.cancel()
        val start = initialSeconds.coerceAtLeast(0L)
        _uiState.update { it.copy(linkPhoneCountdownSeconds = start) }
        if (start == 0L) return
        linkCountdownJob = viewModelScope.launch {
            var remaining = start
            while (remaining > 0L) {
                delay(1000L)
                remaining -= 1L
                _uiState.update { it.copy(linkPhoneCountdownSeconds = remaining) }
            }
        }
    }
}
