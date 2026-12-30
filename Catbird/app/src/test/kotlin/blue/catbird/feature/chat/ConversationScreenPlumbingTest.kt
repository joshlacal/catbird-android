package blue.catbird.feature.chat

import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import blue.catbird.feature.chat.components.ConversationLifecycleDraftEffect
import blue.catbird.feature.chat.components.IncomingMessageFeedbackEffect
import blue.catbird.feature.chat.components.MessageHighlightState
import blue.catbird.feature.chat.components.ReverseListPaginationEffect
import blue.catbird.feature.chat.components.rememberMessageHighlightState
import blue.catbird.ui.components.HapticFeedbackController
import blue.catbird.ui.delight.BirdSound
import blue.catbird.ui.delight.CatbirdFeedback
import blue.catbird.ui.delight.FeedbackMoment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
