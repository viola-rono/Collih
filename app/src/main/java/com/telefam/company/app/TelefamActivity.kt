package com.telefam.company.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.telefam.company.android.repository.SessionBootstrapState
import com.telefam.company.app.auth.findActivity
import com.telefam.company.app.ui.icons.TelefamLogoBadge3D
import com.telefam.company.app.ui.screens.TelefamContactsScreen
import com.telefam.company.app.ui.screens.TelefamEditProfileScreen
import com.telefam.company.app.ui.screens.TelefamHomeScreen
import com.telefam.company.app.ui.screens.TelefamOtpVerifyScreen
import com.telefam.company.app.ui.screens.TelefamPhoneAuthScreen
import com.telefam.company.app.ui.screens.TelefamPhoneChallengeModal
import com.telefam.company.app.ui.screens.TelefamSecurityBlockedScreen
import com.telefam.company.app.ui.theme.LocalTelefamTokens
import com.telefam.company.app.ui.theme.TelefamTheme
import com.telefam.company.app.viewmodel.TelefamAppViewModel
import com.telefam.company.app.viewmodel.TelefamUiState
import kotlinx.serialization.Serializable

@Serializable
data object PhoneAuthRoute

@Serializable
data object OtpVerifyRoute

@Serializable
data object HomeRoute

@Serializable
data object ContactsRoute

@Serializable
data object EditProfileRoute

@Serializable
data object PhoneLinkVerifyRoute

class TelefamActivity : ComponentActivity() {

