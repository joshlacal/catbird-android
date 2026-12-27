package blue.catbird.feature.settings

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import blue.catbird.data.repository.ChatNotificationPrefs
import blue.catbird.data.repository.NotificationPref
import blue.catbird.feature.settings.prefs.FollowingFeedPrefsScreen
import blue.catbird.feature.settings.prefs.FollowingFeedPrefsUiState
import blue.catbird.feature.settings.prefs.FollowingFeedPrefsViewModel
import blue.catbird.feature.settings.prefs.ThreadPrefsScreen
import blue.catbird.feature.settings.prefs.ThreadPrefsUiState
import blue.catbird.feature.settings.prefs.ThreadPrefsViewModel
import blue.catbird.feature.settings.privacy.PrivacySecurityScreen
import blue.catbird.feature.settings.privacy.PrivacySecurityUiState
import blue.catbird.feature.settings.privacy.PrivacySecurityViewModel
import blue.catbird.util.embed.EmbedPlayerSource
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    application = android.app.Application::class,
    sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE],
    qualifiers = "w412dp-h915dp-xxhdpi",
)
class SettingsSwitchRowAccessibilityTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val hasSwitchRole =
        SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

    private fun assertVerticalGutterAtLeast8dp(
        aboveText: String,
        belowText: String,
    ) {
        val above = composeRule.onNodeWithText(aboveText).fetchSemanticsNode()
        val below = composeRule.onNodeWithText(belowText).fetchSemanticsNode()
        val gapPx = below.touchBoundsInRoot.top - above.touchBoundsInRoot.bottom
        val minGapPx = with(above.layoutInfo.density) { 8.dp.roundToPx() }
        assertTrue(
            "Expected >= ${minGapPx}px (8dp) gutter between '$aboveText' and '$belowText', found ${gapPx}px",
            gapPx >= minGapPx,
        )
    }

    @Test
    fun `SettingsSwitchRow exposes single whole-row switch role, 48dp target, and loading and disabled guards`() {
        var enabledChecked by mutableStateOf(false)
        var disabledChecked by mutableStateOf(false)
        var loadingChecked by mutableStateOf(false)

        composeRule.setContent {
            MaterialTheme {
                Column {
                    SettingsSwitchRow(
                        title = "Primary toggle",
                        description = "Toggles across the full row",
                        checked = enabledChecked,
                        onCheckedChange = { enabledChecked = it },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    SettingsSwitchRow(
                        title = "Disabled toggle",
                        checked = disabledChecked,
                        enabled = false,
                        onCheckedChange = { disabledChecked = it },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    SettingsSwitchRow(
                        title = "Loading toggle",
                        checked = loadingChecked,
                        isLoading = true,
                        onCheckedChange = { loadingChecked = it },
                    )
                }
            }
        }

        // Exactly 3 toggleable nodes total (zero duplicate inner Switch children)
        assertEquals(3, composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)

        val primary = composeRule.onNodeWithText("Primary toggle")
        primary
            .assert(hasSwitchRole)
            .assertIsEnabled()
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        primary.assertIsOn()
        assertTrue(enabledChecked)

        val disabled = composeRule.onNodeWithText("Disabled toggle")
        disabled.assert(hasSwitchRole).assertIsNotEnabled().assertIsOff()

        val loading = composeRule.onNodeWithText("Loading toggle")
        loading.assert(hasSwitchRole).assertIsNotEnabled().assertIsOff()

        assertVerticalGutterAtLeast8dp("Primary toggle", "Disabled toggle")
        assertVerticalGutterAtLeast8dp("Disabled toggle", "Loading toggle")
    }

    @Test
    fun `BetaFeaturesScreen binds whole-row toggleable switch`() {
        val state = MutableStateFlow(BetaFeaturesUiState(enabled = false))
        val vm = mockk<BetaFeaturesViewModel>(relaxed = true)
        every { vm.uiState } returns state
        every { vm.setBetaEnabled(any()) } answers { state.value = state.value.copy(enabled = firstArg()) }

        composeRule.setContent {
            MaterialTheme { BetaFeaturesScreen(onBack = {}, viewModel = vm) }
        }

        assertEquals(1, composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
        val row = composeRule.onNodeWithText("Enable beta features")
        row
            .assert(hasSwitchRole)
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        row.assertIsOn()
        verify { vm.setBetaEnabled(true) }
    }

    @Test
    fun `ExternalMediaSettingsScreen binds whole-row toggleable switches with 8dp gutters`() {
        val state =
            MutableStateFlow(
                listOf(
                    ExternalMediaSettingsViewModel.Row(EmbedPlayerSource.YOUTUBE, enabled = false),
                    ExternalMediaSettingsViewModel.Row(EmbedPlayerSource.TWITCH, enabled = true),
                ),
            )
        val vm = mockk<ExternalMediaSettingsViewModel>(relaxed = true)
        every { vm.uiState } returns state
        every { vm.setEnabled(any(), any()) } answers {
            val source = firstArg<EmbedPlayerSource>()
            val enabled = secondArg<Boolean>()
            state.value = state.value.map { if (it.source == source) it.copy(enabled = enabled) else it }
        }

        composeRule.setContent {
            MaterialTheme { ExternalMediaSettingsScreen(onBack = {}, viewModel = vm) }
        }

        assertEquals(2, composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
        val yt = composeRule.onNodeWithText("YouTube")
        yt
            .assert(hasSwitchRole)
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        yt.assertIsOn()
        composeRule
            .onNodeWithText("Twitch")
            .assert(hasSwitchRole)
            .assertIsOn()
            .assertHeightIsAtLeast(48.dp)
        assertVerticalGutterAtLeast8dp("YouTube", "Twitch")
    }

    @Test
    fun `FollowingFeedPrefsScreen binds whole-row toggleable switches with 8dp gutters`() {
        val state = MutableStateFlow(FollowingFeedPrefsUiState(showReplies = true, hideRepliesByLikeCount = 5L, showReposts = false))
        val vm = mockk<FollowingFeedPrefsViewModel>(relaxed = true)
        every { vm.uiState } returns state
        every { vm.toastEvents } returns MutableSharedFlow()
        every { vm.setShowReplies(any()) } answers { state.value = state.value.copy(showReplies = firstArg()) }
        every { vm.setHideRepliesByUnfollowed(any()) } answers { state.value = state.value.copy(hideRepliesByUnfollowed = firstArg()) }
        every { vm.setHideRepliesByLikeCount(any()) } answers { state.value = state.value.copy(hideRepliesByLikeCount = firstArg()) }
        every { vm.setShowReposts(any()) } answers { state.value = state.value.copy(showReposts = firstArg()) }
        every { vm.setShowQuotePosts(any()) } answers { state.value = state.value.copy(showQuotePosts = firstArg()) }

        composeRule.setContent { MaterialTheme { FollowingFeedPrefsScreen(onBack = {}, viewModel = vm) } }

        assertEquals(4, composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
        composeRule
            .onNodeWithText("Followed users only")
            .assert(hasSwitchRole)
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithText("Followed users only").assertIsOn()
        composeRule.onNodeWithText("10+").performClick()
        assertEquals(10L, state.value.hideRepliesByLikeCount)

        composeRule
            .onNodeWithText("Show replies")
            .assert(hasSwitchRole)
            .assertIsOn()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithText("Show replies").assertIsOff()
        assertEquals(3, composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
        assertEquals(10L, state.value.hideRepliesByLikeCount)
        assertEquals(true, state.value.hideRepliesByUnfollowed)

        composeRule
            .onNodeWithText("Show reposts")
            .assert(hasSwitchRole)
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithText("Show reposts").assertIsOn()
        composeRule
            .onNodeWithText("Show quote posts")
            .assert(hasSwitchRole)
            .assertIsOn()
            .assertHeightIsAtLeast(48.dp)
        assertVerticalGutterAtLeast8dp("Show replies", "Show reposts")
        assertVerticalGutterAtLeast8dp("Show reposts", "Show quote posts")
    }

    @Test
    fun `ThreadPrefsScreen binds whole-row toggleable switch`() {
        val state = MutableStateFlow(ThreadPrefsUiState(treeView = false))
        val vm = mockk<ThreadPrefsViewModel>(relaxed = true)
        every { vm.uiState } returns state
        every { vm.toastEvents } returns MutableSharedFlow()
        every { vm.setTreeView(any()) } answers { state.value = state.value.copy(treeView = firstArg()) }

        composeRule.setContent {
            MaterialTheme { ThreadPrefsScreen(onBack = {}, viewModel = vm) }
        }

        assertEquals(1, composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
        val row = composeRule.onNodeWithText("Tree view")
        row
            .assert(hasSwitchRole)
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        row.assertIsOn()
    }

    @Test
    fun `AutomationLabelScreen binds whole-row toggleable switch and disables while pending`() {
        val state = MutableStateFlow(AutomationLabelUiState(isBotLabeled = false, isPending = false))
        val vm = mockk<AutomationLabelViewModel>(relaxed = true)
        every { vm.uiState } returns state
        every { vm.toastEvents } returns MutableSharedFlow()
        every { vm.toggleBotLabel() } answers { state.value = state.value.copy(isBotLabeled = !state.value.isBotLabeled) }

        composeRule.setContent {
            MaterialTheme { AutomationLabelScreen(onBack = {}, viewModel = vm) }
        }

        assertEquals(1, composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
        val row = composeRule.onNodeWithText("Show automation label")
        row
            .assert(hasSwitchRole)
            .assertIsOff()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        row.assertIsOn()

        state.value = state.value.copy(isPending = true)
        composeRule.waitForIdle()
        row.assertIsNotEnabled()
    }

    @Test
    fun `ChatSettingsScreen binds whole-row toggleable switches with 8dp gutter`() {
        val state =
            MutableStateFlow(
                ChatSettingsUiState(
                    isLoading = false,
                    notificationPrefs =
                        ChatNotificationPrefs(
                            newMessagesPush = true,
                            newMessagesList = true,
                            requestsPush = false,
                            requestsList = true,
                        ),
                ),
            )
        val vm = mockk<ChatSettingsViewModel>(relaxed = true)
        every { vm.uiState } returns state
        every { vm.updateNotificationPrefs(any()) } answers {
            state.value = state.value.copy(notificationPrefs = firstArg())
        }

        composeRule.setContent {
            MaterialTheme { ChatSettingsScreen(onBack = {}, viewModel = vm) }
        }

        assertEquals(2, composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
        val messagesRow = composeRule.onNodeWithText("New messages (push notifications)")
        val requestsRow = composeRule.onNodeWithText("New requests (push notifications)")
        messagesRow
            .assert(hasSwitchRole)
            .assertIsOn()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        messagesRow.assertIsOff()
        requestsRow
            .assert(hasSwitchRole)
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        requestsRow.assertIsOn()
        assertVerticalGutterAtLeast8dp("New messages (push notifications)", "New requests (push notifications)")
    }

    @Test
    fun `ActivityNotificationSettingsScreen binds whole-row toggleable switches with 8dp gutter`() {
        val state =
            MutableStateFlow(
                ActivityNotificationSettingsUiState(
                    isLoading = false,
                    subscribedPostPref = NotificationPref(push = true, list = false),
                ),
            )
        val vm = mockk<ActivityNotificationSettingsViewModel>(relaxed = true)
        every { vm.uiState } returns state
        every { vm.updateSubscribedPostPref(any()) } answers {
            state.value = state.value.copy(subscribedPostPref = firstArg())
        }

        composeRule.setContent {
            MaterialTheme { ActivityNotificationSettingsScreen(onBack = {}, viewModel = vm) }
        }

        assertEquals(2, composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
        val pushRow = composeRule.onNodeWithText("Push notifications")
        val inAppRow = composeRule.onNodeWithText("In-app notifications")
        pushRow
            .assert(hasSwitchRole)
            .assertIsOn()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        pushRow.assertIsOff()
        inAppRow
            .assert(hasSwitchRole)
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        inAppRow.assertIsOn()
        assertVerticalGutterAtLeast8dp("Push notifications", "In-app notifications")
    }

    @Test
    fun `ModerationHomeScreen binds whole-row toggleable switch for adult content`() {
        val state = MutableStateFlow(ModerationHomeUiState(isLoading = false, adultContentEnabled = false))
        val vm = mockk<ModerationHomeViewModel>(relaxed = true)
        every { vm.uiState } returns state
        every { vm.setAdultContentEnabled(any()) } answers {
            state.value = state.value.copy(adultContentEnabled = firstArg())
        }

        composeRule.setContent {
            MaterialTheme {
                ModerationHomeScreen(
                    onNavigateBack = {},
                    onNavigateToModerationInbox = {},
                    moderationInboxTitle = { "Moderation inbox" },
                    viewModel = vm,
                )
            }
        }

        assertEquals(1, composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
        val row = composeRule.onNodeWithText("Enable adult content")
        row
            .performScrollTo()
            .assert(hasSwitchRole)
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        row.assertIsOn()
        verify { vm.setAdultContentEnabled(true) }
    }

    @Test
    fun `PrivacySecurityScreen binds whole-row toggleable switches for 2FA and logged-out visibility`() {
        val state = MutableStateFlow(PrivacySecurityUiState(emailAuthFactor = false, pwiOptOut = false, pwiPending = false))
        val vm = mockk<PrivacySecurityViewModel>(relaxed = true)
        every { vm.uiState } returns state
        every { vm.toastEvents } returns MutableSharedFlow()
        every { vm.toggle2FA(any()) } answers { state.value = state.value.copy(emailAuthFactor = firstArg()) }
        every { vm.togglePwiOptOut() } answers { state.value = state.value.copy(pwiOptOut = !state.value.pwiOptOut) }

        composeRule.setContent {
            MaterialTheme {
                PrivacySecurityScreen(
                    onBack = {},
                    onNavigateToActivityPrivacy = {},
                    viewModel = vm,
                )
            }
        }

        val email2fa = composeRule.onNodeWithText("Email 2FA")
        email2fa
            .assert(hasSwitchRole)
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        email2fa.assertIsOn()

        val loggedOut = composeRule.onNodeWithText("Logged-out visibility")
        loggedOut
            .performScrollTo()
            .assert(hasSwitchRole)
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        loggedOut.assertIsOn()
        assertVerticalGutterAtLeast8dp("Allow others to be notified of your posts", "Logged-out visibility")
    }

    @Test
    fun `EncryptedChatOptInCard binds whole-row toggleable switch`() {
        var enabled by mutableStateOf(false)

        composeRule.setContent {
            MaterialTheme {
                EncryptedChatOptInCard(
                    mlsEnabled = enabled,
                    cardShape = RoundedCornerShape(24.dp),
                    onSetMlsOptIn = { enabled = it },
                )
            }
        }

        assertEquals(1, composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
        val row = composeRule.onNodeWithText("Encrypted Chat")
        row
            .assert(hasSwitchRole)
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        row.assertIsOn()
        assertTrue(enabled)
    }

    @Test
    fun `PrivacySecurityScreen at 320dp and 2x font scale keeps Email 2FA confirmation word unbroken`() {
        val state = MutableStateFlow(PrivacySecurityUiState(emailAuthFactor = false, pwiOptOut = false, pwiPending = false))
        val vm = mockk<PrivacySecurityViewModel>(relaxed = true)
        every { vm.uiState } returns state
        every { vm.toastEvents } returns MutableSharedFlow()
        every { vm.toggle2FA(any()) } answers { state.value = state.value.copy(emailAuthFactor = firstArg()) }

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                MaterialTheme {
                    Box(modifier = Modifier.width(320.dp)) {
                        PrivacySecurityScreen(
                            onBack = {},
                            onNavigateToActivityPrivacy = {},
                            viewModel = vm,
                        )
                    }
                }
            }
        }

        val emailRow = composeRule.onNodeWithText("Email 2FA")
        emailRow.assert(hasSwitchRole).assertIsOff().assertHeightIsAtLeast(48.dp)
        val descNode =
            composeRule.onNodeWithText(
                "confirmation",
                substring = true,
                useUnmergedTree = true,
            )
        val layouts = mutableListOf<TextLayoutResult>()
        descNode
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layouts)
        val descLayout = layouts.first()
        val descText = descLayout.layoutInput.text.text
        val wordStart = descText.indexOf("confirmation")
        val wordEnd = wordStart + "confirmation".length - 1
        assertEquals(
            "At 320dp/2x, 'confirmation' must not split across lines ('confirmati/on')",
            descLayout.getLineForOffset(wordStart),
            descLayout.getLineForOffset(wordEnd),
        )
        emailRow.performClick()
        emailRow.assertIsOn()
    }
}
