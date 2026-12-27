package blue.catbird

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import blue.catbird.data.chat.TypingIndicatorState
import blue.catbird.data.settings.UiPreferences
import blue.catbird.feature.chat.components.TypingIndicatorBubble
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.ui.feed.LoadLatestPill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ReducedMotionJourneyTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun typingStopsPulsingWhenMotionIsReduced() {
        var reduce by mutableStateOf(false)
        var systemReduced = false
        ui.mainClock.autoAdvance = false
        ui.setContent {
            CatbirdTheme(uiPreferences = UiPreferences(reduceMotion = reduce)) {
                systemReduced = LocalAccessibilityPreferences.current.systemReduceMotion
                Surface(Modifier.testTag("typing")) {
                    TypingIndicatorBubble(TypingIndicatorState.SingleUser("did:example:alice", "Alice"))
                }
            }
        }
        val bubble = ui.onNodeWithTag("typing")
        ui.mainClock.advanceTimeBy(64)
        val normal = bubble.captureToImage().asAndroidBitmap()
        ui.mainClock.advanceTimeBy(384)
        assertEquals(systemReduced, normal.sameAs(bubble.captureToImage().asAndroidBitmap()))

        reduce = true
        ui.mainClock.advanceTimeBy(64)
        val still = bubble.captureToImage().asAndroidBitmap()
        ui.mainClock.advanceTimeBy(384)
        assertTrue(still.sameAs(bubble.captureToImage().asAndroidBitmap()))
        ui.onNodeWithText("Alice is typing").assertIsDisplayed()
        captureExpressiveScreen("typing-reduced", bubble)
    }

    @Test
    fun backToTopSnaps() = checkScroll(reduce = true, hasNew = false)

    @Test
    fun loadNewPostsSnapsAtLargeTextRtl() = checkScroll(reduce = true, hasNew = true)

    @Test
    fun normalScrollCompletesWhenPillDisappears() = checkScroll(reduce = false, hasNew = false)

    private fun checkScroll(
        reduce: Boolean,
        hasNew: Boolean,
    ) {
        lateinit var list: LazyListState
        var clicks = 0
        var systemReduced = false
        ui.mainClock.autoAdvance = false
        ui.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, if (hasNew) 2f else 1f),
                LocalLayoutDirection provides if (hasNew) LayoutDirection.Rtl else LayoutDirection.Ltr,
            ) {
                CatbirdTheme(darkTheme = hasNew, uiPreferences = UiPreferences(reduceMotion = reduce)) {
                    systemReduced = LocalAccessibilityPreferences.current.systemReduceMotion
                    list = rememberLazyListState(initialFirstVisibleItemIndex = 12)
                    val visible by remember(list) { derivedStateOf { hasNew || list.firstVisibleItemIndex > 6 } }
                    Surface(Modifier.width(320.dp).testTag("feed")) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            LoadLatestPill(
                                listState = list,
                                visible = visible,
                                hasNewPosts = hasNew,
                                onClick = { clicks++ },
                            )
                            LazyColumn(state = list, modifier = Modifier.height(180.dp)) {
                                items(24) { Text("Post $it", Modifier.height(60.dp)) }
                            }
                        }
                    }
                }
            }
        }
        ui.mainClock.advanceTimeBy(64)
        val pill = ui.onNodeWithText(if (hasNew) "Load new posts" else "Back to top")
        pill.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        captureExpressiveScreen("feed-$reduce-$hasNew", ui.onNodeWithTag("feed"))
        ui.runOnIdle { assertEquals(12, list.firstVisibleItemIndex) }
        pill.performTouchInput { click() }
        ui.mainClock.advanceTimeByFrame()
        ui.runOnIdle {
            assertEquals(1, clicks)
            if (reduce || systemReduced) {
                assertEquals(0, list.firstVisibleItemIndex)
                assertEquals(0, list.firstVisibleItemScrollOffset)
                assertFalse(list.isScrollInProgress)
            } else {
                assertTrue(list.isScrollInProgress)
            }
        }
        captureExpressiveScreen("feed-first-frame-$reduce-$hasNew", ui.onNodeWithTag("feed"))
        ui.mainClock.advanceTimeBy(2_000)
        ui.onNodeWithText("Post 0").assertIsDisplayed()
        if (!hasNew) pill.assertDoesNotExist()
    }
}
