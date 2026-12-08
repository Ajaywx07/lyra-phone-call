package com.example

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.PowerManager
import android.provider.CallLog
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.preferences.LyraPreferences
import com.example.domain.model.CallHistoryItemData
import com.example.domain.model.CallScreenStyle
import com.example.domain.model.CallStateEnum
import com.example.domain.model.CallTypeEnum
import com.example.domain.model.CallerInfo
import com.example.domain.model.ContactItemData
import com.example.service.CallStateManager
import com.example.service.LyraCallService
import com.example.service.NotificationHelper
import com.example.ui.components.ContactProfileSheet
import com.example.ui.components.RecentCallCard
import com.example.ui.components.WhatsAppLogoIcon
import com.example.ui.screens.ContactDetailsScreen
import com.example.ui.screens.IncomingCallScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.viewmodel.LyraMainViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp-xxhdpi")
class IncomingUiLockScreenRecentsAndProfileTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var app: Application

    private val testCaller = CallerInfo(
        phoneNumber = "+919876543210",
        formattedNumber = "+91 98765 43210",
        displayName = "Ananya Verma",
        isKnown = true,
        isPriority = true,
        contactLabel = "VIP"
    )

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        CallStateManager.clearState()
        runBlocking {
            val prefs = LyraPreferences(app)
            prefs.setVoicemailEnabled(true)
            prefs.setCallScreenStyle(CallScreenStyle.LYRA_AI.key)
        }
        Shadows.shadowOf(app).clearNextStartedActivities()
        Shadows.shadowOf(app).clearStartedServices()
    }

    @After
    fun tearDown() {
        CallStateManager.clearState()
        NotificationHelper.cancelAllCallNotifications(app)
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun voicemailButtonRemovedAcrossAllThemes() {
        CallStateManager.onIncomingCall(testCaller, simLabel = "SIM 1", isSimulated = true)
        val vm = LyraMainViewModel(app)

        composeTestRule.setContent {
            MyApplicationTheme {
                IncomingCallScreen(
                    viewModel = vm,
                    onAcceptCall = {},
                    onDeclineCall = {},
                    onVoicemailCall = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        CallScreenStyle.entries.forEach { style ->
            vm.setCallScreenStyle(style)
            composeTestRule.waitUntil(5_000L) {
                ShadowLooper.idleMainLooper()
                vm.callScreenStyle.value == style
            }
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithTag("incoming_call_screen").assertIsDisplayed()
            composeTestRule.onNodeWithTag("voicemail_call_btn").assertDoesNotExist()
            composeTestRule.onNodeWithTag("decline_call_btn").assertIsDisplayed()

            if (style == CallScreenStyle.IPHONE) {
                composeTestRule.onNodeWithTag("accept_call_btn").assertDoesNotExist()
                composeTestRule.onNodeWithTag("iphone_slide_to_answer_bar").assertIsDisplayed()
            } else {
                composeTestRule.onNodeWithTag("accept_call_btn").assertIsDisplayed()
            }
        }
    }

    @Test
    fun settingsAiEngineVoicemailToggle_persistsOnOff() {
        val prefs = LyraPreferences(app)
        val settingsVm = LyraMainViewModel(app)
        composeTestRule.setContent {
            MyApplicationTheme {
                SettingsScreen(
                    viewModel = settingsVm,
                    onBackClick = {},
                    onNavigateToAbout = {},
                    onNavigateToPermissions = {}
                )
            }
        }
        composeTestRule.waitUntil(5_000L) {
            ShadowLooper.idleMainLooper()
            settingsVm.isVoicemailEnabled.value
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("settings_screen")
            .performScrollToNode(hasTestTag("settings_module_header_ai_engine"))
        composeTestRule.onNodeWithTag("settings_module_header_ai_engine").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("settings_screen")
            .performScrollToNode(hasTestTag("toggle_voicemail_enabled"))
        composeTestRule.onNodeWithTag("switch_Lyra AI Voicemail").assertIsOn()
        composeTestRule.onNodeWithTag("toggle_voicemail_enabled").performClick()
        composeTestRule.waitUntil(5_000L) {
            ShadowLooper.idleMainLooper()
            !settingsVm.isVoicemailEnabled.value
        }
        composeTestRule.waitForIdle()

        runBlocking {
            assertFalse(prefs.isVoicemailEnabled.first())
        }
    }

    @Test
    fun iphoneIncomingStyle_fullWidthDeclineCapsule_andSlideToAnswerBar() {
        runBlocking {
            LyraPreferences(app).setCallScreenStyle(CallScreenStyle.IPHONE.key)
        }
        CallStateManager.onIncomingCall(testCaller, simLabel = "SIM 1", isSimulated = true)
        val vm = LyraMainViewModel(app)

        var acceptedCount = 0
        var declinedCount = 0
        composeTestRule.setContent {
            MyApplicationTheme {
                IncomingCallScreen(
                    viewModel = vm,
                    onAcceptCall = { acceptedCount++ },
                    onDeclineCall = { declinedCount++ }
                )
            }
        }
        composeTestRule.waitUntil(5_000L) {
            ShadowLooper.idleMainLooper()
            vm.callScreenStyle.value == CallScreenStyle.IPHONE
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("accept_call_btn").assertDoesNotExist()
        composeTestRule.onNodeWithTag("voicemail_call_btn").assertDoesNotExist()
        composeTestRule.onNodeWithTag("iphone_slide_to_answer_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("iphone_slide_thumb", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("iphone_slide_phone_icon", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("iphone_slide_label", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("decline_call_btn").assertIsDisplayed()

        val barBounds = composeTestRule.onNodeWithTag("iphone_slide_to_answer_bar").getBoundsInRoot()
        val declineBounds = composeTestRule.onNodeWithTag("decline_call_btn").getBoundsInRoot()
        val declineWidth = (declineBounds.right - declineBounds.left).value
        val barWidth = (barBounds.right - barBounds.left).value
        assertTrue(
            "iPhone decline capsule ($declineWidth) should match full action bar width ($barWidth)",
            kotlin.math.abs(declineWidth - barWidth) <= 8f
        )

        // Advance pulse animation cycles smoothly
        composeTestRule.mainClock.advanceTimeBy(480L)
        ShadowLooper.idleMainLooper()
        composeTestRule.onNodeWithTag("iphone_slide_phone_icon", useUnmergedTree = true).assertIsDisplayed()

        // Dragging slide thumb across bar accepts the call (coordinates in performTouchInput are pixels)
        val barWidthPx = composeTestRule.onNodeWithTag("iphone_slide_to_answer_bar")
            .fetchSemanticsNode()
            .size
            .width
            .toFloat()
        composeTestRule.onNodeWithTag("iphone_slide_thumb", useUnmergedTree = true).performTouchInput {
            swipeRight(
                startX = centerX,
                endX = centerX + barWidthPx * 0.92f,
                durationMillis = 260L
            )
        }
        composeTestRule.waitForIdle()
        assertEquals(1, acceptedCount)
        assertEquals(CallStateEnum.ACTIVE, CallStateManager.callState.value)

        // Reset to incoming ringing and single-tap Decline capsule
        CallStateManager.clearState()
        CallStateManager.onIncomingCall(testCaller, simLabel = "SIM 2", isSimulated = true)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("decline_call_btn").performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, declinedCount)
        assertTrue(
            CallStateManager.callState.value == CallStateEnum.DISCONNECTED ||
                CallStateManager.callState.value == CallStateEnum.IDLE
        )
    }

    @Test
    fun lockScreenStability_manifestConfigChanges_lifecycleAndScreenOnRecovery() {
        @Suppress("DEPRECATION")
        val actInfo = app.packageManager.getActivityInfo(
            ComponentName(app, CallActivity::class.java),
            PackageManager.GET_META_DATA
        )
        assertTrue((actInfo.configChanges and ActivityInfo.CONFIG_ORIENTATION) != 0)
        assertTrue((actInfo.configChanges and ActivityInfo.CONFIG_SCREEN_SIZE) != 0)
        assertTrue((actInfo.configChanges and ActivityInfo.CONFIG_UI_MODE) != 0)

        val km = app.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        Shadows.shadowOf(km).setKeyguardLocked(true)
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        @Suppress("DEPRECATION")
        Shadows.shadowOf(pm).setIsInteractive(true)
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        // Async unknown caller lookup re-dispatch while UI flag is true must preserve fullScreenIntent on locked device
        val unknownCaller = CallerInfo(
            phoneNumber = "+919900112233",
            formattedNumber = "+91 99001 12233",
            displayName = "Unknown Caller",
            isKnown = false
        )
        CallStateManager.onIncomingCall(unknownCaller, simLabel = "SIM 1")
        CallStateManager.setFullScreenIncomingUiVisible(true)
        NotificationHelper.dispatchIncomingCall(
            context = app,
            caller = unknownCaller,
            fullscreenPreferenceEnabled = true,
            incomingScreenEnabled = true,
            backgroundCallingEnabled = true
        )
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val posted = Shadows.shadowOf(nm).getNotification(NotificationHelper.NOTIFICATION_ID_INCOMING)
        assertNotNull(posted?.fullScreenIntent)

        // Pulling phone out of pocket: CallActivity was stopped during screen-off, then ACTION_SCREEN_ON arrives while locked
        CallStateManager.setFullScreenIncomingUiVisible(false)
        Shadows.shadowOf(app).clearNextStartedActivities()
        val serviceController = Robolectric.buildService(LyraCallService::class.java).create()
        val service = serviceController.get()
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        ShadowLooper.idleMainLooper()
        Thread.sleep(80L)
        ShadowLooper.idleMainLooper()

        val relaunched = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Waking locked phone during ringing must recover CallActivity", relaunched)
        assertEquals(CallActivity::class.java.name, relaunched?.component?.className)
        service.onDestroy()
    }

    @Test
    fun recentsMinimalUniformCapsules_hideDurationAndSim() {
        val items = listOf(
            CallHistoryItemData(id = "i1", phoneNumber = "+91111", contactName = "Aarav", callType = CallTypeEnum.INCOMING, timestamp = 100L, durationSeconds = 125L, formattedDuration = "2m 05s", formattedDate = "Yesterday", simLabel = "SIM 1"),
            CallHistoryItemData(id = "o1", phoneNumber = "+91222", contactName = "Bhavna", callType = CallTypeEnum.OUTGOING, timestamp = 200L, durationSeconds = 45L, formattedDuration = "45s", formattedDate = "Today", simLabel = "SIM 2"),
            CallHistoryItemData(id = "m1", phoneNumber = "+91333", contactName = "Chetan", callType = CallTypeEnum.MISSED, timestamp = 300L, durationSeconds = 0L, formattedDuration = "", formattedDate = "Just now", simLabel = "SIM 1"),
            CallHistoryItemData(id = "r1", phoneNumber = "+91444", contactName = "Devika", callType = CallTypeEnum.REJECTED, timestamp = 400L, durationSeconds = 0L, formattedDuration = "", formattedDate = "10:15 AM", simLabel = "SIM 2")
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                Column {
                    items.forEach { entry ->
                        RecentCallCard(
                            item = entry,
                            onCallClick = {},
                            onItemClick = {},
                            onLongClick = {}
                        )
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("recent_status_i1", useUnmergedTree = true).assertTextContains("Incoming")
        composeTestRule.onNodeWithTag("recent_status_o1", useUnmergedTree = true).assertTextContains("Outgoing")
        composeTestRule.onNodeWithTag("recent_status_m1", useUnmergedTree = true).assertTextContains("Missed")
        composeTestRule.onNodeWithTag("recent_status_r1", useUnmergedTree = true).assertTextContains("Rejected")

        composeTestRule.onNodeWithText("2m 05s", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("45s", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithTag("recent_sim_badge_i1", useUnmergedTree = true).assertDoesNotExist()
        composeTestRule.onNodeWithTag("recent_sim_badge_o1", useUnmergedTree = true).assertDoesNotExist()

        val incomingPill = composeTestRule.onNodeWithTag("recent_status_i1", useUnmergedTree = true).getBoundsInRoot()
        val missedPill = composeTestRule.onNodeWithTag("recent_status_m1", useUnmergedTree = true).getBoundsInRoot()
        assertEquals(
            (incomingPill.bottom - incomingPill.top).value,
            (missedPill.bottom - missedPill.top).value,
            1.5f
        )
    }

    @Test
    fun recentsLiveRefresh_updatesCallLogOnContentObserverNotification() = runBlocking {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_CALL_LOG)
        val callCount = AtomicInteger(1)

        val fakeCallLogProvider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?
            ): Cursor {
                val cursor = MatrixCursor(
                    arrayOf(
                        CallLog.Calls._ID,
                        CallLog.Calls.NUMBER,
                        CallLog.Calls.CACHED_NAME,
                        CallLog.Calls.TYPE,
                        CallLog.Calls.DATE,
                        CallLog.Calls.DURATION,
                        CallLog.Calls.PHONE_ACCOUNT_ID
                    )
                )
                val total = callCount.get()
                cursor.addRow(arrayOf("call_1", "+919000011111", "First Caller", CallLog.Calls.INCOMING_TYPE, 10_000L, 30L, "sim1"))
                if (total >= 2) {
                    cursor.addRow(arrayOf("call_2", "+919000022222", "Live New Caller", CallLog.Calls.OUTGOING_TYPE, 20_000L, 12L, "sim1"))
                }
                return cursor
            }

            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        }
        ShadowContentResolver.registerProviderInternal(CallLog.AUTHORITY, fakeCallLogProvider)

        val vm = LyraMainViewModel(app)
        var attempts = 0
        while (vm.callLog.value.none { it.id == "call_1" } && attempts < 40) {
            ShadowLooper.idleMainLooper(50L, TimeUnit.MILLISECONDS)
            Thread.sleep(25L)
            attempts++
        }
        assertTrue(
            "Initial CallLog should load call_1, actual=${vm.callLog.value.map { it.id }}",
            vm.callLog.value.any { it.id == "call_1" }
        )

        // Simulate new real-time CallLog insert notification without manually reloading
        callCount.set(2)
        app.contentResolver.notifyChange(CallLog.Calls.CONTENT_URI, null)
        var refreshAttempts = 0
        while (vm.callLog.value.none { it.id == "call_2" } && refreshAttempts < 50) {
            ShadowLooper.idleMainLooper(50L, TimeUnit.MILLISECONDS)
            Thread.sleep(25L)
            refreshAttempts++
        }

        assertTrue(
            "Recents ViewModel list should live-refresh when CallLog ContentObserver notifies, actual=${vm.callLog.value.map { it.id }}",
            vm.callLog.value.any { it.id == "call_2" }
        )
    }

    @Test
    fun profileViews_renderCustomWhatsAppLogoIcon() {
        assertNotEquals(Icons.AutoMirrored.Filled.Chat, WhatsAppLogoIcon)
        assertEquals("WhatsAppLogo", WhatsAppLogoIcon.name)

        val sampleContact = ContactItemData(
            id = "c_wa",
            name = "Priya Nair",
            phoneNumber = "+919123456789",
            label = "Friend"
        )
        val vm = LyraMainViewModel(app).apply { selectContact(sampleContact) }
        var showDetails by mutableStateOf(false)

        composeTestRule.setContent {
            MyApplicationTheme {
                if (!showDetails) {
                    ContactProfileSheet(
                        name = sampleContact.name,
                        phoneNumber = sampleContact.phoneNumber,
                        photoUri = null,
                        isOwner = false,
                        isPriority = false,
                        label = sampleContact.label,
                        onDismiss = {},
                        onCallClick = {},
                        onSmsClick = {},
                        onQuickAutoSmsClick = {},
                        onAddNoteClick = {},
                        onEditClick = {},
                        onTogglePriorityClick = {},
                        onOpenFullProfileClick = {}
                    )
                } else {
                    ContactDetailsScreen(
                        viewModel = vm,
                        onBackClick = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("profile_sheet_whatsapp_btn").assertIsDisplayed()

        showDetails = true
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("contact_whatsapp_btn").assertIsDisplayed()
    }
}
