package com.telefam.company.app

import android.content.Context
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.telefam.company.android.local.CachedProfileEntity
import com.telefam.company.android.local.PendingUploadEntity
import com.telefam.company.android.local.TelefamLocalDatabase
import com.telefam.company.android.local.UploadQueueStatus
import com.telefam.company.android.local.UploadTaskType
import com.telefam.company.android.network.CountryCatalog
import com.telefam.company.android.security.CachedUserProfile
import com.telefam.company.app.ui.screens.TelefamEditProfileScreen
import com.telefam.company.app.ui.screens.TelefamHomeScreen
import com.telefam.company.app.ui.screens.TelefamOtpVerifyScreen
import com.telefam.company.app.ui.screens.TelefamOwnerProfileScreen
import com.telefam.company.app.ui.screens.TelefamPhoneAuthScreen
import com.telefam.company.app.ui.screens.TelefamPhoneChallengeModal
import com.telefam.company.app.ui.screens.TelefamSecurityBlockedScreen
import com.telefam.company.app.ui.theme.TelefamTheme
import com.telefam.company.app.viewmodel.TelefamUiState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class TelefamRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `app name matches Telefam`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Telefam", context.getString(R.string.app_name))
    }

    @Test
    fun `phone auth screen renders controls and handles input`() {
        var latestPhone = ""
        composeRule.setContent {
            TelefamTheme(darkTheme = false) {
                TelefamPhoneAuthScreen(
                    uiState = TelefamUiState(selectedCountry = CountryCatalog.countries.first()),
                    onCountrySelected = {},
                    onCountrySearchChanged = {},
                    onPhoneNumberChanged = { latestPhone = it },
                    onSendOtpClick = {},
                    onGoogleSignInStarted = {},
                    onGoogleTokenReceived = { _, _ -> },
                    onGoogleSignInFailed = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("country_picker_button").assertIsDisplayed()
        composeRule.onNodeWithTag("phone_input").performTextInput("712345678")
        assertTrue(latestPhone.contains("712345678"))
        composeRule.onNodeWithTag("send_otp_button").assertIsDisplayed()
        composeRule.onNodeWithTag("google_signin_button").assertIsDisplayed()
    }

    @Test
    fun `otp screen displays countdown and verify button`() {
        var changePhoneClicked = false
        composeRule.setContent {
            TelefamTheme(darkTheme = false) {
                TelefamOtpVerifyScreen(
                    uiState = TelefamUiState(
                        selectedCountry = CountryCatalog.countries.first(),
                        formattedE164 = "+254712345678",
                        resendCountdownSeconds = 30L
                    ),
                    onOtpChanged = {},
                    onVerifyClick = {},
                    onResendClick = {},
                    onChangePhoneClick = { changePhoneClicked = true }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("00:30").assertIsDisplayed()
        composeRule.onNodeWithTag("verify_otp_button").assertIsDisplayed()
        composeRule.onNodeWithTag("change_phone_button").performClick()
        assertTrue(changePhoneClicked)
    }

    @Test
    fun `home screen displays top icons and bottom navigation tabs`() {
        var selectedFeature = ""
        composeRule.setContent {
            TelefamTheme(darkTheme = true) {
                TelefamHomeScreen(
                    user = CachedUserProfile("u1", "tele283838", "Telefam User"),
                    isOfflineCached = false,
                    uiState = TelefamUiState(selectedCountry = CountryCatalog.countries.first()),
                    widthSizeClass = WindowWidthSizeClass.Compact,
                    onNavTabSelected = {},
                    onFeatureClick = { selectedFeature = it },
                    onDismissSheet = {},
                    onLogoutClick = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_top_search").performClick()
        assertEquals("SEARCH", selectedFeature)
        composeRule.onNodeWithTag("nav_home").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_reels").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_post").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_chats").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_profile").assertIsDisplayed()
    }

    @Test
    fun `owner profile renders layout with coming soon sections and retryable upload banner`() {
        var editClicked = false
        var retryClicked = false
        composeRule.setContent {
            TelefamTheme(darkTheme = false) {
                TelefamOwnerProfileScreen(
                    user = CachedUserProfile(
                        id = "u1",
                        handle = "tele283838",
                        displayName = "Telefam User",
                        bio = "Software Developer",
                        countryIso = "KE",
                        verified = false
                    ),
                    isOfflineCached = false,
                    pendingUploads = listOf(
                        PendingUploadEntity(
                            taskId = "t1",
                            userId = "u1",
                            taskType = UploadTaskType.AVATAR,
                            localFilePath = "/tmp/tf_test.jpg",
                            payloadJson = null,
                            slotIndex = 0,
                            status = UploadQueueStatus.FAILED,
                            progressPercent = 0,
                            retryCount = 1,
                            lastErrorMessage = "No internet, try again",
                            createdAtEpochMillis = 1000L,
                            updatedAtEpochMillis = 1000L
                        )
                    ),
                    resolveMediaUrl = { it },
                    onEditProfileClick = { editClicked = true },
                    onOpenComingSoon = {},
                    onAvatarCropped = { _, _ -> },
                    onBackgroundCropped = { _, _, _ -> },
                    onDeleteBackgroundSlot = {},
                    onRetryUploads = { retryClicked = true },
                    onDismissUploadError = {},
                    onLogoutClick = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("owner_profile_screen").assertIsDisplayed()
        composeRule.onNodeWithText("Telefam User").assertIsDisplayed()
        composeRule.onNodeWithText("@tele283838").assertIsDisplayed()
        composeRule.onNodeWithTag("change_background_button").assertIsDisplayed()
        composeRule.onNodeWithTag("change_avatar_button").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_followers_coming_soon").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_following_coming_soon").assertIsDisplayed()
        composeRule.onNodeWithTag("share_profile_button").assertIsDisplayed()
        composeRule.onNodeWithTag("upload_retry_button").performClick()
        assertTrue(retryClicked)
        composeRule.onNodeWithTag("edit_profile_button").performClick()
        assertTrue(editClicked)
    }

    @Test
    fun `edit profile enforces age 13+ and triggers save when valid`() {
        var savedName = ""
        var savedCountry = ""
        val cal10 = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { add(Calendar.YEAR, -10) }
        val underageDob = String.format(
            "%04d-%02d-%02d",
            cal10.get(Calendar.YEAR),
            cal10.get(Calendar.MONTH) + 1,
            cal10.get(Calendar.DAY_OF_MONTH)
        )

        composeRule.setContent {
            TelefamTheme(darkTheme = false) {
                TelefamEditProfileScreen(
                    user = CachedUserProfile(
                        id = "u_google",
                        handle = "google_283838",
                        displayName = "Google Telefam",
                        bio = "Mobile Engineer",
                        dateOfBirth = underageDob,
                        gender = "MALE",
                        countryIso = "KE",
                        authProvider = "GOOGLE",
                        phoneVerified = false
                    ),
                    detectedCountryIso = "US",
                    isSaving = false,
                    errorMessage = null,
                    onBackClick = {},
                    onChangeCountryPhoneClick = {},
                    onSaveClick = { name, _, _, _, _, country ->
                        savedName = name
                        savedCountry = country
                    }
                )
            }
        }
        composeRule.waitForIdle()
        // Underage DOB keeps Save disabled
        composeRule.onNodeWithTag("edit_profile_save_button").assertIsNotEnabled()

        // Replace with adult DOB (2000-05-15) and Google-detected US country applies automatically
        composeRule.onNodeWithTag("edit_dob_input").performTextReplacement("2000-05-15")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("edit_profile_save_button").assertIsEnabled().performClick()
        assertEquals("Google Telefam", savedName)
        assertEquals("US", savedCountry)
    }

    @Test
    fun `phone challenge modal renders and enforces non-dismissible mode for suspicious Google signal`() {
        composeRule.setContent {
            TelefamTheme(darkTheme = false) {
                TelefamPhoneChallengeModal(
                    selectedCountry = CountryCatalog.countries.first(),
                    filteredCountries = CountryCatalog.countries,
                    countrySearchQuery = "",
                    phoneNumberInput = "712345678",
                    isPhoneValid = true,
                    otpCode = "",
                    otpSentFormattedPhone = null,
                    isBusy = false,
                    resendCountdownSeconds = 0L,
                    errorMessage = null,
                    allowDismiss = false,
                    onDismiss = {},
                    onCountrySelected = {},
                    onCountrySearchChanged = {},
                    onPhoneNumberChanged = {},
                    onSendOtpClick = {},
                    onOtpChanged = {},
                    onVerifyClick = {},
                    onChangePhoneClick = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("phone_challenge_modal").assertIsDisplayed()
        composeRule.onNodeWithTag("phone_challenge_send_otp_button").assertIsEnabled()
        composeRule.onNodeWithTag("phone_challenge_back_button").assertDoesNotExist()
    }

    @Test
    fun `room offline database caches profile and releases phone-gated uploads`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = TelefamLocalDatabase.openInMemoryForTest(context)
        try {
            val dao = store.dao
            val profile = CachedUserProfile(
                id = "u_room_1",
                handle = "tele283838",
                displayName = "Telefam User",
                bio = "Offline First",
                countryIso = "KE"
            )
            dao.upsertProfile(CachedProfileEntity.fromProfile(profile))
            val loaded = dao.getProfile("u_room_1")
            assertEquals("tele283838", loaded?.handle)

            dao.upsertUpload(
                PendingUploadEntity(
                    taskId = "task_1",
                    userId = "u_room_1",
                    taskType = UploadTaskType.AVATAR,
                    localFilePath = "/tmp/tf_avatar.jpg",
                    payloadJson = null,
                    slotIndex = 0,
                    status = UploadQueueStatus.PHONE_VERIFY_REQUIRED,
                    progressPercent = 0,
                    retryCount = 0,
                    lastErrorMessage = null,
                    createdAtEpochMillis = 100L,
                    updatedAtEpochMillis = 100L
                )
            )
            assertEquals(1, dao.getPhoneGatedUploads("u_room_1").size)
            dao.releasePhoneGatedUploads("u_room_1", 200L)
            val actionable: List<PendingUploadEntity> = dao.getActionableUploads("u_room_1")
            assertEquals(1, actionable.size)
            assertEquals(UploadQueueStatus.QUEUED, actionable[0].status)
        } finally {
            store.close()
        }
    }

    @Test
    fun `tamper blocked screen displays security notice`() {
        composeRule.setContent {
            TelefamTheme(darkTheme = false) {
                TelefamSecurityBlockedScreen()
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("security_blocked_screen").assertIsDisplayed()
    }
}
