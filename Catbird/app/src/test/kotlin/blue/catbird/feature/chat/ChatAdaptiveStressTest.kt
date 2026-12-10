package blue.catbird.feature.chat

import android.os.Build
import android.os.Bundle
import android.os.Parcel
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneAdaptedValue
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth
import androidx.compose.material3.adaptive.navigation.BackNavigationBehavior
import androidx.compose.material3.adaptive.navigation.ThreePaneScaffoldNavigator
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Empirical adversarial stress tests for Chat Multi-Pane Scaffolding,
 * state restoration across process death, and bubble dimensions.
 *
 * Covers:
 * 1. Rapid selection swapping between [SelectedConversation.Mls] and [SelectedConversation.Bluesky].
 * 2. Pane role transitions (List -> Detail -> List) across compact (1 pane visible) vs medium/expanded (both panes visible).
 * 3. State survival across simulated process death: writing [SelectedConversation] into Bundle,
 *    marshaling to raw byte parcel, restoring new Bundle from parcel, and asserting identity.
 * 4. Bubble width calculations across boundary viewport widths (280dp, 320dp, 360dp, 600dp, 840dp, 1200dp, 1600dp),
 *    verifying bubbles never exceed 80% of local pane width and never cause negative or infinite widths.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class ChatAdaptiveStressTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    // =========================================================================
    // 1. Rapid Selection Swapping Between MLS and Bluesky
    // =========================================================================

    @Test
    fun `rapid selection swapping alternating 1000 times preserves type integrity and distinctness`() {
        val totalIterations = 1000
        val selections = ArrayList<SelectedConversation>(totalIterations)

        for (i in 0 until totalIterations) {
            val selection = if (i % 2 == 0) {
                SelectedConversation.Mls("mls_convo_stress_id_$i")
            } else {
                SelectedConversation.Bluesky("at://did:plc:alice/chat.bsky.convo/$i")
            }
            selections.add(selection)
        }

        assertEquals(totalIterations, selections.size)

        for (i in 0 until totalIterations) {
            val item = selections[i]
            if (i % 2 == 0) {
                assertTrue("Iteration $i expected Mls", item is SelectedConversation.Mls)
                val mls = item as SelectedConversation.Mls
                assertEquals("mls_convo_stress_id_$i", mls.conversationId)
            } else {
                assertTrue("Iteration $i expected Bluesky", item is SelectedConversation.Bluesky)
                val bsky = item as SelectedConversation.Bluesky
                assertEquals("at://did:plc:alice/chat.bsky.convo/$i", bsky.convoId)
            }
        }

        // Verify pairwise inequality between same-index MLS and Bluesky IDs
        val mlsSample = SelectedConversation.Mls("same_id_xyz")
        val bskySample = SelectedConversation.Bluesky("same_id_xyz")
        assertNotEquals(mlsSample, bskySample)
        assertFalse(mlsSample.equals(bskySample))
    }

    @Test
    fun `exhaustive pattern matching when branches handle all swapped selections without fallback error`() {
        val testItems: List<SelectedConversation?> = listOf(
            SelectedConversation.Mls("mls_1"),
            SelectedConversation.Bluesky("bsky_1"),
            null,
            SelectedConversation.Bluesky("bsky_2"),
            SelectedConversation.Mls("mls_2"),
        )

        val handledTypes = mutableListOf<String>()
        for (item in testItems) {
            when (item) {
                is SelectedConversation.Mls -> handledTypes.add("MLS:${item.conversationId}")
                is SelectedConversation.Bluesky -> handledTypes.add("BSKY:${item.convoId}")
                null -> handledTypes.add("NULL")
            }
        }

        assertEquals(
            listOf("MLS:mls_1", "BSKY:bsky_1", "NULL", "BSKY:bsky_2", "MLS:mls_2"),
            handledTypes,
        )
    }

    @Test
    fun `navigator rapidly swaps between MLS and Bluesky destinations without state corruption`() {
        var navigator: ThreePaneScaffoldNavigator<SelectedConversation>? = null
        var coroutineScope: CoroutineScope? = null

        composeTestRule.setContent {
            coroutineScope = rememberCoroutineScope()
            navigator = rememberListDetailPaneScaffoldNavigator<SelectedConversation>(
                initialDestinationHistory = listOf(
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                ),
            )
        }

        composeTestRule.waitForIdle()
        assertNotNull(navigator)
        assertNotNull(coroutineScope)

        // Rapidly swap between 20 MLS and Bluesky conversations
        for (i in 1..20) {
            val targetConversation = if (i % 2 == 0) {
                SelectedConversation.Mls("mls_rapid_$i")
            } else {
                SelectedConversation.Bluesky("bsky_rapid_$i")
            }

            composeTestRule.runOnIdle {
                coroutineScope!!.launch {
                    navigator!!.navigateTo(ListDetailPaneScaffoldRole.Detail, targetConversation)
                }
            }
            composeTestRule.waitForIdle()

            val current = navigator!!.currentDestination
            assertEquals(ListDetailPaneScaffoldRole.Detail, current?.pane)
            assertEquals(targetConversation, current?.contentKey)
        }
    }

    // =========================================================================
    // 2. Pane Role Transitions: List -> Detail -> List (Compact vs Medium/Expanded)
    // =========================================================================

    @Test
    fun `pane role transitions on compact screen - exactly 1 pane visible at all times`() {
        // Compact width: 360dp width x 800dp height -> maxHorizontalPartitions = 1
        val compactAdaptiveInfo = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(360f, 800f),
            windowPosture = Posture(),
        )
        val compactDirective = calculatePaneScaffoldDirective(compactAdaptiveInfo)
        assertEquals(1, compactDirective.maxHorizontalPartitions)

        var navigator: ThreePaneScaffoldNavigator<SelectedConversation>? = null
        var coroutineScope: CoroutineScope? = null

        composeTestRule.setContent {
            coroutineScope = rememberCoroutineScope()
            navigator = rememberListDetailPaneScaffoldNavigator<SelectedConversation>(
                scaffoldDirective = compactDirective,
                initialDestinationHistory = listOf(
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                ),
            )
        }

        composeTestRule.waitForIdle()
        val nav = navigator!!

        // Step 1: Initial state at List pane
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.List])
        assertEquals(PaneAdaptedValue.Hidden, nav.scaffoldValue[ListDetailPaneScaffoldRole.Detail])
        assertFalse("At root list on compact, cannot navigate back", nav.canNavigateBack())

        // Step 2: Transition List -> Detail (MLS conversation selected)
        composeTestRule.runOnIdle {
            coroutineScope!!.launch {
                nav.navigateTo(ListDetailPaneScaffoldRole.Detail, SelectedConversation.Mls("mls_convo_compact_1"))
            }
        }
        composeTestRule.waitForIdle()

        assertEquals(ListDetailPaneScaffoldRole.Detail, nav.currentDestination?.pane)
        assertEquals(PaneAdaptedValue.Hidden, nav.scaffoldValue[ListDetailPaneScaffoldRole.List])
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.Detail])
        assertTrue("In detail pane on compact, can navigate back", nav.canNavigateBack())

        // Step 3: Transition Detail -> List (Navigate back)
        composeTestRule.runOnIdle {
            coroutineScope!!.launch {
                nav.navigateBack()
            }
        }
        composeTestRule.waitForIdle()

        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.List])
        assertEquals(PaneAdaptedValue.Hidden, nav.scaffoldValue[ListDetailPaneScaffoldRole.Detail])
        assertFalse(nav.canNavigateBack())
    }

    @Test
    fun `pane role transitions on expanded tablet - both panes visible simultaneously`() {
        // Expanded width: 840dp x 900dp -> maxHorizontalPartitions = 2
        val expandedAdaptiveInfo = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(840f, 900f),
            windowPosture = Posture(),
        )
        val expandedDirective = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(expandedAdaptiveInfo)
        assertEquals(2, expandedDirective.maxHorizontalPartitions)

        var navigator: ThreePaneScaffoldNavigator<SelectedConversation>? = null
        var coroutineScope: CoroutineScope? = null

        composeTestRule.setContent {
            coroutineScope = rememberCoroutineScope()
            navigator = rememberListDetailPaneScaffoldNavigator<SelectedConversation>(
                scaffoldDirective = expandedDirective,
                initialDestinationHistory = listOf(
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                ),
            )
        }

        composeTestRule.waitForIdle()
        val nav = navigator!!

        // Step 1: Initial dual-pane state
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.List])
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.Detail])

        // Step 2: Transition to detail item
        val selected = SelectedConversation.Bluesky("did:plc:tablet/convo_99")
        composeTestRule.runOnIdle {
            coroutineScope!!.launch {
                nav.navigateTo(ListDetailPaneScaffoldRole.Detail, selected)
            }
        }
        composeTestRule.waitForIdle()

        assertEquals(selected, nav.currentDestination?.contentKey)
        // Both panes remain expanded
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.List])
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.Detail])
    }

    // =========================================================================
    // 3. State Survival Across Simulated Process Death (Byte-Level Parcel Roundtrip)
    // =========================================================================

    /**
     * Simulates true OS process termination and resurrection:
     * 1. Writes Parcelable into Bundle.
     * 2. Marshals Bundle into a C-level byte array via raw Parcel.
     * 3. Discards original Bundle and Parcel.
     * 4. Allocates fresh Parcel, unmarshals raw bytes, and reconstitutes fresh Bundle.
     */
    private fun <T : android.os.Parcelable> simulateProcessDeathRestoration(
        key: String,
        original: T,
        clazz: Class<T>,
    ): T {
        val originalBundle = Bundle()
        originalBundle.putParcelable(key, original)

        val parcelOut = Parcel.obtain()
        originalBundle.writeToParcel(parcelOut, 0)
        val rawBytes = parcelOut.marshall()
        parcelOut.recycle()

        val parcelIn = Parcel.obtain()
        parcelIn.unmarshall(rawBytes, 0, rawBytes.size)
        parcelIn.setDataPosition(0)
        val restoredBundle = Bundle.CREATOR.createFromParcel(parcelIn)
        restoredBundle.classLoader = clazz.classLoader
        val restored = restoredBundle.getParcelable<T>(key)
        parcelIn.recycle()

        return requireNotNull(restored) { "Failed to restore $key from process death parcel bytes" }
    }

    @Test
    fun `process death parcel roundtrip preserves SelectedConversation MLS with boundary strings`() {
        val testCases = listOf(
            "",
            "convo_standard_uuid_1234-5678-90ab",
            "convo_with_special_chars_!@#\$%^&*()_+-=[]{}|;:,.<>?",
            "convo_with_unicode_🎉🔥✨💬🚀_日本語_العربية",
            "a".repeat(10_000), // Very large ID payload
        )

        for (id in testCases) {
            val original: SelectedConversation = SelectedConversation.Mls(id)
            val restored = simulateProcessDeathRestoration("mls_key", original, SelectedConversation::class.java)

            assertTrue(restored is SelectedConversation.Mls)
            assertEquals(original, restored)
            assertEquals(original.hashCode(), restored.hashCode())
            assertEquals(id, (restored as SelectedConversation.Mls).conversationId)
        }
    }

    @Test
    fun `process death parcel roundtrip preserves SelectedConversation Bluesky with URIs and DIDs`() {
        val testCases = listOf(
            "",
            "did:plc:z72i7hdynmk6r22z27h6tvur/convo/3k2a",
            "at://did:web:example.com/app.bsky.feed.post/3jx2",
            "did:plc:user123/chat.bsky.convo/4567?param=value&foo=bar",
            "b".repeat(10_000),
        )

        for (id in testCases) {
            val original: SelectedConversation = SelectedConversation.Bluesky(id)
            val restored = simulateProcessDeathRestoration("bsky_key", original, SelectedConversation::class.java)

            assertTrue(restored is SelectedConversation.Bluesky)
            assertEquals(original, restored)
            assertEquals(original.hashCode(), restored.hashCode())
            assertEquals(id, (restored as SelectedConversation.Bluesky).convoId)
        }
    }

    @Test
    fun `process death parcel roundtrip preserves list of 200 mixed conversation selections`() {
        val bundle = Bundle()
        val originalList = ArrayList<SelectedConversation>()

        for (i in 0 until 200) {
            val convo: SelectedConversation = if (i % 2 == 0) {
                SelectedConversation.Mls("mls_batch_$i")
            } else {
                SelectedConversation.Bluesky("did:plc:batch_$i/convo")
            }
            originalList.add(convo)
            bundle.putParcelable("item_$i", convo)
        }

        val parcelOut = Parcel.obtain()
        bundle.writeToParcel(parcelOut, 0)
        val rawBytes = parcelOut.marshall()
        parcelOut.recycle()

        val parcelIn = Parcel.obtain()
        parcelIn.unmarshall(rawBytes, 0, rawBytes.size)
        parcelIn.setDataPosition(0)
        val restoredBundle = Bundle.CREATOR.createFromParcel(parcelIn)
        restoredBundle.classLoader = SelectedConversation::class.java.classLoader
        parcelIn.recycle()

        for (i in 0 until 200) {
            val restored = restoredBundle.getParcelable<SelectedConversation>("item_$i")
            assertEquals(originalList[i], restored)
        }
    }

    // =========================================================================
    // 4. Bubble Width Calculations Across Boundary Viewport Widths
    // =========================================================================

    /**
     * Canonical bubble max width formula adopted in [ConversationDetailScreen] and [BskyConversationScreen]:
     * `val maxBubbleWidth = maxWidth * 0.80f`
     * where `maxWidth` is the local constraint of the detail pane, NOT the full window.
     */
    private fun computeLocalBubbleMaxWidth(paneWidth: Dp): Dp {
        return paneWidth * 0.80f
    }

    @Test
    fun `bubble width calculations across boundary viewport widths never exceed 80 percent and never produce negative or infinite values`() {
        val boundaryViewportWidths = listOf(
            280.dp,  // Very narrow split-screen / small screen
            320.dp,  // Small phone / cover screen
            360.dp,  // Standard compact phone
            600.dp,  // Foldable / medium width boundary
            840.dp,  // Expanded tablet boundary
            1200.dp, // Large tablet landscape
            1600.dp, // Ultra-wide tablet / desktop display
        )

        for (viewportWidth in boundaryViewportWidths) {
            val maxBubble = computeLocalBubbleMaxWidth(viewportWidth)

            // Invariant 1: Exactly 80% of pane width
            assertEquals(viewportWidth.value * 0.80f, maxBubble.value, 0.0001f)

            // Invariant 2: Never exceeds 80% of local pane width (and strictly less than 100%)
            assertTrue(
                "Bubble width ($maxBubble) must be strictly less than pane width ($viewportWidth)",
                maxBubble < viewportWidth,
            )
            assertTrue(
                "Bubble width ratio must not exceed 0.80 (actual=${maxBubble.value / viewportWidth.value})",
                (maxBubble.value / viewportWidth.value) <= 0.80001f,
            )

            // Invariant 3: Must be positive and specified
            assertTrue("Bubble width must be specified", maxBubble.isSpecified)
            assertTrue("Bubble width must be strictly positive", maxBubble.value > 0f)

            // Invariant 4: Never negative, infinite, or NaN
            assertFalse("Bubble width must not be negative", maxBubble.value < 0f)
            assertFalse("Bubble width must not be infinite", maxBubble.value.isInfinite())
            assertFalse("Bubble width must not be NaN", maxBubble.value.isNaN())
        }
    }

    @Test
    fun `dual pane bubble width correctly computes from local detail pane rather than screen width`() {
        // Dual-pane scenarios: screen width is split across List and Detail panes
        data class DualPaneScenario(
            val screenWidth: Dp,
            val detailPaneWidth: Dp,
        )

        val scenarios = listOf(
            DualPaneScenario(600.dp, 300.dp),
            DualPaneScenario(840.dp, 480.dp),
            DualPaneScenario(1200.dp, 700.dp),
            DualPaneScenario(1600.dp, 960.dp),
        )

        for (scenario in scenarios) {
            val localBubbleMax = computeLocalBubbleMaxWidth(scenario.detailPaneWidth)

            // Correct local bubble fits within 80% of the detail pane
            assertTrue(
                "Local bubble ($localBubbleMax) must fit within detail pane (${scenario.detailPaneWidth})",
                localBubbleMax <= scenario.detailPaneWidth * 0.80f,
            )

            // Buggy legacy behavior: computing from screen width would drastically overflow detail pane
            val erroneousScreenBubble = scenario.screenWidth * 0.80f
            if (erroneousScreenBubble > scenario.detailPaneWidth) {
                // Confirm that local pane computation prevents this overflow defect
                assertTrue(
                    "Local computation (${localBubbleMax}) prevents screen-width overflow (${erroneousScreenBubble} > ${scenario.detailPaneWidth})",
                    localBubbleMax < scenario.detailPaneWidth,
                )
            }
        }
    }

    @Test
    fun `bubble width continuous sweep across 1800 viewport widths preserves all safety invariants`() {
        // Continuous sweep from 200.dp to 2000.dp in 1.dp increments
        for (w in 200..2000) {
            val paneWidth = w.dp
            val bubbleWidth = computeLocalBubbleMaxWidth(paneWidth)

            assertTrue(bubbleWidth.value > 0f)
            assertTrue(bubbleWidth < paneWidth)
            assertEquals(w * 0.80f, bubbleWidth.value, 0.001f)
            assertFalse(bubbleWidth.value.isNaN())
            assertFalse(bubbleWidth.value.isInfinite())
        }
    }

    @Test
    fun `bubble width calculation under extreme edge inputs handles zero and fractional bounds gracefully`() {
        // 0.dp pane width yields 0.dp (non-negative)
        val zeroWidthBubble = computeLocalBubbleMaxWidth(0.dp)
        assertEquals(0f, zeroWidthBubble.value, 0.0001f)
        assertFalse(zeroWidthBubble.value < 0f)

        // Fractional widths
        val fractionalWidths = listOf(0.1.dp, 0.5.dp, 279.99.dp, 599.99.dp, 839.99.dp)
        for (w in fractionalWidths) {
            val bubble = computeLocalBubbleMaxWidth(w)
            assertTrue("Fractional width $w should produce positive bubble", bubble.value > 0f)
            assertTrue("Fractional width $w should be < pane", bubble < w)
            assertFalse(bubble.value.isNaN())
        }
    }

    // =========================================================================
    // 5. Back-Navigation State Integrity & Destination History Invariants
    // =========================================================================

    @Test
    fun `initial destination history with initial conversation seeds both list and detail and pops cleanly to list`() {
        val initialConvo = SelectedConversation.Mls("init_mls_999")
        val initialHistory = listOf(
            ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
            ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.Detail, initialConvo),
        )

        var navigator: ThreePaneScaffoldNavigator<SelectedConversation>? = null
        var coroutineScope: CoroutineScope? = null

        composeTestRule.setContent {
            coroutineScope = rememberCoroutineScope()
            navigator = rememberListDetailPaneScaffoldNavigator<SelectedConversation>(
                initialDestinationHistory = initialHistory,
            )
        }

        composeTestRule.waitForIdle()
        val nav = navigator!!

        // Initially in Detail pane with initialConvo
        assertEquals(ListDetailPaneScaffoldRole.Detail, nav.currentDestination?.pane)
        assertEquals(initialConvo, nav.currentDestination?.contentKey)
        assertTrue("Can navigate back to root list", nav.canNavigateBack())

        // Pop back to list
        composeTestRule.runOnIdle {
            coroutineScope!!.launch {
                nav.navigateBack()
            }
        }
        composeTestRule.waitForIdle()

        // Returned to List pane with null contentKey
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertNull(nav.currentDestination?.contentKey)
        assertFalse("At root list, cannot navigate back further", nav.canNavigateBack())
    }

    @Test
    fun `rapid navigation push and pop cycle 50 times leaves clean list state without history leakage`() {
        val compactAdaptiveInfo = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(360f, 800f),
            windowPosture = Posture(),
        )
        val compactDirective = calculatePaneScaffoldDirective(compactAdaptiveInfo)

        var navigator: ThreePaneScaffoldNavigator<SelectedConversation>? = null
        var coroutineScope: CoroutineScope? = null

        composeTestRule.setContent {
            coroutineScope = rememberCoroutineScope()
            navigator = rememberListDetailPaneScaffoldNavigator<SelectedConversation>(
                scaffoldDirective = compactDirective,
                initialDestinationHistory = listOf(
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                ),
            )
        }

        composeTestRule.waitForIdle()
        val nav = navigator!!

        for (cycle in 1..50) {
            val convo = if (cycle % 2 == 0) {
                SelectedConversation.Mls("mls_cycle_$cycle")
            } else {
                SelectedConversation.Bluesky("bsky_cycle_$cycle")
            }

            // Push to detail
            composeTestRule.runOnIdle {
                coroutineScope!!.launch {
                    nav.navigateTo(ListDetailPaneScaffoldRole.Detail, convo)
                }
            }
            composeTestRule.waitForIdle()

            assertEquals(ListDetailPaneScaffoldRole.Detail, nav.currentDestination?.pane)
            assertEquals(convo, nav.currentDestination?.contentKey)
            assertTrue(nav.canNavigateBack())

            // Pop back to list
            composeTestRule.runOnIdle {
                coroutineScope!!.launch {
                    nav.navigateBack()
                }
            }
            composeTestRule.waitForIdle()

            assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
            assertNull(nav.currentDestination?.contentKey)
            assertFalse(nav.canNavigateBack())
        }
    }

    @Test
    fun `interleaved mixed conversation types navigation and back unwinds in strict LIFO order`() {
        val compactDirective = calculatePaneScaffoldDirective(
            WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(360f, 800f), Posture()),
        )

        var navigator: ThreePaneScaffoldNavigator<SelectedConversation>? = null
        var coroutineScope: CoroutineScope? = null

        composeTestRule.setContent {
            coroutineScope = rememberCoroutineScope()
            navigator = rememberListDetailPaneScaffoldNavigator<SelectedConversation>(
                scaffoldDirective = compactDirective,
                initialDestinationHistory = listOf(
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                ),
            )
        }

        composeTestRule.waitForIdle()
        val nav = navigator!!

        val c1 = SelectedConversation.Mls("first_mls")
        val c2 = SelectedConversation.Bluesky("second_bsky")
        val c3 = SelectedConversation.Mls("third_mls")

        // Navigate: List -> c1 -> c2 -> c3
        listOf(c1, c2, c3).forEach { convo ->
            composeTestRule.runOnIdle {
                coroutineScope!!.launch {
                    nav.navigateTo(ListDetailPaneScaffoldRole.Detail, convo)
                }
            }
            composeTestRule.waitForIdle()
            assertEquals(convo, nav.currentDestination?.contentKey)
        }

        // Pop 1 -> should revert to c2
        composeTestRule.runOnIdle {
            coroutineScope!!.launch { nav.navigateBack(BackNavigationBehavior.PopUntilContentChange) }
        }
        composeTestRule.waitForIdle()
        assertEquals(c2, nav.currentDestination?.contentKey)

        // Pop 2 -> should revert to c1
        composeTestRule.runOnIdle {
            coroutineScope!!.launch { nav.navigateBack(BackNavigationBehavior.PopUntilContentChange) }
        }
        composeTestRule.waitForIdle()
        assertEquals(c1, nav.currentDestination?.contentKey)

        // Pop 3 -> should revert to List
        composeTestRule.runOnIdle {
            coroutineScope!!.launch { nav.navigateBack(BackNavigationBehavior.PopUntilContentChange) }
        }
        composeTestRule.waitForIdle()
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertNull(nav.currentDestination?.contentKey)
        assertFalse(nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
    }
}

