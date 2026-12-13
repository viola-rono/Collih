package com.telefam.company.app.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.telefam.company.android.local.PendingUploadEntity
import com.telefam.company.android.media.NormalizedCropRect
import com.telefam.company.android.network.CountryCatalog
import com.telefam.company.android.network.CountryOption
import com.telefam.company.android.network.NetworkResult
import com.telefam.company.android.repository.SessionBootstrapState
import com.telefam.company.android.repository.TelefamRepository
import com.telefam.company.app.BuildConfig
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

class TelefamAppViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = TelefamRepository(
        context = application.applicationContext,
        baseUrl = BuildConfig.TELEFAM_API_BASE_URL,
        isDebugBuild = BuildConfig.DEBUG
    )

    val sessionState: StateFlow<SessionBootstrapState> = repository.sessionState

    val pendingUploads: StateFlow<List<PendingUploadEntity>> = repository.pendingUploads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    private val initialCountry = repository.suggestInitialCountry()
    private val _uiState = MutableStateFlow(
        TelefamUiState(
            selectedCountry = initialCountry,
            detectedCountryIso = initialCountry.isoCode
        )
    )
    val uiState: StateFlow<TelefamUiState> = _uiState.asStateFlow()

    private var countdownJob: Job? = null
    private var linkCountdownJob: Job? = null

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

    fun sendOtp(isResend: Boolean = false) {
        val current = _uiState.value
        if (current.isSendingOtp || current.isVerifyingOtp || current.isGoogleSigningIn) return
        if (isResend && current.resendCountdownSeconds > 0L) return
        if (!current.isPhoneValid) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSendingOtp = true, feedbackType = AuthFeedbackType.NONE) }
            when (val res = repository.sendOtp(current.selectedCountry, current.phoneNumberInput)) {
                is NetworkResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isSendingOtp = false,
                            formattedE164 = res.data.formattedPhone,
                            otpCode = if (isResend) "" else it.otpCode,
                            navigateToOtpEvent = !isResend
                        )
                    }
                    startCountdown(res.data.resendCooldownSeconds)
                }
                is NetworkResult.RateLimited -> {
                    _uiState.update {
                        it.copy(
                            isSendingOtp = false,
                            feedbackType = AuthFeedbackType.RATE_LIMITED,
                            rateLimitSeconds = res.retryAfterSeconds
                        )
                    }
                    startCountdown(res.retryAfterSeconds)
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

    fun verifyOtp() {
        val current = _uiState.value
        if (current.isVerifyingOtp || current.otpCode.length != 6) return

        viewModelScope.launch {
            _uiState.update { it.copy(isVerifyingOtp = true, feedbackType = AuthFeedbackType.NONE) }
            when (val res = repository.verifyOtp(current.selectedCountry, current.phoneNumberInput, current.otpCode)) {
                is NetworkResult.Success -> {
                    countdownJob?.cancel()
                    _uiState.update { it.copy(isVerifyingOtp = false, otpCode = "") }
                }
                is NetworkResult.RateLimited -> {
                    _uiState.update {
                        it.copy(
                            isVerifyingOtp = false,
                            feedbackType = AuthFeedbackType.RATE_LIMITED,
                            rateLimitSeconds = res.retryAfterSeconds
                        )
                    }
                }
                NetworkResult.NoInternet -> {
                    _uiState.update {
                        it.copy(isVerifyingOtp = false, feedbackType = AuthFeedbackType.NO_INTERNET)
                    }
                }
                NetworkResult.DeviceBlocked -> {
                    _uiState.update { it.copy(isVerifyingOtp = false) }
                }
                else -> {
                    _uiState.update {
                        it.copy(isVerifyingOtp = false, feedbackType = AuthFeedbackType.GENERIC_ERROR)
                    }
                }
            }
        }
    }

    fun setGoogleSignInBusy(busy: Boolean) {
        _uiState.update { it.copy(isGoogleSigningIn = busy, feedbackType = AuthFeedbackType.NONE) }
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

    fun submitGoogleIdToken(idToken: String, nonce: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isGoogleSigningIn = true, feedbackType = AuthFeedbackType.NONE) }
            when (repository.authenticateWithGoogle(idToken, nonce)) {
                is NetworkResult.Success -> {
                    _uiState.update { it.copy(isGoogleSigningIn = false) }
                }
                NetworkResult.NoInternet -> {
                    _uiState.update {
                        it.copy(isGoogleSigningIn = false, feedbackType = AuthFeedbackType.NO_INTERNET)
                    }
                }
                NetworkResult.DeviceBlocked -> {
                    _uiState.update { it.copy(isGoogleSigningIn = false) }
                }
                else -> {
                    _uiState.update {
                        it.copy(isGoogleSigningIn = false, feedbackType = AuthFeedbackType.GENERIC_ERROR)
                    }
                }
            }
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

    fun sendPhoneLinkOtp() {
        val current = _uiState.value
        if (current.isLinkPhoneBusy || !current.isPhoneValid) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLinkPhoneBusy = true, linkPhoneError = null) }
            when (val res = repository.sendPhoneLinkOtp(current.selectedCountry, current.phoneNumberInput)) {
                is NetworkResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isLinkPhoneBusy = false,
                            linkPhoneOtpSentFormatted = res.data.formattedPhone,
                            otpCode = "",
                            linkPhoneError = null
                        )
                    }
                    startLinkCountdown(res.data.resendCooldownSeconds)
                }
                is NetworkResult.RateLimited -> {
                    _uiState.update {
                        it.copy(
                            isLinkPhoneBusy = false,
                            linkPhoneError = "Error has occurred, try again"
                        )
                    }
                    startLinkCountdown(res.retryAfterSeconds)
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

    fun verifyPhoneLinkOtp() {
        val current = _uiState.value
        if (current.isLinkPhoneBusy || current.otpCode.length != 6) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLinkPhoneBusy = true, linkPhoneError = null) }
            when (repository.verifyPhoneLinkOtp(current.selectedCountry, current.phoneNumberInput, current.otpCode)) {
                is NetworkResult.Success -> {
                    linkCountdownJob?.cancel()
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
    }

    fun resetPhoneLinkEntry() {
        _uiState.update {
            it.copy(
                linkPhoneOtpSentFormatted = null,
                otpCode = "",
                linkPhoneError = null
            )
        }
    }

    fun logout() {
        viewModelScope.launch {
            repository.logout()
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
