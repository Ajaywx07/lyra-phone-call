package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.telecom.CallAudioState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.preferences.LyraPreferences
import com.example.domain.model.CallHistoryItemData
import com.example.domain.model.CallStateEnum
import com.example.domain.model.CallTypeEnum
import com.example.domain.model.CallerInfo
import com.example.domain.model.ContactItemData
import com.example.service.CallParticipant
import com.example.service.CallStateManager
import com.example.service.NotificationHelper
import com.example.ui.components.ConferenceParticipantsSheet
import com.example.ui.components.TopIncomingCallBanner
import com.example.ui.screens.ActiveCallScreen
import com.example.ui.screens.IncomingCallScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.viewmodel.LyraMainViewModel
import com.example.ui.viewmodel.computeHomeStats
import com.example.utils.PermissionHelper
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp-xxhdpi")
class CallWaitingKnownStatsAndPrivacyTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Before
    fun setUp() {
        CallStateManager.clearState()
        val app = ApplicationProvider.getApplicationContext<Application>()
        runBlocking { LyraPreferences(app).setHideSavedContactNumbers(false) }
    }

    @After
    fun tearDown() {
        CallStateManager.clearState()
    }

    @Test
    fun manifestDeclaresDndPolicyPermission_andSettingsIntentTargetsPolicyScreen() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        @Suppress("DEPRECATION")
        val pkgInfo = app.packageManager.getPackageInfo(
            app.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val requested = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue(
            "AndroidManifest must declare ACCESS_NOTIFICATION_POLICY so Android shows Lyra in DND settings",
            requested.contains(Manifest.permission.ACCESS_NOTIFICATION_POLICY)
        )

        val dndIntent = PermissionHelper.createDndSettingsIntent()
        assertEquals(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS, dndIntent.action)
        assertEquals(0, dndIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    @Test
    fun computeHomeStats_countsKnownCallsInCycle_notTotalAddressBookSize() {
        val now = System.currentTimeMillis()
        val largeContactsList = (1..50).map { idx ->
            ContactItemData(
                id = "c_$idx",
                name = "Saved Contact $idx",
                phoneNumber = "+91 98100 %05d".format(idx),
                isDemoData = false
            )
        }
        val logs = listOf(
            // Saved contact call #1
            CallHistoryItemData(
                id = "log_1",
                phoneNumber = "+91 98100 00001",
                contactName = "Saved Contact 1",
                callType = CallTypeEnum.INCOMING,
                timestamp = now - 5_000L,
                durationSeconds = 42L,
                formattedDuration = "42s",
                formattedDate = "Today",
                isDemoData = false,
                isKnownContact = true
            ),
            // Saved contact call #2 (even without explicit isKnownContact flag, matches phonebook)
            CallHistoryItemData(
                id = "log_2",
                phoneNumber = "9810000002",
                contactName = "Saved Contact 2",
                callType = CallTypeEnum.OUTGOING,
                timestamp = now - 4_000L,
                durationSeconds = 80L,
                formattedDuration = "1m 20s",
                formattedDate = "Today",
                isDemoData = false,
                isKnownContact = false
            ),
            // Unsaved caller where CACHED_NAME or fallback label equals formatted number -> MUST count as Unknown
            CallHistoryItemData(
                id = "log_3",
                phoneNumber = "+91 97777 11111",
                contactName = "+91 97777 11111",
                callType = CallTypeEnum.INCOMING,
                timestamp = now - 3_000L,
                durationSeconds = 15L,
                formattedDuration = "15s",
                formattedDate = "Today",
                isDemoData = false,
                isKnownContact = false
            ),
            // Unsaved missed call
            CallHistoryItemData(
                id = "log_4",
                phoneNumber = "+91 96666 22222",
                contactName = "Unknown Caller",
                callType = CallTypeEnum.MISSED,
                timestamp = now - 2_000L,
                durationSeconds = 0L,
                formattedDuration = "0s",
                formattedDate = "Today",
                isDemoData = false,
                isKnownContact = false
            )
        )

        val stats = computeHomeStats(
            callLogs = logs,
            contacts = largeContactsList,
            monthlyAutoResetEnabled = true,
            nowMillis = now
        )
        assertEquals(4, stats.callsToday)
        assertEquals(1, stats.missedCalls)
        assertEquals(2, stats.knownCallers)
        assertEquals(2, stats.unknownCallers)
    }

    @Test
    fun hideSavedContactNumbers_masksSavedNumbersEverywhere_butShowsUnknownNumbers() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        runBlocking { LyraPreferences(app).setHideSavedContactNumbers(true) }
        val viewModel = LyraMainViewModel(app)

        val savedCaller = CallerInfo(
            phoneNumber = "+919811122334",
            formattedNumber = "+91 98111 22334",
            displayName = "Alice",
            isKnown = true
        )
        val unknownCaller = CallerInfo(
            phoneNumber = "+919777766666",
            formattedNumber = "+91 97777 66666",
            displayName = "Unknown Caller",
            isKnown = false
        )

        // 1. IncomingCallScreen: saved caller hides number, unknown shows number
        CallStateManager.onIncomingCall(savedCaller, "SIM 1", isSimulated = true)
        composeTestRule.setContent {
            MyApplicationTheme {
                IncomingCallScreen(
                    viewModel = viewModel,
                    onAcceptCall = {},
                    onDeclineCall = {},
                    onVoicemailCall = {}
                )
            }
        }
        composeTestRule.waitUntil(5_000L) {
            ShadowLooper.idleMainLooper()
            viewModel.hideSavedContactNumbers.value
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("incoming_caller_name").assertTextContains("Alice")
        composeTestRule.onNodeWithTag("incoming_caller_number").assertDoesNotExist()
        composeTestRule.onNodeWithText("+91 98111 22334").assertDoesNotExist()

        // NotificationHelper respects hideSavedContactNumbers
        val savedNotif = NotificationHelper.buildIncomingCallNotification(
            context = app,
            caller = savedCaller,
            useFullScreenIntent = false,
            hideSavedContactNumbers = true
        )
        val savedNotifText = savedNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertFalse(
            "Incoming notification must hide saved contact number",
            savedNotifText.contains("98111")
        )
        val ongoingSavedNotif = NotificationHelper.buildOngoingCallNotification(
            context = app,
            caller = savedCaller,
            callState = CallStateEnum.ACTIVE,
            callStartTimeMs = 0L,
            isMuted = false,
            isSpeakerOn = false,
            hideSavedContactNumbers = true
        )
        val ongoingTitle = ongoingSavedNotif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        assertEquals("Alice", ongoingTitle)

        val unknownNotif = NotificationHelper.buildIncomingCallNotification(
            context = app,
            caller = unknownCaller,
            useFullScreenIntent = false,
            hideSavedContactNumbers = true
        )
        val unknownNotifTitle = unknownNotif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        assertTrue(
            "Unknown caller notification should keep phone number visible",
            unknownNotifTitle.contains("+91 97777 66666") ||
                unknownNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
                    .contains("+91 97777 66666")
        )
    }

    @Test
    fun hideSavedContactNumbers_masksIncomingScreenForUnknownAfterSaved() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        runBlocking { LyraPreferences(app).setHideSavedContactNumbers(true) }
        val viewModel = LyraMainViewModel(app)
        val unknownCaller = CallerInfo(
            phoneNumber = "+919777766666",
            formattedNumber = "+91 97777 66666",
            displayName = "Unknown Caller",
            isKnown = false
        )
        CallStateManager.onIncomingCall(unknownCaller, "SIM 1", isSimulated = true)
        composeTestRule.setContent {
            MyApplicationTheme {
                IncomingCallScreen(
                    viewModel = viewModel,
                    onAcceptCall = {},
                    onDeclineCall = {},
                    onVoicemailCall = {}
                )
            }
        }
        composeTestRule.waitUntil(5_000L) {
            ShadowLooper.idleMainLooper()
            viewModel.hideSavedContactNumbers.value
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("incoming_caller_name").assertTextContains("Unknown Caller")
        composeTestRule.onNodeWithTag("incoming_caller_number").assertIsDisplayed()
        composeTestRule.onNodeWithTag("incoming_caller_number").assertTextContains("+91 97777 66666")
    }

    @Test
    fun hideSavedContactNumbers_masksActiveCallScreen() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        runBlocking { LyraPreferences(app).setHideSavedContactNumbers(true) }
        val viewModel = LyraMainViewModel(app)

        val savedCaller = CallerInfo(
            phoneNumber = "+919811122334",
            formattedNumber = "+91 98111 22334",
            displayName = "Alice",
            isKnown = true
        )
        CallStateManager.onIncomingCall(savedCaller, "SIM 1", isSimulated = true)
        CallStateManager.onCallAnswered()

        composeTestRule.setContent {
            MyApplicationTheme {
                ActiveCallScreen(
                    viewModel = viewModel,
                    onEndCall = {}
                )
            }
        }
        composeTestRule.waitUntil(5_000L) {
            ShadowLooper.idleMainLooper()
            viewModel.hideSavedContactNumbers.value
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("active_call_caller_name").assertTextContains("Alice")
        composeTestRule.onNodeWithTag("active_call_caller_number").assertDoesNotExist()
        composeTestRule.onNodeWithText("+91 98111 22334").assertDoesNotExist()
    }

    @Test
    fun hideSavedContactNumbers_masksTopBanner() {
        val savedCaller = CallerInfo(
            phoneNumber = "+919811122334",
            formattedNumber = "+91 98111 22334",
            displayName = "Alice",
            isKnown = true
        )
        composeTestRule.setContent {
            MyApplicationTheme {
                TopIncomingCallBanner(
                    caller = savedCaller,
                    activeSimLabel = "SIM 1",
                    isSilenced = false,
                    hideSavedContactNumbers = true,
                    onBannerClick = {},
                    onAcceptClick = {},
                    onDeclineClick = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("top_banner_caller_name", useUnmergedTree = true)
            .assertTextContains("Alice")
        composeTestRule.onNodeWithTag("top_banner_caller_subtitle", useUnmergedTree = true)
            .assertTextContains("Tap banner for full screen")
        composeTestRule.onNodeWithText("+91 98111 22334", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun hideSavedContactNumbers_masksConferenceSheet() {
        composeTestRule.setContent {
            MyApplicationTheme {
                ConferenceParticipantsSheet(
                    participants = listOf(
                        CallParticipant("p1", "Alice", "+91 98111 22334", "Active", false),
                        CallParticipant("p2", "Unknown Caller", "+91 97777 66666", "On Hold", true)
                    ),
                    isConferenceMerged = true,
                    hideSavedContactNumbers = true,
                    onDisconnectParticipant = {},
                    onToggleHoldParticipant = { _, _ -> },
                    onDismiss = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Alice").assertIsDisplayed()
        composeTestRule.onNodeWithText("+91 98111 22334", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("+91 97777 66666", substring = true).assertIsDisplayed()
    }

    @Test
    fun settingsScreen_toggleHideSavedNumbers_updatesPreferenceFlow() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        runBlocking { LyraPreferences(app).setHideSavedContactNumbers(true) }
        val viewModel = LyraMainViewModel(app)

        composeTestRule.setContent {
            MyApplicationTheme {
                SettingsScreen(
                    viewModel = viewModel,
                    onBackClick = {},
                    onNavigateToAbout = {},
                    onNavigateToPermissions = {}
                )
            }
        }
        composeTestRule.waitUntil(5_000L) {
            ShadowLooper.idleMainLooper()
            viewModel.hideSavedContactNumbers.value
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_screen")
            .performScrollToNode(hasTestTag("settings_module_header_assistant_privacy"))
        composeTestRule.onNodeWithTag("settings_module_header_assistant_privacy").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_screen")
            .performScrollToNode(hasTestTag("toggle_hide_saved_numbers"))
        composeTestRule.onNodeWithTag("switch_Hide Saved Contact Numbers").assertIsOn()
        composeTestRule.onNodeWithTag("toggle_hide_saved_numbers").performClick()
        composeTestRule.waitUntil(5_000L) {
            ShadowLooper.idleMainLooper()
            !viewModel.hideSavedContactNumbers.value
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("switch_Hide Saved Contact Numbers").assertIsOff()
        assertFalse(viewModel.hideSavedContactNumbers.value)
    }

    @Suppress("DEPRECATION")
    @Test
    fun activeCallAudioButton_togglesSpeakerInOneTapWithoutBluetooth_andOpensPopupWithBluetooth() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = LyraMainViewModel(app)

        CallStateManager.onOutgoingCall(
            caller = CallerInfo(
                phoneNumber = "+919876500001",
                formattedNumber = "+91 98765 00001",
                displayName = "Rohan"
            ),
            simLabel = "SIM 1",
            isSimulated = true
        )
        CallStateManager.onCallAnswered()

        composeTestRule.setContent {
            MyApplicationTheme {
                ActiveCallScreen(
                    viewModel = viewModel,
                    onEndCall = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        assertFalse(CallStateManager.isBluetoothAvailable.value)
        assertFalse(CallStateManager.isSpeakerOn.value)

        // Tap Audio with NO Bluetooth connected -> toggles Speaker ON directly, no dialog
        composeTestRule.onNodeWithTag("call_action_Audio").performClick()
        composeTestRule.waitForIdle()
        assertTrue(CallStateManager.isSpeakerOn.value)
        composeTestRule.onNodeWithTag("audio_route_popup").assertDoesNotExist()

        // Tap again -> toggles Speaker OFF back to Earpiece directly, still no dialog
        composeTestRule.onNodeWithTag("call_action_Audio").performClick()
        composeTestRule.waitForIdle()
        assertFalse(CallStateManager.isSpeakerOn.value)
        composeTestRule.onNodeWithTag("audio_route_popup").assertDoesNotExist()

        // Connect Bluetooth via Telecom audio state -> tapping Audio opens AudioRoutePickerDialog
        CallStateManager.syncAudioState(
            muted = false,
            speakerOn = false,
            route = CallAudioState.ROUTE_EARPIECE,
            supportedRoutes = CallAudioState.ROUTE_EARPIECE or
                CallAudioState.ROUTE_SPEAKER or
                CallAudioState.ROUTE_BLUETOOTH,
            fromTelecom = true
        )
        composeTestRule.waitForIdle()
        assertTrue(CallStateManager.isBluetoothAvailable.value)

        composeTestRule.onNodeWithTag("call_action_Audio").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("audio_route_popup").assertIsDisplayed()
        composeTestRule.onNodeWithTag("audio_route_bluetooth").assertIsDisplayed()
    }

    @Test
    fun callWaitingOverlay_showsSecondIncomingCallerAndSupportsDeclineAndHoldAnswer() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = LyraMainViewModel(app)

        val firstCaller = CallerInfo(
            phoneNumber = "+919811100001",
            formattedNumber = "+91 98111 00001",
            displayName = "First Caller",
            isKnown = true
        )
        val secondCaller = CallerInfo(
            phoneNumber = "+919822200002",
            formattedNumber = "+91 98222 00002",
            displayName = "Second Waiting Caller",
            isKnown = true
        )

        CallStateManager.onIncomingCall(firstCaller, "SIM 1", isSimulated = true)
        CallStateManager.onCallAnswered()

        composeTestRule.setContent {
            MyApplicationTheme {
                ActiveCallScreen(
                    viewModel = viewModel,
                    onEndCall = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Trigger 2nd incoming Call Waiting arrival while active on Call 1
        viewModel.simulateCallWaiting(
            name = secondCaller.displayName,
            number = secondCaller.formattedNumber,
            isKnown = secondCaller.isKnown
        )
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("call_waiting_incoming_overlay").assertIsDisplayed()
        composeTestRule.onNodeWithTag("waiting_caller_name").assertTextContains("Second Waiting Caller")
        composeTestRule.onNodeWithTag("waiting_caller_number").assertTextContains("+91 98222 00002")
        composeTestRule.onNodeWithTag("waiting_active_caller_hint").assertTextContains("First Caller", substring = true)

        // Declining waiting call dismisses overlay while keeping Call 1 active
        composeTestRule.onNodeWithTag("waiting_call_decline_btn").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("call_waiting_incoming_overlay").assertDoesNotExist()
        assertEquals(CallStateEnum.ACTIVE, CallStateManager.callState.value)
        assertEquals("First Caller", CallStateManager.currentCaller.value?.displayName)

        // Trigger waiting call again and Hold & Answer -> switches to Second Waiting Caller and tracks 2 participants
        viewModel.simulateCallWaiting(
            name = secondCaller.displayName,
            number = secondCaller.formattedNumber,
            isKnown = secondCaller.isKnown
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("call_waiting_incoming_overlay").assertIsDisplayed()
        composeTestRule.onNodeWithTag("waiting_call_answer_btn").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("call_waiting_incoming_overlay").assertDoesNotExist()
        assertNull(CallStateManager.waitingCaller.value)
        assertEquals(CallStateEnum.ACTIVE, CallStateManager.callState.value)
        assertEquals("Second Waiting Caller", CallStateManager.currentCaller.value?.displayName)
        assertEquals(2, CallStateManager.conferenceParticipantCount.value)
        assertNotNull(CallStateManager.conferenceParticipants.value.firstOrNull { it.isHolding })
    }

    @Test
    fun incomingDisconnectTransition_doesNotFlashDefaultAjayName() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = LyraMainViewModel(app)
        val unknownCaller = CallerInfo(
            phoneNumber = "+919999988888",
            formattedNumber = "+91 99999 88888",
            displayName = "Unknown Caller",
            isKnown = false
        )

        CallStateManager.onIncomingCall(unknownCaller, "SIM 1", isSimulated = true)
        composeTestRule.setContent {
            MyApplicationTheme {
                IncomingCallScreen(
                    viewModel = viewModel,
                    onAcceptCall = {},
                    onDeclineCall = {},
                    onVoicemailCall = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("incoming_caller_name").assertTextContains("Unknown Caller")

        CallStateManager.clearState()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Ajay").assertDoesNotExist()
        composeTestRule.onNodeWithTag("incoming_caller_name").assertTextContains("Unknown Caller")
    }

    @Test
    fun activeDisconnectTransition_doesNotFlashDefaultAjayNameOrCancelLabel() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = LyraMainViewModel(app)
        val unknownCaller = CallerInfo(
            phoneNumber = "+919999988888",
            formattedNumber = "+91 99999 88888",
            displayName = "Unknown Caller",
            isKnown = false
        )

        CallStateManager.onIncomingCall(unknownCaller, "SIM 1", isSimulated = true)
        CallStateManager.onCallAnswered()
        composeTestRule.setContent {
            MyApplicationTheme {
                ActiveCallScreen(
                    viewModel = viewModel,
                    onEndCall = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("active_call_caller_name").assertTextContains("Unknown Caller")
        composeTestRule.onNodeWithTag("call_action_End Call").assertIsDisplayed()

        CallStateManager.clearState()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Ajay").assertDoesNotExist()
        composeTestRule.onNodeWithTag("call_action_Cancel Call").assertDoesNotExist()
        composeTestRule.onNodeWithTag("active_call_caller_name").assertTextContains("Unknown Caller")
    }
}
