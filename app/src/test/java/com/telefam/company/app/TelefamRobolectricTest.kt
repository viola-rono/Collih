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
import com.telefam.company.android.local.CachedContactEntity
import com.telefam.company.android.local.CachedProfileEntity
import com.telefam.company.android.local.ContactsSyncStateEntity
import com.telefam.company.android.local.FollowActionType
import com.telefam.company.android.local.PendingFollowActionEntity
import com.telefam.company.android.local.PendingUploadEntity
import com.telefam.company.android.local.TelefamLocalDatabase
import com.telefam.company.android.local.UploadQueueStatus
import com.telefam.company.android.local.UploadTaskType
import com.telefam.company.android.network.ContactDirectoryItem
import com.telefam.company.android.network.ContactRelationshipState
import com.telefam.company.android.network.ContactSortOption
import com.telefam.company.android.network.CountryCatalog
import com.telefam.company.android.network.CountryDirectoryOption
import com.telefam.company.android.security.CachedUserProfile
import com.telefam.company.app.ui.screens.TelefamContactsScreen
import com.telefam.company.app.ui.screens.TelefamEditProfileScreen
import com.telefam.company.app.ui.screens.TelefamHomeScreen
import com.telefam.company.app.ui.screens.TelefamOtpVerifyScreen
import com.telefam.company.app.ui.screens.TelefamOwnerProfileScreen
import com.telefam.company.app.ui.screens.TelefamPhoneAuthScreen
import com.telefam.company.app.ui.screens.TelefamPhoneChallengeModal
import com.telefam.company.app.ui.screens.TelefamSecurityBlockedScreen
import com.telefam.company.app.ui.theme.TelefamTheme
import com.telefam.company.app.viewmodel.ContactsUiState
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

    @Test
    fun `home screen contacts button triggers dedicated contacts navigation`() {
        var contactsClicked = false
        composeRule.setContent {
            TelefamTheme(darkTheme = true) {
                TelefamHomeScreen(
                    user = CachedUserProfile("u1", "tele283838", "Telefam User"),
                    isOfflineCached = false,
                    uiState = TelefamUiState(selectedCountry = CountryCatalog.countries.first()),
                    widthSizeClass = WindowWidthSizeClass.Compact,
                    onNavTabSelected = {},
                    onFeatureClick = {},
                    onDismissSheet = {},
                    onContactsClick = { contactsClicked = true },
                    onLogoutClick = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_top_contacts").performClick()
        assertTrue(contactsClicked)
    }

    @Test
    fun `contacts screen renders directory states, filters, sort, coming soon and blocks row navigation`() {
        var backClicked = false
        var toggledId = ""
        var comingSoonTriggered = ""
        var appliedCountry: String? = null
        var appliedRel: ContactRelationshipState? = null
        var selectedSort = ContactSortOption.DEFAULT

        val sampleItems = listOf(
            ContactDirectoryItem(
                id = "c1",
                displayName = "Collins Rono",
                handle = "tele12524243",
                countryIso = "KE",
                countryName = "Kenya",
                relationship = ContactRelationshipState.FOLLOW_BACK,
                mutualCount = 2,
                suggestionScore = 90,
                updatedAtEpochMillis = 3000L
            ),
            ContactDirectoryItem(
                id = "c2",
                displayName = "Maxine Lavoo",
                handle = "tele42062219",
                countryIso = "US",
                countryName = "United States",
                relationship = ContactRelationshipState.FRIENDS,
                mutualCount = 5,
                suggestionScore = 95,
                updatedAtEpochMillis = 2000L
            ),
            ContactDirectoryItem(
                id = "c3",
                displayName = "Amani Dev",
                handle = "tele99001122",
                countryIso = "KE",
                countryName = "Kenya",
                relationship = ContactRelationshipState.NONE,
                mutualCount = 0,
                suggestionScore = 50,
                updatedAtEpochMillis = 1000L
            ),
            ContactDirectoryItem(
                id = "c4",
                displayName = "Nadia K",
                handle = "tele88001122",
                countryIso = "GB",
                countryName = "United Kingdom",
                relationship = ContactRelationshipState.FOLLOWING,
                mutualCount = 1,
                suggestionScore = 60,
                updatedAtEpochMillis = 500L
            )
        )

        composeRule.setContent {
            TelefamTheme(darkTheme = true) {
                TelefamContactsScreen(
                    contactsState = ContactsUiState(
                        items = sampleItems,
                        availableCountries = listOf(
                            CountryDirectoryOption("KE", "Kenya"),
                            CountryDirectoryOption("US", "United States")
                        ),
                        errorBanner = "Error has occurred, try again later"
                    ),
                    resolveMediaUrl = { it },
                    onBackClick = { backClicked = true },
                    onRefresh = {},
                    onLoadMore = {},
                    onTabSelected = {},
                    onComingSoonTabClick = { comingSoonTriggered = it },
                    onDismissComingSoon = {},
                    onSearchChanged = {},
                    onFiltersApplied = { country, rel ->
                        appliedCountry = country
                        appliedRel = rel
                    },
                    onSortSelected = { selectedSort = it },
                    onFollowToggle = { toggledId = it },
                    onDismissError = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Tabs, Discover People header, rate-limit banner, and all 4 button labels
        composeRule.onNodeWithTag("contacts_tab_all").assertIsDisplayed()
        composeRule.onNodeWithTag("contacts_tab_followers").assertIsDisplayed()
        composeRule.onNodeWithTag("contacts_tab_following").assertIsDisplayed()
        composeRule.onNodeWithTag("contacts_tab_groups").performClick()
        assertEquals("GROUPS", comingSoonTriggered)
        composeRule.onNodeWithTag("contacts_tab_channels").performClick()
        assertEquals("CHANNELS", comingSoonTriggered)

        composeRule.onNodeWithText("Discover People").assertIsDisplayed()
        composeRule.onNodeWithTag("contacts_error_banner").assertIsDisplayed()
        composeRule.onNodeWithText("Error has occurred, try again later").assertIsDisplayed()

        composeRule.onNodeWithTag("contacts_follow_btn_c1").assertIsDisplayed()
        composeRule.onNodeWithText("Follow Back").assertIsDisplayed()
        composeRule.onNodeWithTag("contacts_follow_btn_c2").assertIsDisplayed()
        composeRule.onNodeWithText("Friends").assertIsDisplayed()
        composeRule.onNodeWithTag("contacts_follow_btn_c3").assertIsDisplayed()
        composeRule.onNodeWithText("Follow").assertIsDisplayed()
        composeRule.onNodeWithTag("contacts_follow_btn_c4").assertIsDisplayed()

        // Tapping a contact row does NOT navigate or toggle follow
        composeRule.onNodeWithTag("contact_row_c1").performClick()
        assertEquals("", toggledId)
        assertEquals(false, backClicked)

        // Tapping the action capsule toggles follow
        composeRule.onNodeWithTag("contacts_follow_btn_c1").performClick()
        assertEquals("c1", toggledId)

        // Open Sort dropdown and select Mutuals
        composeRule.onNodeWithTag("contacts_sort_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("contacts_sort_mutuals").performClick()
        assertEquals(ContactSortOption.MUTUALS, selectedSort)

        // Open Filter sheet, pick Kenya + Friends, and apply
        composeRule.onNodeWithTag("contacts_filter_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Kenya").performClick()
        composeRule.onNodeWithTag("contacts_filter_apply").performClick()
        assertEquals("KE", appliedCountry)
        assertEquals(null, appliedRel)

        // Back button returns cleanly
        composeRule.onNodeWithTag("contacts_back_button").performClick()
        assertTrue(backClicked)
    }

    @Test
    fun `contacts screen displays skeleton loading and no-internet empty state`() {
        val loadingState = androidx.compose.runtime.mutableStateOf(true)
        composeRule.setContent {
            TelefamTheme(darkTheme = true) {
                TelefamContactsScreen(
                    contactsState = ContactsUiState(
                        items = emptyList(),
                        isInitialLoading = loadingState.value,
                        isOfflineUnreachable = !loadingState.value
                    ),
                    resolveMediaUrl = { it },
                    onBackClick = {},
                    onRefresh = {},
                    onLoadMore = {},
                    onTabSelected = {},
                    onComingSoonTabClick = {},
                    onDismissComingSoon = {},
                    onSearchChanged = {},
                    onFiltersApplied = { _, _ -> },
                    onSortSelected = {},
                    onFollowToggle = {},
                    onDismissError = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("contacts_skeleton_loading").assertIsDisplayed()

        loadingState.value = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("contacts_offline_empty").assertIsDisplayed()
        composeRule.onNodeWithText("No internet, try again").assertIsDisplayed()
    }

    @Test
    fun `room database persists contacts cache, sync state, and FIFO follow queue`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = TelefamLocalDatabase.openInMemoryForTest(context)
        try {
            val dao = store.dao
            val items = listOf(
                CachedContactEntity.fromDto(
                    ownerUserId = "owner_1",
                    dto = ContactDirectoryItem(
                        id = "u_2",
                        displayName = "Collins Rono",
                        handle = "tele12524243",
                        countryIso = "KE",
                        countryName = "Kenya",
                        relationship = ContactRelationshipState.NONE,
                        mutualCount = 2,
                        suggestionScore = 95,
                        updatedAtEpochMillis = 1000L
                    ),
                    cachedAtEpochMillis = 5000L
                ),
                CachedContactEntity.fromDto(
                    ownerUserId = "owner_1",
                    dto = ContactDirectoryItem(
                        id = "u_3",
                        displayName = "Maxine Lavoo",
                        handle = "tele42062219",
                        countryIso = "US",
                        countryName = "United States",
                        relationship = ContactRelationshipState.FOLLOW_BACK,
                        mutualCount = 4,
                        suggestionScore = 80,
                        updatedAtEpochMillis = 2000L
                    ),
                    cachedAtEpochMillis = 5000L
                )
            )
            dao.replaceOwnerContactsDirectory("owner_1", items)
            dao.upsertContactsSyncState(
                ContactsSyncStateEntity(
                    ownerUserId = "owner_1",
                    lastSyncedEpochMillis = 5000L,
                    availableCountriesJson = """[{"iso":"KE","name":"Kenya"}]"""
                )
            )

            val loaded = dao.getCachedContacts("owner_1")
            assertEquals(2, loaded.size)
            assertEquals("u_2", loaded[0].targetUserId)

            dao.updateCachedContactRelationship("owner_1", "u_2", ContactRelationshipState.FOLLOWING.name, 6000L)
            assertEquals(ContactRelationshipState.FOLLOWING.name, dao.getCachedContact("owner_1", "u_2")?.relationship)

            // Queue two offline follow actions out-of-order by timestamp and verify FIFO return order
            dao.upsertPendingFollowAction(
                PendingFollowActionEntity(
                    targetKey = CachedContactEntity.keyFor("owner_1", "u_3"),
                    ownerUserId = "owner_1",
                    targetUserId = "u_3",
                    actionType = FollowActionType.FOLLOW,
                    previousRelationship = ContactRelationshipState.FOLLOW_BACK.name,
                    optimisticRelationship = ContactRelationshipState.FRIENDS.name,
                    createdAtEpochMillis = 200L
                )
            )
            dao.upsertPendingFollowAction(
                PendingFollowActionEntity(
                    targetKey = CachedContactEntity.keyFor("owner_1", "u_2"),
                    ownerUserId = "owner_1",
                    targetUserId = "u_2",
                    actionType = FollowActionType.FOLLOW,
                    previousRelationship = ContactRelationshipState.NONE.name,
                    optimisticRelationship = ContactRelationshipState.FOLLOWING.name,
                    createdAtEpochMillis = 100L
                )
            )
            val queued = dao.getPendingFollowActions("owner_1")
            assertEquals(listOf("u_2", "u_3"), queued.map { it.targetUserId })

            dao.deletePendingFollowAction(CachedContactEntity.keyFor("owner_1", "u_2"))
            assertEquals(1, dao.getPendingFollowActions("owner_1").size)
            assertEquals(5000L, dao.getContactsSyncState("owner_1")?.lastSyncedEpochMillis)
        } finally {
            store.close()
        }
    }
}
