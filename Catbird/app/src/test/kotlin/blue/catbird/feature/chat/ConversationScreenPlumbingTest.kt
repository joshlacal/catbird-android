package blue.catbird.feature.chat

import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import blue.catbird.data.settings.LockScope
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.chat.components.ConversationBiometricLockGate
import blue.catbird.feature.chat.components.ConversationLifecycleDraftEffect
import blue.catbird.feature.chat.components.ConversationLoadingViewport
import blue.catbird.feature.chat.components.IncomingMessageFeedbackEffect
import blue.catbird.feature.chat.components.MessageHighlightState
import blue.catbird.feature.chat.components.ReverseListPaginationEffect
import blue.catbird.feature.chat.components.SharedChatComposer
import blue.catbird.feature.chat.components.SharedMessageInputBar
import blue.catbird.feature.chat.components.rememberMessageHighlightState
import blue.catbird.security.BiometricAuthManager
import blue.catbird.security.LocalBiometricAuthManager
import blue.catbird.ui.components.HapticFeedbackController
import blue.catbird.ui.components.MentionSuggestion
import blue.catbird.ui.components.MentionSuggestionsState
import blue.catbird.ui.components.MentionToken
import blue.catbird.ui.delight.BirdSound
import blue.catbird.ui.delight.CatbirdFeedback
import blue.catbird.ui.delight.FeedbackMoment
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ConversationScreenPlumbingTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private data class FakeMessage(
        val id: String,
        val timestampMs: Long,
        val alertable: Boolean = true,
    )

    private class RecordingFeedback :
        CatbirdFeedback(
            birdVoice = null,
            isHapticsEnabled = { false },
            hapticPerformer = { _, _, _ -> },
            purrPerformer = { _, _ -> },
        ) {
        val playedMoments = mutableListOf<FeedbackMoment>()

        override fun play(
            moment: FeedbackMoment,
            view: View?,
            hapticHelper: HapticFeedbackController?,
            preferredPeep: BirdSound?,
        ): BirdSound? {
            playedMoments.add(moment)
            return moment.sound
        }
    }

    private class FakeLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)

        override val lifecycle: Lifecycle
            get() = registry
    }

    @Test
    fun incomingFeedback_seedsWithoutFalseChimeThenPlaysOnNewIncomingMessage() {
        val feedback = RecordingFeedback()
        var isLoading by mutableStateOf(true)
        var messages by mutableStateOf(emptyList<FakeMessage>())

        composeRule.setContent {
            IncomingMessageFeedbackEffect(
                conversationId = "convo-1",
                messages = messages,
                isLoading = isLoading,
                messageId = { it.id },
                messageTimestampMs = { it.timestampMs },
                isIncomingAlertable = { it.alertable },
                feedback = feedback,
            )
        }

        // Initial load finishes with existing messages: must seed without playing a chime.
        composeRule.runOnIdle {
            messages =
                listOf(
                    FakeMessage("m1", 1_000L),
                    FakeMessage("m2", 2_000L),
                )
            isLoading = false
        }
        composeRule.waitForIdle()
        assertEquals(emptyList<FeedbackMoment>(), feedback.playedMoments)

        // Backfilled older message and non-alertable (own/system) message must not chime.
        composeRule.runOnIdle {
            messages =
                listOf(
                    FakeMessage("m0", 500L, alertable = true),
                    FakeMessage("m1", 1_000L),
                    FakeMessage("m2", 2_000L),
                    FakeMessage("m3", 3_000L, alertable = false),
                )
        }
        composeRule.waitForIdle()
        assertEquals(emptyList<FeedbackMoment>(), feedback.playedMoments)

        // Newly arrived alertable message at or after latest seen timestamp must chime once.
        composeRule.runOnIdle {
            messages = messages + FakeMessage("m4", 3_500L, alertable = true)
        }
        composeRule.waitForIdle()
        assertEquals(listOf(FeedbackMoment.MESSAGE_RECEIVED), feedback.playedMoments)
    }

    @Test
    fun lifecycleDraftEffect_invokesResumePauseAndDisposeWithLazyDraftRead() {
        val owner = FakeLifecycleOwner()
        var active by mutableStateOf(true)
        var currentDraft = "initial draft"
        var draftReadCount = 0
        var resumeCount = 0
        val backgroundedDrafts = mutableListOf<String>()

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                if (active) {
                    ConversationLifecycleDraftEffect(
                        onResume = { resumeCount++ },
                        onBackground = { backgroundedDrafts.add(it) },
                        getDraft = {
                            draftReadCount++
                            currentDraft
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Composition alone must never read getDraft().
        assertEquals(0, draftReadCount)
        assertEquals(0, resumeCount)
        assertEquals(emptyList<String>(), backgroundedDrafts)

        // ON_RESUME invokes onResume without reading draft.
        composeRule.runOnIdle {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        assertEquals(1, resumeCount)
        assertEquals(0, draftReadCount)

        // Updating draft then pausing persists the latest draft lazily.
        currentDraft = "paused draft"
        composeRule.runOnIdle {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        }
        assertEquals(1, draftReadCount)
        assertEquals(listOf("paused draft"), backgroundedDrafts)

        // Disposing persists the updated draft and removes the observer.
        currentDraft = "disposed draft"
        composeRule.runOnIdle {
            active = false
        }
        composeRule.waitForIdle()
        assertEquals(2, draftReadCount)
        assertEquals(listOf("paused draft", "disposed draft"), backgroundedDrafts)

        // Further lifecycle events after dispose must not invoke callbacks.
        composeRule.runOnIdle {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        }
        assertEquals(1, resumeCount)
        assertEquals(2, draftReadCount)
    }

    @Test
    fun reverseListPaginationEffect_triggersAtTotalMinusFiveThreshold() {
        val listState = LazyListState()
        var loadOlderCount = 0
        val totalItems = 30

        composeRule.setContent {
            ReverseListPaginationEffect(
                listState = listState,
                onLoadOlder = { loadOlderCount++ },
            )
            Box(modifier = Modifier.height(200.dp).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    reverseLayout = true,
                ) {
                    items(totalItems) { index ->
                        Text(
                            text = "Item $index",
                            modifier = Modifier.height(50.dp).fillMaxWidth(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Initially showing indices 0..3 of 30 (< 25): should not trigger pagination.
        assertEquals(0, loadOlderCount)

        // Scroll partway (last visible ~13, still < 25): should not trigger pagination.
        composeRule.runOnIdle {
            runBlocking { listState.scrollToItem(10) }
        }
        composeRule.waitForIdle()
        assertEquals(0, loadOlderCount)

        // Scroll so last visible item reaches >= total - 5 (25): must trigger once.
        composeRule.runOnIdle {
            runBlocking { listState.scrollToItem(24) }
        }
        composeRule.waitForIdle()
        assertEquals(1, loadOlderCount)

        // Scrolling further while staying >= total - 5 must not re-trigger due to distinctUntilChanged.
        composeRule.runOnIdle {
            runBlocking { listState.scrollToItem(26) }
        }
        composeRule.waitForIdle()
        assertEquals(1, loadOlderCount)
    }

    @Test
    fun messageHighlightState_autoClearsAfter1500MsAndRestartsTimerOnSecondHighlight() {
        val listState = LazyListState()
        val messages =
            listOf(
                FakeMessage("m1", 1_000L),
                FakeMessage("m2", 2_000L),
                FakeMessage("m3", 3_000L),
            )
        lateinit var highlightState: MessageHighlightState
        lateinit var scope: CoroutineScope

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            highlightState = rememberMessageHighlightState()
            scope = rememberCoroutineScope()
            Box(modifier = Modifier.height(200.dp).fillMaxWidth()) {
                LazyColumn(state = listState, reverseLayout = true) {
                    items(messages.size) { index ->
                        Text(
                            text = messages[index].id,
                            modifier = Modifier.height(50.dp).fillMaxWidth(),
                        )
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        // Null, empty, or missing targetId must be a no-op.
        composeRule.runOnUiThread {
            highlightState.highlightAndScrollTo(null, messages, { it.id }, listState, scope)
            highlightState.highlightAndScrollTo("", messages, { it.id }, listState, scope)
            highlightState.highlightAndScrollTo("missing", messages, { it.id }, listState, scope)
        }
        composeRule.mainClock.advanceTimeByFrame()
        assertNull(highlightState.highlightedMessageId)

        // Highlight first message; remains highlighted before 1500 ms.
        composeRule.runOnUiThread {
            highlightState.highlightAndScrollTo("m1", messages, { it.id }, listState, scope)
        }
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals("m1", highlightState.highlightedMessageId)

        composeRule.mainClock.advanceTimeBy(1_000L)
        assertEquals("m1", highlightState.highlightedMessageId)

        // Tapping a second quoted parent within 1500 ms restarts the full 1500 ms timer.
        composeRule.runOnUiThread {
            highlightState.highlightAndScrollTo("m2", messages, { it.id }, listState, scope)
        }
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals("m2", highlightState.highlightedMessageId)

        // 1000 ms after the second tap (2000 ms total) must still keep "m2" highlighted.
        composeRule.mainClock.advanceTimeBy(1_000L)
        assertEquals("m2", highlightState.highlightedMessageId)

        // Past 1500 ms from the second tap, highlight auto-clears.
        composeRule.mainClock.advanceTimeBy(600L)
        assertNull(highlightState.highlightedMessageId)
    }

    @Test
    fun biometricLockGate_showsLockOverlayUntilUnlockedAndSuppressesContent() {
        val settingsRepository =
            mockk<SettingsRepository>(relaxed = true) {
                every { isAppLockEnabled } returns true
                every { lockScope } returns LockScope.PRIVATE_CHATS_ONLY
                every { isMlsChatLockEnabled } returns true
                every { lockedConversationIds } returns emptySet()
            }
        val biometricAuthManager = BiometricAuthManager(composeRule.activity, settingsRepository)
        var unlockedCompositions = 0

        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalBiometricAuthManager provides biometricAuthManager) {
                    ConversationBiometricLockGate(
                        conversationId = "mls-convo-locked",
                        isMls = true,
                    ) {
                        SideEffect { unlockedCompositions++ }
                        Text("Unlocked conversation body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("app_lock_overlay").assertIsDisplayed()
        composeRule.onNodeWithText("Unlocked conversation body").assertDoesNotExist()
        assertEquals(0, unlockedCompositions)

        composeRule.runOnIdle {
            biometricAuthManager.unlockChat()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("app_lock_overlay").assertDoesNotExist()
        composeRule.onNodeWithText("Unlocked conversation body").assertIsDisplayed()
        assertTrue(unlockedCompositions >= 1)
    }

    @Test
    fun loadingViewport_showsLoadingIndicatorThenProvidesReversedMessagesAndBubbleWidth() {
        var isLoading by mutableStateOf(true)
        val sourceMessages =
            listOf(
                FakeMessage("oldest", 1_000L),
                FakeMessage("middle", 2_000L),
                FakeMessage("newest", 3_000L),
            )
        var observedOrder: List<String> = emptyList()
        var observedBubbleWidth: Dp? = null
        lateinit var density: Density

        composeRule.setContent {
            MaterialTheme {
                density = LocalDensity.current
                Box(modifier = Modifier.width(300.dp).height(300.dp)) {
                    ConversationLoadingViewport(
                        isLoading = isLoading,
                        messages = sourceMessages,
                        contentPadding = PaddingValues(0.dp),
                    ) { reversedMessages, maxBubbleWidth ->
                        observedOrder = reversedMessages.map { it.id }
                        observedBubbleWidth = maxBubbleWidth
                        Text("Loaded: ${reversedMessages.first().id}")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Loaded: newest").assertDoesNotExist()
        assertEquals(emptyList<String>(), observedOrder)
        assertNull(observedBubbleWidth)

        composeRule.runOnIdle {
            isLoading = false
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Loaded: newest").assertIsDisplayed()
        assertEquals(listOf("newest", "middle", "oldest"), observedOrder)
        val expectedContainerWidth = with(density) { 300.dp.roundToPx().toDp() }
        assertEquals(calculateChatBubbleMaxWidth(expectedContainerWidth), observedBubbleWidth)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-420dpi")
    fun loadingViewport_derivesPixelRoundedBubbleWidthAtFractionalDensity() {
        var observedBubbleWidth: Dp? = null
        lateinit var density: Density

        composeRule.setContent {
            MaterialTheme {
                density = LocalDensity.current
                Box(modifier = Modifier.width(300.dp).height(300.dp)) {
                    ConversationLoadingViewport(
                        isLoading = false,
                        messages = listOf(FakeMessage("m1", 1_000L)),
                        contentPadding = PaddingValues(0.dp),
                    ) { _, maxBubbleWidth ->
                        observedBubbleWidth = maxBubbleWidth
                        Text("Loaded")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val expectedContainerWidth = with(density) { 300.dp.roundToPx().toDp() }
        assertEquals(calculateChatBubbleMaxWidth(expectedContainerWidth), observedBubbleWidth)
    }

    private class SharedComposerHarness {
        val mentionFlow = MutableStateFlow(MentionSuggestionsState())
        val sentMessages = mutableListOf<String>()
        val selectedMentions = mutableListOf<Pair<String, String>>()
        var dismissCount = 0
        var isDisabled by mutableStateOf(false)
        lateinit var focusManager: FocusManager
    }

    private fun mountSharedChatComposer(): SharedComposerHarness {
        val harness = SharedComposerHarness()
        composeRule.setContent {
            SharedComposerTestContent(harness)
        }
        composeRule.waitForIdle()
        return harness
    }

    @Composable
    private fun SharedComposerTestContent(harness: SharedComposerHarness) {
        MaterialTheme {
            harness.focusManager = LocalFocusManager.current
            Column {
                Button(
                    onClick = {},
                    modifier = Modifier.testTag("external_focus_target"),
                ) {
                    Text("Other")
                }
                SharedChatComposer(
                    conversationKey = "shared-convo-1",
                    initialDraft = { "" },
                    mentionStateFlow = harness.mentionFlow,
                    onValueChange = { value ->
                        if (value.text.endsWith("@al")) {
                            harness.mentionFlow.value =
                                MentionSuggestionsState(
                                    token =
                                        MentionToken(
                                            startIndex = value.text.length - 3,
                                            endIndex = value.text.length,
                                            query = "al",
                                        ),
                                    suggestions =
                                        listOf(
                                            MentionSuggestion(
                                                did = "did:plc:alice",
                                                handle = "alice.bsky.social",
                                                displayName = "Alice",
                                                avatarUrl = null,
                                                isLocalMember = true,
                                            ),
                                        ),
                                )
                        }
                    },
                    onMentionSelected = { suggestion, updated ->
                        harness.selectedMentions.add(suggestion.handle to updated.text)
                        harness.mentionFlow.value = MentionSuggestionsState()
                    },
                    onDismissMentions = {
                        harness.dismissCount++
                        harness.mentionFlow.value = MentionSuggestionsState()
                    },
                    onSend = { text -> harness.sentMessages.add(text) },
                    mentionTestTagPrefix = "test_mention_strip",
                    showLocalBadge = true,
                    showMentionLoading = false,
                    isInputDisabled = harness.isDisabled,
                ) { value, onInputChange, onPreviewKeyEvent, onBlur, onSendClick ->
                    SharedMessageInputBar(
                        value = value,
                        onValueChange = onInputChange,
                        onPreviewKeyEvent = onPreviewKeyEvent,
                        onBlur = onBlur,
                        onSend = onSendClick,
                        sendEnabled = value.text.isNotBlank() && !harness.isDisabled,
                        sendButtonTestTag = "test_send_button",
                        placeholder = { Text("Message") },
                        enabled = !harness.isDisabled,
                    )
                }
            }
        }
    }

    @Test
    fun sharedChatComposer_handlesMentionSelectionBlurAndSend() {
        val harness = mountSharedChatComposer()

        composeRule.onNodeWithTag("test_send_button").assertIsNotEnabled()

        // Typing @al shows the mention strip; tapping selects and replaces the token.
        composeRule.onNode(hasSetTextAction()).performTextInput("hi @al")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("test_mention_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("test_mention_strip_item_did:plc:alice").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("alice.bsky.social" to "hi @alice.bsky.social "), harness.selectedMentions)
        composeRule.onNodeWithTag("test_mention_strip").assertDoesNotExist()

        // Send button is enabled and clears input on send.
        composeRule.onNodeWithTag("test_send_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("hi @alice.bsky.social "), harness.sentMessages)
        composeRule.onNodeWithTag("test_send_button").assertIsNotEnabled()

        // Focus blur invokes onDismissMentions.
        composeRule.onNode(hasSetTextAction()).performTextInput("@al")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("test_mention_strip").assertIsDisplayed()
        composeRule.runOnIdle {
            harness.focusManager.clearFocus()
        }
        composeRule.waitForIdle()
        assertEquals(1, harness.dismissCount)
        composeRule.onNodeWithTag("test_mention_strip").assertDoesNotExist()

        // Disabling the composer triggers mention dismissal and disables input.
        composeRule.runOnIdle {
            harness.isDisabled = true
        }
        composeRule.waitForIdle()
        assertEquals(2, harness.dismissCount)
    }
}
