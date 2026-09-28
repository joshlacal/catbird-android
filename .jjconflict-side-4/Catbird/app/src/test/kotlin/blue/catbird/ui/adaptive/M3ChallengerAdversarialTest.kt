package blue.catbird.ui.adaptive

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Adversarial empirical challenge tests for Milestone M3 (Features 8, 9, 10):
 * - Dynamic posture transitions (flat -> tabletop -> book -> flat) during video/lightbox layouts.
 * - Dynamic screen folding during feed scroll (offset retention without jumping).
 * - Cross-tab scroll offset isolation and leak detection in Notifications, TagFeed, and Profile.
 * - Search tab switching and SaveableStateHolder restoration under simulated process death / low memory.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class M3ChallengerAdversarialTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    // =========================================================================
    // 1. Dynamic Posture Transitions during Video / Lightbox View
    // =========================================================================

    @Test
    fun test1_1_TabletopContainer_survivesRapidDynamicPostureTransitions() {
        var currentPosture by mutableStateOf(DevicePosture.Normal)
        var topComposedCount = 0
        var bottomComposedCount = 0
        var standardComposedCount = 0

        composeTestRule.setContent {
            TabletopContainer(
                posture = currentPosture,
                topContent = {
                    topComposedCount++
                    Text("Top Video Content")
                },
                bottomContent = {
                    bottomComposedCount++
                    Text("Bottom Video Controls")
                },
                standardContent = {
                    standardComposedCount++
                    Text("Standard Fullscreen Content")
                },
            )
        }

        composeTestRule.waitForIdle()
        assertTrue("Standard content must be composed initially in Normal posture", standardComposedCount > 0)
        assertEquals(0, topComposedCount)
        assertEquals(0, bottomComposedCount)

        // Transition 1: Flat -> Tabletop (half-opened horizontal fold)
        currentPosture = DevicePosture(
            isTabletop = true,
            isBook = false,
            hingeBounds = Rect(0f, 1000f, 1080f, 1050f),
            isSeparating = true,
        )
        composeTestRule.waitForIdle()
        assertTrue("Top content must be composed in Tabletop", topComposedCount > 0)
        assertTrue("Bottom content must be composed in Tabletop", bottomComposedCount > 0)

        // Transition 2: Tabletop -> Book (half-opened vertical fold)
        val initialTopCount = topComposedCount
        currentPosture = DevicePosture(
            isTabletop = false,
            isBook = true,
            hingeBounds = Rect(500f, 0f, 550f, 2000f),
            isSeparating = true,
        )
        composeTestRule.waitForIdle()
        // Book mode is not tabletop; it falls back to standardContent
        assertTrue(standardComposedCount > 1)

        // Transition 3: Book -> Flat
        currentPosture = DevicePosture.Normal
        composeTestRule.waitForIdle()
        assertTrue(currentPosture.isFlat)
        assertFalse(currentPosture.isTabletop)
        assertFalse(currentPosture.isBook)
    }

    @Test
    fun test1_2_LightboxOverlay_retainsActiveImageIndexAcrossDynamicPostureTransitions() {
        val restorationTester = StateRestorationTester(composeTestRule)
        var currentPosture by mutableStateOf(DevicePosture.Normal)
        var reportedPage = -1

        restorationTester.setContent {
            val pagerState = rememberPagerState(initialPage = 3, pageCount = { 10 })
            reportedPage = pagerState.currentPage

            if (currentPosture.isTabletop) {
                TabletopContainer(
                    posture = currentPosture,
                    topContent = {
                        HorizontalPager(state = pagerState) { page ->
                            Text("Image $page in Tabletop")
                        }
                    },
                    bottomContent = {
                        Text("Alt text and controls")
                    },
                )
            } else {
                HorizontalPager(state = pagerState) { page ->
                    Text("Image $page in Standard")
                }
            }
        }

        assertEquals(3, reportedPage)

        // Transition to Tabletop posture
        currentPosture = DevicePosture(
            isTabletop = true,
            isBook = false,
            hingeBounds = Rect(0f, 800f, 1080f, 860f),
            isSeparating = true,
        )
        composeTestRule.waitForIdle()

        // Pager must maintain index 3 across the layout structure change
        assertEquals("Image page must remain index 3 when switching to Tabletop", 3, reportedPage)

        // Emulate process death / rotation while in Tabletop posture
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals("Image page must survive recreation while in Tabletop", 3, reportedPage)

        // Transition back to Flat posture
        currentPosture = DevicePosture.Normal
        composeTestRule.waitForIdle()
        assertEquals("Image page must remain index 3 when returning to Flat", 3, reportedPage)
    }

    @Test
    fun test1_3_TabletopContainer_handlesExtremeHingeBoundsWithoutCrash() {
        val testCases = listOf(
            Rect(0f, 1000f, 1080f, 1000f), // 0-height hinge
            Rect(0f, 500f, 1080f, 1200f),  // Huge 700px physical bezel
            Rect(0f, 123.45f, 1080.67f, 155.89f), // Fractional sub-dp coordinates
            Rect(0f, 0f, 1080f, 50f),      // Hinge at the very top edge
            Rect(0f, 1950f, 1080f, 2000f), // Hinge at the very bottom edge
        )

        var currentHingeBounds by mutableStateOf(testCases[0])

        composeTestRule.setContent {
            val posture = DevicePosture(
                isTabletop = true,
                isBook = false,
                hingeBounds = currentHingeBounds,
                isSeparating = true,
            )
            TabletopContainer(
                posture = posture,
                topContent = { Text("Top") },
                bottomContent = { Text("Bottom") },
            )
        }

        for (bounds in testCases) {
            currentHingeBounds = bounds
            composeTestRule.waitForIdle()
        }
    }

    // =========================================================================
    // 2. Dynamic Screen Folding during Feed Scroll (Scroll Retention)
    // =========================================================================

    @Test
    fun test2_1_DynamicScreenFolding_FeedScroll_preservesScrollOffsetAcrossRecreation() {
        val restorationTester = StateRestorationTester(composeTestRule)
        lateinit var listState: LazyListState

        restorationTester.setContent {
            listState = rememberSaveable(saver = LazyListState.Saver) {
                LazyListState(firstVisibleItemIndex = 42, firstVisibleItemScrollOffset = 50)
            }
            LazyColumn(state = listState) {
                items((0..200).toList()) { index ->
                    Text(
                        text = "Feed Item $index",
                        modifier = Modifier.fillMaxWidth().height(100.dp),
                    )
                }
            }
        }

        assertEquals(42, listState.firstVisibleItemIndex)
        assertEquals(50, listState.firstVisibleItemScrollOffset)

        // Emulate fold/unfold configuration change
        restorationTester.emulateSavedInstanceStateRestore()

        assertEquals("Scroll item index must remain 42 across fold/unfold", 42, listState.firstVisibleItemIndex)
        assertEquals("Scroll pixel offset must remain 50 across fold/unfold", 50, listState.firstVisibleItemScrollOffset)
    }

    @Test
    fun test2_2_DynamicScreenFolding_FeedScreen_PagerSurvivesConsecutiveFoldCycles() {
        val restorationTester = StateRestorationTester(composeTestRule)
        var reportedPage = -1

        restorationTester.setContent {
            val pagerState = rememberPagerState(initialPage = 2, pageCount = { 6 })
            reportedPage = pagerState.currentPage
            HorizontalPager(
                state = pagerState,
                key = { "feed_tab_$it" },
            ) { page ->
                Text("Feed Page $page")
            }
        }

        assertEquals(2, reportedPage)

        // Execute 5 consecutive fold/unfold recreation cycles
        repeat(5) { cycle ->
            restorationTester.emulateSavedInstanceStateRestore()
            assertEquals("Current page must survive fold cycle $cycle", 2, reportedPage)
        }
    }

    // =========================================================================
    // 3. Rapid Tab Switching & Cross-Tab Scroll Offset Isolation
    // =========================================================================

    @Test
    fun test3_1_Notifications_AllAndMentionsTabsIsolateScrollOffsets() {
        val restorationTester = StateRestorationTester(composeTestRule)
        var activeTab by mutableStateOf("ALL")
        lateinit var allState: LazyListState
        lateinit var mentionsState: LazyListState

        restorationTester.setContent {
            allState = rememberSaveable(saver = LazyListState.Saver) {
                LazyListState(firstVisibleItemIndex = 35, firstVisibleItemScrollOffset = 40)
            }
            mentionsState = rememberSaveable(saver = LazyListState.Saver) {
                LazyListState(firstVisibleItemIndex = 4, firstVisibleItemScrollOffset = 15)
            }
            val activeState = if (activeTab == "ALL") allState else mentionsState

            LazyColumn(state = activeState) {
                items((0..100).toList()) { index ->
                    Text("Row $index", modifier = Modifier.fillMaxWidth().height(100.dp))
                }
            }
        }

        // Rapidly toggle between tabs 30 times
        repeat(30) { iteration ->
            activeTab = if (iteration % 2 == 0) "MENTIONS" else "ALL"
            composeTestRule.waitForIdle()
        }

        // Emulate recreation after rapid switching
        restorationTester.emulateSavedInstanceStateRestore()

        assertEquals("ALL tab scroll index must be isolated", 35, allState.firstVisibleItemIndex)
        assertEquals("ALL tab scroll offset must be isolated", 40, allState.firstVisibleItemScrollOffset)
        assertEquals("MENTIONS tab scroll index must be isolated", 4, mentionsState.firstVisibleItemIndex)
        assertEquals("MENTIONS tab scroll offset must be isolated", 15, mentionsState.firstVisibleItemScrollOffset)
    }

    @Test
    fun test3_2_TagFeedScreen_TopAndLatestTabsIsolateScrollOffsets() {
        val restorationTester = StateRestorationTester(composeTestRule)
        var activeSort by mutableStateOf("TOP")
        lateinit var topState: LazyListState
        lateinit var latestState: LazyListState

        restorationTester.setContent {
            topState = rememberSaveable(saver = LazyListState.Saver) {
                LazyListState(firstVisibleItemIndex = 18, firstVisibleItemScrollOffset = 45)
            }
            latestState = rememberSaveable(saver = LazyListState.Saver) {
                LazyListState(firstVisibleItemIndex = 2, firstVisibleItemScrollOffset = 0)
            }
            val listState = if (activeSort == "TOP") topState else latestState

            LazyColumn(state = listState) {
                items((0..50).toList()) { index ->
                    Text("Item $index", modifier = Modifier.fillMaxWidth().height(50.dp))
                }
            }
        }

        repeat(20) { i ->
            activeSort = if (i % 2 == 0) "LATEST" else "TOP"
            composeTestRule.waitForIdle()
        }

        restorationTester.emulateSavedInstanceStateRestore()

        assertEquals(18, topState.firstVisibleItemIndex)
        assertEquals(45, topState.firstVisibleItemScrollOffset)
        assertEquals(2, latestState.firstVisibleItemIndex)
        assertEquals(0, latestState.firstVisibleItemScrollOffset)
    }

    @Test
    fun test3_3_ProfileScreen_EmpiricalCheck_SingleListStateSharesScrollAcrossTabs() {
        // This test empirically evaluates the architectural choice in ProfileScreen.kt:
        // ProfileScreen uses a single `listState` for the entire LazyColumn because the profile
        // header (avatar, bio, follower stats) and tab row are item 0 and 1 in the SAME LazyColumn.
        var selectedTab by mutableStateOf("POSTS")
        lateinit var listState: LazyListState

        composeTestRule.setContent {
            listState = rememberSaveable(saver = LazyListState.Saver) {
                LazyListState(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 0)
            }

            LazyColumn(state = listState) {
                item(key = "header") { Text("Profile Header", modifier = Modifier.height(200.dp)) }
                item(key = "tab_row") { Text("Tab Row", modifier = Modifier.height(48.dp)) }

                val itemsCount = if (selectedTab == "POSTS") 50 else 30
                items((0 until itemsCount).toList()) { index ->
                    Text("$selectedTab Item $index", modifier = Modifier.height(80.dp))
                }
            }
        }

        // Simulate user scrolling down past header into posts (e.g. index 15)
        composeTestRule.runOnIdle {
            kotlinx.coroutines.runBlocking {
                listState.scrollToItem(15, 0)
            }
        }
        assertEquals(15, listState.firstVisibleItemIndex)

        // Switch to REPLIES tab
        selectedTab = "REPLIES"
        composeTestRule.waitForIdle()

        // The single listState preserves continuous header scroll position,
        // maintaining index 15 across tabs.
        assertEquals(15, listState.firstVisibleItemIndex)
    }

    // =========================================================================
    // 4. Search Tab Switching & Process Death / Low Memory Simulation
    // =========================================================================

    @Test
    fun test4_1_SearchScreen_SaveableStateHolder_restoresUncomposedTabScrollStateAfterProcessDeath() {
        val restorationTester = StateRestorationTester(composeTestRule)
        var activeTab by mutableStateOf("TOP")
        var recordedTopIndex = -1
        var recordedPeopleIndex = -1

        restorationTester.setContent {
            val holder = rememberSaveableStateHolder()
            holder.SaveableStateProvider(key = activeTab) {
                val state = rememberLazyListState(
                    initialFirstVisibleItemIndex = when (activeTab) {
                        "TOP" -> 22
                        "PEOPLE" -> 7
                        else -> 0
                    }
                )
                if (activeTab == "TOP") recordedTopIndex = state.firstVisibleItemIndex
                if (activeTab == "PEOPLE") recordedPeopleIndex = state.firstVisibleItemIndex

                LazyColumn(state = state) {
                    items((0..60).toList()) { index ->
                        Text("$activeTab Result $index", modifier = Modifier.height(60.dp))
                    }
                }
            }
        }

        assertEquals(22, recordedTopIndex)

        // Switch to PEOPLE tab: TOP leaves composition and its state is saved in SaveableStateHolder
        activeTab = "PEOPLE"
        composeTestRule.waitForIdle()
        assertEquals(7, recordedPeopleIndex)

        // Emulate process death / low memory while on PEOPLE tab
        // SaveableStateHolder must serialize both the currently composed tab (PEOPLE)
        // AND the uncomposed saved tab (TOP) into the saved instance bundle!
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals(7, recordedPeopleIndex)

        // Switch back to TOP tab after process recreation
        activeTab = "TOP"
        composeTestRule.waitForIdle()

        // TOP must restore its pre-death scroll offset (index 22) from the restored SaveableStateHolder
        assertEquals("Uncomposed TOP tab must restore scroll index 22 after process death", 22, recordedTopIndex)
    }

    @Test
    fun test4_2_SearchScreen_SaveableStateHolder_rapidSwitchingAcross5Tabs_noStateCorruption() {
        val tabs = listOf("TOP", "LATEST", "PEOPLE", "FEEDS", "STARTER_PACKS")
        val initialOffsets = mapOf(
            "TOP" to 15,
            "LATEST" to 8,
            "PEOPLE" to 25,
            "FEEDS" to 4,
            "STARTER_PACKS" to 11,
        )

        var activeTab by mutableStateOf("TOP")
        val capturedIndices = mutableMapOf<String, Int>()

        composeTestRule.setContent {
            val holder = rememberSaveableStateHolder()
            holder.SaveableStateProvider(key = activeTab) {
                val state = rememberLazyListState(
                    initialFirstVisibleItemIndex = initialOffsets[activeTab] ?: 0
                )
                capturedIndices[activeTab] = state.firstVisibleItemIndex

                LazyColumn(state = state) {
                    items((0..50).toList()) { index ->
                        Text("$activeTab Item $index", modifier = Modifier.height(50.dp))
                    }
                }
            }
        }

        // Rapidly visit all 5 tabs in round-robin sequence 5 times (25 transitions)
        repeat(5) {
            for (tab in tabs) {
                activeTab = tab
                composeTestRule.waitForIdle()
                assertEquals(
                    "Tab $tab must preserve its distinct scroll index",
                    initialOffsets[tab],
                    capturedIndices[tab],
                )
            }
        }
    }
}