    private val viewModel: TelefamAppViewModel by viewModels()

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TelefamTheme {
                val windowSizeClass = calculateWindowSizeClass(this)
                val sessionState by viewModel.sessionState.collectAsStateWithLifecycle()
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()

                TelefamAppRoot(
                    sessionState = sessionState,
                    uiState = uiState,
                    widthSizeClass = windowSizeClass.widthSizeClass,
                    viewModel = viewModel
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppResumed()
    }
}

@Composable
fun TelefamAppRoot(
    sessionState: SessionBootstrapState,
    uiState: TelefamUiState,
    widthSizeClass: WindowWidthSizeClass,
    viewModel: TelefamAppViewModel
) {
    val hostActivity = LocalContext.current.findActivity()

    when (sessionState) {
        SessionBootstrapState.Checking -> {
            val tokens = LocalTelefamTokens.current
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background
            ) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TelefamLogoBadge3D(size = 72.dp, cornerRadius = 18.dp)
                    CircularProgressIndicator(
                        color = tokens.crimsonPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(96.dp)
                    )
                }
            }
        }

        SessionBootstrapState.DeviceTampered -> {
            TelefamSecurityBlockedScreen()
        }

        SessionBootstrapState.Unauthenticated -> {
            val navController = rememberNavController()
            LaunchedEffect(uiState.navigateToOtpEvent) {
                if (uiState.navigateToOtpEvent) {
                    viewModel.consumeOtpNavigationEvent()
                    navController.navigate(OtpVerifyRoute)
                }
            }
            NavHost(
                navController = navController,
                startDestination = PhoneAuthRoute
            ) {
                composable<PhoneAuthRoute> {
                    TelefamPhoneAuthScreen(
                        uiState = uiState,
                        onCountrySelected = viewModel::onCountrySelected,
                        onCountrySearchChanged = viewModel::onCountrySearchChanged,
                        onPhoneNumberChanged = viewModel::onPhoneNumberChanged,
                        onSendOtpClick = { viewModel.sendOtp(activity = hostActivity, isResend = false) },
                        onGoogleSignInStarted = { viewModel.setGoogleSignInBusy(true) },
                        onGoogleTokenReceived = viewModel::submitGoogleIdToken,
                        onGoogleSignInFailed = viewModel::showGenericError,
                        onGoogleSignInCancelled = viewModel::cancelGoogleSignIn,
                        onGoogleSignInNoInternet = viewModel::showNoInternetError
                    )
                }
                composable<OtpVerifyRoute> {
                    TelefamOtpVerifyScreen(
                        uiState = uiState,
                        onOtpChanged = viewModel::onOtpChanged,
                        onVerifyClick = viewModel::verifyOtp,
                        onResendClick = { viewModel.sendOtp(activity = hostActivity, isResend = true) },
                        onChangePhoneClick = {
                            viewModel.clearFeedback()
                            navController.popBackStack()
                        }
                    )
                }
            }
        }

        is SessionBootstrapState.Authenticated -> {
            val navController = rememberNavController()
            val pendingUploads by viewModel.pendingUploads.collectAsStateWithLifecycle()
            val contactsState by viewModel.contactsState.collectAsStateWithLifecycle()

            LaunchedEffect(uiState.navigateBackFromEditEvent) {
                if (uiState.navigateBackFromEditEvent) {
                    viewModel.consumeEditBackEvent()
                    navController.popBackStack()
                }
            }
            LaunchedEffect(uiState.navigateToPhoneLinkEvent) {
                if (uiState.navigateToPhoneLinkEvent) {
                    viewModel.consumePhoneLinkNavEvent()
                    navController.navigate(PhoneLinkVerifyRoute)
                }
            }
            LaunchedEffect(uiState.linkPhoneSuccessEvent) {
                if (uiState.linkPhoneSuccessEvent) {
                    viewModel.consumePhoneLinkSuccessEvent()
                    navController.popBackStack(EditProfileRoute, inclusive = false)
                }
            }

            NavHost(
                navController = navController,
                startDestination = HomeRoute
            ) {
                composable<HomeRoute> {
                    TelefamHomeScreen(
                        user = sessionState.user,
                        isOfflineCached = sessionState.isOfflineCached,
                        pendingUploads = pendingUploads,
                        resolveMediaUrl = viewModel::resolveMediaUrl,
                        uiState = uiState,
                        widthSizeClass = widthSizeClass,
                        onNavTabSelected = viewModel::onNavTabSelected,
                        onFeatureClick = viewModel::openComingSoonFeature,
                        onDismissSheet = viewModel::dismissComingSoonSheet,
                        onEditProfileClick = { navController.navigate(EditProfileRoute) },
                        onAvatarCropped = viewModel::onAvatarCropped,
                        onBackgroundCropped = viewModel::onBackgroundCropped,
                        onDeleteBackgroundSlot = viewModel::onDeleteBackgroundSlot,
                        onRetryUploads = viewModel::retryFailedUploads,
                        onDismissUploadError = viewModel::dismissQueuedUpload,
                        onContactsClick = { navController.navigate(ContactsRoute) },
                        onLogoutClick = viewModel::logout
                    )
                }

                composable<ContactsRoute> {
                    LaunchedEffect(Unit) {
                        viewModel.openContactsScreen()
                    }
                    TelefamContactsScreen(
                        contactsState = contactsState,
                        resolveMediaUrl = viewModel::resolveMediaUrl,
                        onBackClick = { navController.popBackStack() },
                        onRefresh = viewModel::refreshContacts,
                        onLoadMore = viewModel::loadNextContactsPage,
                        onTabSelected = viewModel::onContactsTabSelected,
                        onComingSoonTabClick = viewModel::openContactsComingSoon,
                        onDismissComingSoon = viewModel::dismissContactsComingSoon,
                        onSearchChanged = viewModel::onContactsSearchChanged,
                        onFiltersApplied = viewModel::onContactsFiltersApplied,
                        onSortSelected = viewModel::onContactsSortSelected,
                        onFollowToggle = viewModel::onContactFollowToggle,
                        onDismissError = viewModel::dismissContactsError
                    )
                }

                composable<EditProfileRoute> {
                    TelefamEditProfileScreen(
                        user = sessionState.user,
                        detectedCountryIso = uiState.detectedCountryIso,
                        isSaving = uiState.isSavingProfile,
                        errorMessage = uiState.profileEditError,
                        onBackClick = { navController.popBackStack() },
                        onChangeCountryPhoneClick = viewModel::onChangeCountryOrPhoneFromEdit,
                        onSaveClick = viewModel::saveProfileEdit
                    )
                }

                composable<PhoneLinkVerifyRoute> {
                    TelefamPhoneChallengeModal(
                        selectedCountry = uiState.selectedCountry,
                        filteredCountries = uiState.filteredCountries,
                        countrySearchQuery = uiState.countrySearchQuery,
                        phoneNumberInput = uiState.phoneNumberInput,
                        isPhoneValid = uiState.isPhoneValid,
                        otpCode = uiState.otpCode,
                        otpSentFormattedPhone = uiState.linkPhoneOtpSentFormatted,
                        isBusy = uiState.isLinkPhoneBusy,
                        resendCountdownSeconds = uiState.linkPhoneCountdownSeconds,
                        errorMessage = uiState.linkPhoneError,
                        allowDismiss = true,
                        onDismiss = { navController.popBackStack() },
                        onCountrySelected = viewModel::onCountrySelected,
                        onCountrySearchChanged = viewModel::onCountrySearchChanged,
                        onPhoneNumberChanged = viewModel::onPhoneNumberChanged,
                        onSendOtpClick = {
                            viewModel.sendPhoneLinkOtp(
                                activity = hostActivity,
                                isResend = !uiState.linkPhoneOtpSentFormatted.isNullOrBlank()
                            )
                        },
                        onOtpChanged = viewModel::onOtpChanged,
                        onVerifyClick = viewModel::verifyPhoneLinkOtp,
                        onChangePhoneClick = viewModel::resetPhoneLinkEntry
                    )
                }
            }

            // Mandatory modal challenge whenever Google account triggers suspicious action / server 428 gate
            if (sessionState.user.authProvider == "GOOGLE" &&
                !sessionState.user.phoneVerified &&
                sessionState.user.requiresPhoneVerification
            ) {
                TelefamPhoneChallengeModal(
                    selectedCountry = uiState.selectedCountry,
                    filteredCountries = uiState.filteredCountries,
                    countrySearchQuery = uiState.countrySearchQuery,
                    phoneNumberInput = uiState.phoneNumberInput,
                    isPhoneValid = uiState.isPhoneValid,
                    otpCode = uiState.otpCode,
                    otpSentFormattedPhone = uiState.linkPhoneOtpSentFormatted,
                    isBusy = uiState.isLinkPhoneBusy,
                    resendCountdownSeconds = uiState.linkPhoneCountdownSeconds,
                    errorMessage = uiState.linkPhoneError,
                    allowDismiss = false,
                    onDismiss = {},
                    onCountrySelected = viewModel::onCountrySelected,
                    onCountrySearchChanged = viewModel::onCountrySearchChanged,
                    onPhoneNumberChanged = viewModel::onPhoneNumberChanged,
                    onSendOtpClick = {
                        viewModel.sendPhoneLinkOtp(
                            activity = hostActivity,
                            isResend = !uiState.linkPhoneOtpSentFormatted.isNullOrBlank()
                        )
                    },
                    onOtpChanged = viewModel::onOtpChanged,
                    onVerifyClick = viewModel::verifyPhoneLinkOtp,
                    onChangePhoneClick = viewModel::resetPhoneLinkEntry
                )
            }
        }
    }
}
