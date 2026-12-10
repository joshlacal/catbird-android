package blue.catbird.feature.chat

import android.os.Build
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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import java.util.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Adversarial Empirical Challenger Test Suite for Milestone M2 Chat LIFO Unwinding.
 *
 * Exhaustively stress-tests:
 * 1. Deep 50-item alternating MLS/Bluesky LIFO unwinding stack.
 * 2. Non-adjacent cyclical conversation navigations (re-visiting same conversations).
 * 3. Adjacent identical navigation (duplicate taps on active conversation).
 * 4. Initial conversation pre-seeded history unwinding to root List.
 * 5. Dual-pane tablet unwinding preserving both panes expanded and yielding null contentKey placeholder.
 * 6. Dynamic partition directive resizing mid-stack (compact -> expanded) preserving back unwinding.
 * 7. Randomized 100-step push/pop fuzzer with shadow oracle verification.
 * 8. Empty stack back-navigation boundary safety.
 * 9. Detail pane onBack logic parity (single-pane delegates to onNavigateBack, dual-pane halts at List).
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class ChatAdaptiveLIFOChallengerTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    // =========================================================================
    // 1. Deep 50-Item Alternating MLS / Bluesky LIFO Unwinding
    // =========================================================================

    @Test
    fun `deep 50 item alternating stack unwinds in strict reverse LIFO order to null root list`() {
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
        val nav = requireNotNull(navigator)
        val scope = requireNotNull(coroutineScope)

        val stackSize = 50
        val conversationStack = (1..stackSize).map { index ->
            if (index % 2 == 0) {
                SelectedConversation.Mls("mls_deep_convo_$index")
            } else {
                SelectedConversation.Bluesky("did:plc:challenger/convo_$index")
            }
        }

        // Push 50 conversations
        for ((idx, convo) in conversationStack.withIndex()) {
            composeTestRule.runOnIdle {
                scope.launch {
                    nav.navigateTo(ListDetailPaneScaffoldRole.Detail, convo)
                }
            }
            composeTestRule.waitForIdle()
            assertEquals("Pushed item $idx", convo, nav.currentDestination?.contentKey)
            assertTrue("Can navigate back at depth ${idx + 1}", nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
        }

        // Pop all 50 conversations in strict LIFO order
        for (i in (stackSize - 1) downTo 1) {
            composeTestRule.runOnIdle {
                scope.launch {
                    nav.navigateBack(BackNavigationBehavior.PopUntilContentChange)
                }
            }
            composeTestRule.waitForIdle()
            val expectedConvo = conversationStack[i - 1]
            assertEquals(
                "Unwinding to depth $i must yield previous conversation",
                expectedConvo,
                nav.currentDestination?.contentKey,
            )
            assertTrue("Still has remaining entries", nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
        }

        // Final 50th pop to root List
        composeTestRule.runOnIdle {
            scope.launch {
                nav.navigateBack(BackNavigationBehavior.PopUntilContentChange)
            }
        }
        composeTestRule.waitForIdle()

        assertEquals("Root role must be List", ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertNull("Root contentKey must be null", nav.currentDestination?.contentKey)
        assertFalse("At root list, cannot navigate back further", nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
    }

    // =========================================================================
    // 2. Cyclical Navigation Pattern (Re-visiting the same conversations)
    // =========================================================================

    @Test
    fun `cyclical navigation pattern unwinds every historical instance in exact LIFO order`() {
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
        val nav = requireNotNull(navigator)
        val scope = requireNotNull(coroutineScope)

        val cA = SelectedConversation.Mls("convo_alpha")
        val cB = SelectedConversation.Bluesky("convo_beta")
        val cC = SelectedConversation.Mls("convo_gamma")

        // Visit sequence: List -> cA -> cB -> cA -> cC -> cB -> cA
        val visitSequence = listOf(cA, cB, cA, cC, cB, cA)

        for (convo in visitSequence) {
            composeTestRule.runOnIdle {
                scope.launch {
                    nav.navigateTo(ListDetailPaneScaffoldRole.Detail, convo)
                }
            }
            composeTestRule.waitForIdle()
            assertEquals(convo, nav.currentDestination?.contentKey)
        }

        // Expected unwind sequence (reverse of visitSequence minus current top, ending in List/null):
        // Current: cA
        // Pop 1: cB
        // Pop 2: cC
        // Pop 3: cA
        // Pop 4: cB
        // Pop 5: cA
        // Pop 6: List (null)
        val expectedPops = listOf(cB, cC, cA, cB, cA)

        for ((step, expected) in expectedPops.withIndex()) {
            composeTestRule.runOnIdle {
                scope.launch {
                    nav.navigateBack(BackNavigationBehavior.PopUntilContentChange)
                }
            }
            composeTestRule.waitForIdle()
            assertEquals("Step $step expected $expected", expected, nav.currentDestination?.contentKey)
            assertTrue(nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
        }

        // Final pop to List
        composeTestRule.runOnIdle {
            scope.launch {
                nav.navigateBack(BackNavigationBehavior.PopUntilContentChange)
            }
        }
        composeTestRule.waitForIdle()

        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertNull(nav.currentDestination?.contentKey)
        assertFalse(nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
    }

    // =========================================================================
    // 3. Adjacent Identical Navigation (Repeated clicks on same conversation)
    // =========================================================================

    @Test
    fun `adjacent duplicate navigation to same conversation coalesces on pop to previous distinct item`() {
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
        val nav = requireNotNull(navigator)
        val scope = requireNotNull(coroutineScope)

        val c1 = SelectedConversation.Mls("unique_mls_1")
        val c2 = SelectedConversation.Bluesky("unique_bsky_2")

        // Navigate to c1
        composeTestRule.runOnIdle { scope.launch { nav.navigateTo(ListDetailPaneScaffoldRole.Detail, c1) } }
        composeTestRule.waitForIdle()

        // Repeatedly navigate to c1 three more times
        repeat(3) {
            composeTestRule.runOnIdle { scope.launch { nav.navigateTo(ListDetailPaneScaffoldRole.Detail, c1) } }
            composeTestRule.waitForIdle()
        }
        assertEquals(c1, nav.currentDestination?.contentKey)

        // Navigate to c2
        composeTestRule.runOnIdle { scope.launch { nav.navigateTo(ListDetailPaneScaffoldRole.Detail, c2) } }
        composeTestRule.waitForIdle()
        assertEquals(c2, nav.currentDestination?.contentKey)

        // Pop 1: must unwind c2 -> c1
        composeTestRule.runOnIdle {
            scope.launch { nav.navigateBack(BackNavigationBehavior.PopUntilContentChange) }
        }
        composeTestRule.waitForIdle()
        assertEquals(c1, nav.currentDestination?.contentKey)

        // Pop 2: PopUntilContentChange pops until content is different from c1, so it unwinds all c1 entries directly to List!
        composeTestRule.runOnIdle {
            scope.launch { nav.navigateBack(BackNavigationBehavior.PopUntilContentChange) }
        }
        composeTestRule.waitForIdle()
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertNull(nav.currentDestination?.contentKey)
        assertFalse(nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
    }

    // =========================================================================
    // 4. Initial Conversation Pre-Seeded History Unwinding
    // =========================================================================

    @Test
    fun `initial conversation pre-seeded history unwinds subsequent navigations through initial conversation down to list`() {
        val initialConvo = SelectedConversation.Mls("initial_seeded_convo")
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
        val nav = requireNotNull(navigator)
        val scope = requireNotNull(coroutineScope)

        // Starts at initial conversation
        assertEquals(initialConvo, nav.currentDestination?.contentKey)
        assertTrue(nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))

        // Navigate to second conversation
        val secondConvo = SelectedConversation.Bluesky("second_pushed_convo")
        composeTestRule.runOnIdle { scope.launch { nav.navigateTo(ListDetailPaneScaffoldRole.Detail, secondConvo) } }
        composeTestRule.waitForIdle()
        assertEquals(secondConvo, nav.currentDestination?.contentKey)

        // Navigate to third conversation
        val thirdConvo = SelectedConversation.Mls("third_pushed_convo")
        composeTestRule.runOnIdle { scope.launch { nav.navigateTo(ListDetailPaneScaffoldRole.Detail, thirdConvo) } }
        composeTestRule.waitForIdle()
        assertEquals(thirdConvo, nav.currentDestination?.contentKey)

        // Pop 1: third -> second
        composeTestRule.runOnIdle { scope.launch { nav.navigateBack(BackNavigationBehavior.PopUntilContentChange) } }
        composeTestRule.waitForIdle()
        assertEquals(secondConvo, nav.currentDestination?.contentKey)

        // Pop 2: second -> initial
        composeTestRule.runOnIdle { scope.launch { nav.navigateBack(BackNavigationBehavior.PopUntilContentChange) } }
        composeTestRule.waitForIdle()
        assertEquals(initialConvo, nav.currentDestination?.contentKey)
        assertTrue("Initial conversation must still be poppable back to List", nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))

        // Pop 3: initial -> List
        composeTestRule.runOnIdle { scope.launch { nav.navigateBack(BackNavigationBehavior.PopUntilContentChange) } }
        composeTestRule.waitForIdle()
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertNull(nav.currentDestination?.contentKey)
        assertFalse(nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
    }

    // =========================================================================
    // 5. Dual-Pane Tablet LIFO Unwinding and Null ContentKey Invariant
    // =========================================================================

    @Test
    fun `dual-pane tablet layout unwinds multi-item stack with both panes expanded and reaches null contentKey`() {
        val expandedDirective = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(
            WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(840f, 900f), Posture()),
        )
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
        val nav = requireNotNull(navigator)
        val scope = requireNotNull(coroutineScope)

        // In dual pane, both List and Detail panes are Expanded from start
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.List])
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.Detail])
        assertNull("Initially no conversation selected", nav.currentDestination?.contentKey)

        val convos = listOf(
            SelectedConversation.Mls("tablet_mls_1"),
            SelectedConversation.Bluesky("tablet_bsky_2"),
            SelectedConversation.Mls("tablet_mls_3"),
        )

        for (c in convos) {
            composeTestRule.runOnIdle { scope.launch { nav.navigateTo(ListDetailPaneScaffoldRole.Detail, c) } }
            composeTestRule.waitForIdle()
            assertEquals(c, nav.currentDestination?.contentKey)
            // Verify dual-pane visibility remains invariant
            assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.List])
            assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.Detail])
        }

        // Pop 1: tablet_mls_3 -> tablet_bsky_2
        composeTestRule.runOnIdle { scope.launch { nav.navigateBack(BackNavigationBehavior.PopUntilContentChange) } }
        composeTestRule.waitForIdle()
        assertEquals(convos[1], nav.currentDestination?.contentKey)
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.List])
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.Detail])

        // Pop 2: tablet_bsky_2 -> tablet_mls_1
        composeTestRule.runOnIdle { scope.launch { nav.navigateBack(BackNavigationBehavior.PopUntilContentChange) } }
        composeTestRule.waitForIdle()
        assertEquals(convos[0], nav.currentDestination?.contentKey)
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.List])
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.Detail])

        // Pop 3: tablet_mls_1 -> List (null contentKey)
        composeTestRule.runOnIdle { scope.launch { nav.navigateBack(BackNavigationBehavior.PopUntilContentChange) } }
        composeTestRule.waitForIdle()
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertNull("contentKey must be null so detail pane renders placeholder in dual pane", nav.currentDestination?.contentKey)
        // Both panes remain expanded
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.List])
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.Detail])
        assertFalse(nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
    }

    // =========================================================================
    // 6. Dynamic Partition Directive Resizing Mid-Stack (Compact -> Expanded)
    // =========================================================================

    @Test
    fun `dynamic partition directive resizing mid-stack preserves back stack and unwinding`() {
        val compactDirective = calculatePaneScaffoldDirective(
            WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(360f, 800f), Posture()),
        )
        val expandedDirective = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(
            WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(840f, 900f), Posture()),
        )

        var directiveState: MutableState<androidx.compose.material3.adaptive.layout.PaneScaffoldDirective>? = null
        var navigator: ThreePaneScaffoldNavigator<SelectedConversation>? = null
        var coroutineScope: CoroutineScope? = null

        composeTestRule.setContent {
            coroutineScope = rememberCoroutineScope()
            val currentDirective = androidx.compose.runtime.remember { mutableStateOf(compactDirective) }
            directiveState = currentDirective
            navigator = rememberListDetailPaneScaffoldNavigator<SelectedConversation>(
                scaffoldDirective = currentDirective.value,
                initialDestinationHistory = listOf(
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                ),
            )
        }
        composeTestRule.waitForIdle()
        val nav = requireNotNull(navigator)
        val scope = requireNotNull(coroutineScope)

        val c1 = SelectedConversation.Mls("resize_c1")
        val c2 = SelectedConversation.Bluesky("resize_c2")

        // Navigate while in compact mode
        composeTestRule.runOnIdle { scope.launch { nav.navigateTo(ListDetailPaneScaffoldRole.Detail, c1) } }
        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle { scope.launch { nav.navigateTo(ListDetailPaneScaffoldRole.Detail, c2) } }
        composeTestRule.waitForIdle()

        assertEquals(c2, nav.currentDestination?.contentKey)
        assertEquals(PaneAdaptedValue.Hidden, nav.scaffoldValue[ListDetailPaneScaffoldRole.List])
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.Detail])

        // Dynamically resize to expanded (e.g. phone unfolded or rotated to tablet landscape)
        composeTestRule.runOnIdle {
            directiveState!!.value = expandedDirective
        }
        composeTestRule.waitForIdle()

        // Unwind in resized mode: c2 -> c1
        composeTestRule.runOnIdle { scope.launch { nav.navigateBack(BackNavigationBehavior.PopUntilContentChange) } }
        composeTestRule.waitForIdle()
        assertEquals(c1, nav.currentDestination?.contentKey)

        // Unwind: c1 -> List
        composeTestRule.runOnIdle { scope.launch { nav.navigateBack(BackNavigationBehavior.PopUntilContentChange) } }
        composeTestRule.waitForIdle()
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertNull(nav.currentDestination?.contentKey)
        assertFalse(nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
    }

    // =========================================================================
    // 7. Randomized 100-Step Push and Pop Fuzzer with Shadow Oracle Verification
    // =========================================================================

    @Test
    fun `randomized 100 step fuzzer matches shadow oracle stack state at every transition`() {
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
        val nav = requireNotNull(navigator)
        val scope = requireNotNull(coroutineScope)

        val random = Random(424242) // Seed for deterministic reproducibility
        // Shadow oracle: list of conversations currently in history
        val oracleStack = ArrayDeque<SelectedConversation>()
        val pool = (1..10).map { i ->
            if (i % 2 == 0) SelectedConversation.Mls("pool_mls_$i")
            else SelectedConversation.Bluesky("pool_bsky_$i")
        }

        for (step in 1..100) {
            val shouldPush = if (oracleStack.isEmpty()) true else random.nextDouble() < 0.65

            if (shouldPush) {
                // Select an item from the pool
                val item = pool[random.nextInt(pool.size)]
                composeTestRule.runOnIdle {
                    scope.launch {
                        nav.navigateTo(ListDetailPaneScaffoldRole.Detail, item)
                    }
                }
                composeTestRule.waitForIdle()

                // If pushing the same item consecutively, PopUntilContentChange will pop both together,
                // so oracle pushes item
                oracleStack.addLast(item)

                assertEquals("Step $step PUSH $item contentKey mismatch", item, nav.currentDestination?.contentKey)
                assertTrue("Step $step PUSH must allow navigateBack", nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
            } else {
                // POP
                val currentTop = oracleStack.last()
                // PopUntilContentChange pops until content is DIFFERENT from currentTop
                while (oracleStack.isNotEmpty() && oracleStack.last() == currentTop) {
                    oracleStack.removeLast()
                }

                composeTestRule.runOnIdle {
                    scope.launch {
                        nav.navigateBack(BackNavigationBehavior.PopUntilContentChange)
                    }
                }
                composeTestRule.waitForIdle()

                if (oracleStack.isEmpty()) {
                    assertEquals("Step $step POP to empty must be List", ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
                    assertNull("Step $step POP to empty must have null contentKey", nav.currentDestination?.contentKey)
                    assertFalse("Step $step POP to empty cannot navigateBack", nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
                } else {
                    assertEquals("Step $step POP contentKey mismatch", oracleStack.last(), nav.currentDestination?.contentKey)
                    assertTrue("Step $step POP with remaining items must allow navigateBack", nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
                }
            }
        }
    }

    // =========================================================================
    // 8. Empty Stack Back-Navigation Boundary Safety
    // =========================================================================

    @Test
    fun `empty stack back navigation when canNavigateBack is false preserves root destination under guarded dispatch`() {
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
        val nav = requireNotNull(navigator)
        val scope = requireNotNull(coroutineScope)

        // At root List, canNavigateBack must be false
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertNull(nav.currentDestination?.contentKey)
        assertFalse(nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))

        // Production guarded dispatch: if (canNavigateBack(...)) navigateBack(...)
        var navigatedBack = false
        composeTestRule.runOnIdle {
            scope.launch {
                if (nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange)) {
                    nav.navigateBack(BackNavigationBehavior.PopUntilContentChange)
                    navigatedBack = true
                }
            }
        }
        composeTestRule.waitForIdle()

        // Guard must have prevented popping root item
        assertFalse("Guard prevented invalid pop", navigatedBack)
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertNull(nav.currentDestination?.contentKey)
        assertFalse(nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
    }

    // =========================================================================
    // 9. Detail Pane onBack Parity Simulation
    // =========================================================================

    @Test
    fun `detail onBack logic delegates to onNavigateBack only when in single-pane and stack is exhausted`() {
        val compactDirective = calculatePaneScaffoldDirective(
            WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(360f, 800f), Posture()),
        )

        var navigator: ThreePaneScaffoldNavigator<SelectedConversation>? = null
        var coroutineScope: CoroutineScope? = null
        var onNavigateBackInvokedCount = 0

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
        val nav = requireNotNull(navigator)
        val scope = requireNotNull(coroutineScope)

        val isSinglePane = nav.scaffoldDirective.maxHorizontalPartitions == 1
        assertTrue(isSinglePane)

        val c1 = SelectedConversation.Mls("onback_c1")
        val c2 = SelectedConversation.Bluesky("onback_c2")

        composeTestRule.runOnIdle { scope.launch { nav.navigateTo(ListDetailPaneScaffoldRole.Detail, c1) } }
        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle { scope.launch { nav.navigateTo(ListDetailPaneScaffoldRole.Detail, c2) } }
        composeTestRule.waitForIdle()

        // Simulated onBack handler from ConversationAdaptiveScaffold.kt
        val simulateOnBack: () -> Unit = {
            scope.launch {
                if (nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange)) {
                    nav.navigateBack(BackNavigationBehavior.PopUntilContentChange)
                } else if (isSinglePane) {
                    onNavigateBackInvokedCount++
                }
            }
        }

        // Click 1: pops c2 -> c1 (onNavigateBack should NOT be called)
        composeTestRule.runOnIdle { simulateOnBack() }
        composeTestRule.waitForIdle()
        assertEquals(c1, nav.currentDestination?.contentKey)
        assertEquals(0, onNavigateBackInvokedCount)

        // Click 2: pops c1 -> List (onNavigateBack should NOT be called)
        composeTestRule.runOnIdle { simulateOnBack() }
        composeTestRule.waitForIdle()
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertNull(nav.currentDestination?.contentKey)
        assertEquals(0, onNavigateBackInvokedCount)

        // Click 3: stack is at List (canNavigateBack is false), so isSinglePane triggers onNavigateBack()!
        composeTestRule.runOnIdle { simulateOnBack() }
        composeTestRule.waitForIdle()
        assertEquals(1, onNavigateBackInvokedCount)
    }
}
