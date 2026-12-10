package blue.catbird.ui.delight

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.HapticFeedbackController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class CatbirdBirdCompanionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private class RecordingFeedback :
        CatbirdFeedback(
            birdVoice = null,
            isHapticsEnabled = { false },
            hapticPerformer = { _, _, _ -> },
            purrPerformer = { _, _ -> },
        ) {
        val playedMoments = mutableListOf<FeedbackMoment>()
        val preferredPeeps = mutableListOf<BirdSound?>()
        var purrCount = 0

        override fun play(
            moment: FeedbackMoment,
            view: View?,
            hapticHelper: HapticFeedbackController?,
            preferredPeep: BirdSound?,
        ): BirdSound? {
            playedMoments.add(moment)
            preferredPeeps.add(preferredPeep)
            return preferredPeep ?: moment.sound
        }

        override fun performPetPurr(
            view: View?,
            hapticHelper: HapticFeedbackController?,
        ) {
            purrCount += 1
        }
    }

    @Test
    fun spritePoseCatalog_matchesCanonicalBlenderResourceNames() {
        assertEquals(
            listOf(
                "bird_companion_rest",
                "bird_companion_blink",
                "bird_companion_curious",
                "bird_companion_thinking",
                "bird_companion_sleepy",
                "bird_companion_happy",
                "bird_companion_chirp",
            ),
            BirdSpritePose.entries.map { it.resourceName },
        )
    }

    @Test
    fun pokeTracker_escalatesOnThreeRapidTapsWithin1200msAndEnforcesCooldown() {
        val tracker = BirdPokeTracker()

        assertEquals(PokeOutcome.SINGLE_POKE, tracker.registerTap(1_000L))
        assertEquals(PokeOutcome.SINGLE_POKE, tracker.registerTap(1_400L))
        assertEquals(PokeOutcome.ESCALATED_DOUBLE_HOP, tracker.registerTap(2_100L))

        // Immediate follow-up taps within 4s cooldown stay single pokes.
        assertEquals(PokeOutcome.SINGLE_POKE, tracker.registerTap(2_300L))
        assertEquals(PokeOutcome.SINGLE_POKE, tracker.registerTap(2_500L))
        assertEquals(PokeOutcome.SINGLE_POKE, tracker.registerTap(2_700L))

        // After cooldown expires, 3 quick taps escalate again.
        assertEquals(PokeOutcome.SINGLE_POKE, tracker.registerTap(6_200L))
        assertEquals(PokeOutcome.SINGLE_POKE, tracker.registerTap(6_500L))
        assertEquals(PokeOutcome.ESCALATED_DOUBLE_HOP, tracker.registerTap(7_000L))
    }

    @Test
    fun pokeTracker_doesNotEscalateWhenTapsSpanMoreThan1200ms() {
        val tracker = BirdPokeTracker()

        assertEquals(PokeOutcome.SINGLE_POKE, tracker.registerTap(1_000L))
        assertEquals(PokeOutcome.SINGLE_POKE, tracker.registerTap(1_700L))
        assertEquals(PokeOutcome.SINGLE_POKE, tracker.registerTap(2_400L))
    }

    @Test
    fun petClassifier_triggersOnTopHalfHorizontalRubAndIgnoresBottomHalf() {
        val classifier = BirdPetClassifier()
        val box = 200f

        // Bottom-half drags must never enter petting.
        val bottomMove1 = classifier.onHorizontalDrag(x = 80f, y = 160f, dx = 40f, boxSizePx = box, nowMs = 1_000L)
        val bottomMove2 = classifier.onHorizontalDrag(x = 120f, y = 160f, dx = -50f, boxSizePx = box, nowMs = 1_100L)
        assertFalse(bottomMove1.isPetting)
        assertFalse(bottomMove2.isPetting)
        assertFalse(classifier.onRelease().shouldReleasePeep)

        // Top-half back-and-forth rub enters petting with purr pulse and lean.
        val top1 = classifier.onHorizontalDrag(x = 120f, y = 40f, dx = 35f, boxSizePx = box, nowMs = 2_000L)
        assertFalse(top1.isPetting)
        val top2 = classifier.onHorizontalDrag(x = 85f, y = 40f, dx = -35f, boxSizePx = box, nowMs = 2_080L)
        assertTrue(top2.isPetting)
        assertTrue(top2.enteredPetting)
        assertTrue(top2.purrPulse)

        // Next stroke within 140ms suppresses purr; after 140ms fires another purr.
        val top3 = classifier.onHorizontalDrag(x = 115f, y = 40f, dx = 30f, boxSizePx = box, nowMs = 2_150L)
        assertTrue(top3.isPetting)
        assertFalse(top3.purrPulse)
        val top4 = classifier.onHorizontalDrag(x = 140f, y = 40f, dx = 25f, boxSizePx = box, nowMs = 2_250L)
        assertTrue(top4.purrPulse)
        assertTrue(top4.leanFraction > 0f)

        val release = classifier.onRelease()
        assertTrue(release.wasPetting)
        assertTrue(release.shouldReleasePeep)
    }

    @Test
    fun resolveBirdSpritePose_strictlyPinsRestUnderReduceMotion() {
        assertEquals(
            BirdSpritePose.REST,
            resolveBirdSpritePose(
                reduceMotion = true,
                mood = BirdMood.CURIOUS,
                isChirping = true,
                isPetting = true,
                isHappyPulse = true,
                isBlinking = true,
                isAutoSleepy = true,
            ),
        )
    }

    @Test
    fun resolveBirdSpritePose_followsExpressionPrecedenceWhenMotionEnabled() {
        assertEquals(
            BirdSpritePose.CHIRP,
            resolveBirdSpritePose(false, BirdMood.SLEEPY, true, true, false, true, true),
        )
        assertEquals(
            BirdSpritePose.HAPPY,
            resolveBirdSpritePose(false, BirdMood.NEUTRAL, false, true, false, true, true),
        )
        assertEquals(
            BirdSpritePose.BLINK,
            resolveBirdSpritePose(false, BirdMood.CURIOUS, false, false, false, true, false),
        )
        assertEquals(
            BirdSpritePose.SLEEPY,
            resolveBirdSpritePose(false, BirdMood.NEUTRAL, false, false, false, false, true),
        )
        assertEquals(
            BirdSpritePose.CURIOUS,
            resolveBirdSpritePose(false, BirdMood.CURIOUS, false, false, false, false, false),
        )
        assertEquals(
            BirdSpritePose.THINKING,
            resolveBirdSpritePose(false, BirdMood.THINKING, false, false, false, false, false),
        )
    }

    @Test
    fun companion_allocates1Point4xOverhangStageAndHidesFromTalkBack() {
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionOverride provides true) {
                CatbirdTheme {
                    CatbirdBirdCompanion(
                        size = 72.dp,
                        role = BirdRole.COMPANION,
                        mood = BirdMood.CURIOUS,
                        modifier = Modifier.testTag("companion_bird"),
                    )
                }
            }
        }

        val node = composeRule.onNodeWithTag("companion_bird")
        node.assertWidthIsEqualTo(72.dp * BirdCompanionDefaults.STAGE_SCALE)
        node.assertHeightIsEqualTo(72.dp * BirdCompanionDefaults.STAGE_SCALE)

        // Companion must be completely silent to TalkBack (no contentDescription, text, or click).
        node.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
        node.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Text))
        node.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }

    @Test
    fun loadingRole_announcesLoadingToTalkBack() {
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionOverride provides true) {
                CatbirdTheme {
                    CatbirdBirdCompanion(
                        size = 64.dp,
                        role = BirdRole.LOADING,
                        mood = BirdMood.THINKING,
                    )
                }
            }
        }

        composeRule.onNodeWithContentDescription("Loading").assertExists()
    }

    @Test
    fun reduceMotion_locksStaticRestPoseAndDisablesPokeAndPetting() {
        val feedback = RecordingFeedback()
        val observedPoses = mutableListOf<BirdSpritePose>()
        var pokeCallbackCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionOverride provides true,
                LocalCatbirdFeedback provides feedback,
            ) {
                CatbirdTheme {
                    CatbirdBirdCompanionInternal(
                        size = 72.dp,
                        role = BirdRole.COMPANION,
                        mood = BirdMood.CURIOUS,
                        onPoke = { pokeCallbackCount += 1 },
                        onPoseChanged = { observedPoses.add(it) },
                        modifier = Modifier.testTag("reduced_bird"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(listOf(BirdSpritePose.REST), observedPoses)

        composeRule.onNodeWithTag("reduced_bird").performTouchInput { click() }
        composeRule.waitForIdle()

        assertEquals(0, pokeCallbackCount)
        assertTrue(feedback.playedMoments.isEmpty())
        assertEquals(listOf(BirdSpritePose.REST), observedPoses)
    }

    @Test
    fun systemAnimatorScaleZero_isDetectedAsReduceMotion() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        assertTrue(isSystemReduceMotionEnabled(context))

        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        assertFalse(isSystemReduceMotionEnabled(context))
    }

    @Test
    fun poke_playsBirdPokeFeedbackChirpsAndEscalatesAfterThreeQuickTaps() {
        val feedback = RecordingFeedback()
        val observedPoses = mutableListOf<BirdSpritePose>()
        var pokeCallbacks = 0
        var escalatedCount = 0
        var fakeClockMs = 5_000L

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionOverride provides false,
                LocalCatbirdFeedback provides feedback,
            ) {
                CatbirdTheme {
                    CatbirdBirdCompanionInternal(
                        size = 72.dp,
                        role = BirdRole.COMPANION,
                        mood = BirdMood.NEUTRAL,
                        onPoke = { pokeCallbacks += 1 },
                        nowMsProvider = { fakeClockMs },
                        onPoseChanged = { observedPoses.add(it) },
                        onEscalatedDoubleHop = { escalatedCount += 1 },
                        modifier = Modifier.testTag("poke_bird"),
                    )
                }
            }
        }

        composeRule.mainClock.advanceTimeBy(200L)
        composeRule.onNodeWithTag("poke_bird").performTouchInput { click() }
        composeRule.mainClock.advanceTimeBy(50L)

        assertEquals(1, pokeCallbacks)
        assertEquals(listOf(FeedbackMoment.BIRD_POKE), feedback.playedMoments)
        assertTrue("Expected CHIRP pose on tap, got $observedPoses", BirdSpritePose.CHIRP in observedPoses)
        assertEquals(0, escalatedCount)

        // Second and third taps within 1.2s escalate into a double-hop preferring PEEP_3.
        fakeClockMs += 300L
        composeRule.onNodeWithTag("poke_bird").performTouchInput { click() }
        fakeClockMs += 300L
        composeRule.onNodeWithTag("poke_bird").performTouchInput { click() }
        composeRule.mainClock.advanceTimeBy(100L)

        assertEquals(3, pokeCallbacks)
        assertEquals(1, escalatedCount)
        assertEquals(3, feedback.playedMoments.size)
        assertEquals(BirdSound.PEEP_3, feedback.preferredPeeps.last())
    }

    @Test
    fun crownPetting_transitionsToHappyFiresPurrAndPeepsOnRelease() {
        val feedback = RecordingFeedback()
        val observedPoses = mutableListOf<BirdSpritePose>()
        var fakeClockMs = 10_000L

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionOverride provides false,
                LocalCatbirdFeedback provides feedback,
            ) {
                CatbirdTheme {
                    CatbirdBirdCompanionInternal(
                        size = 72.dp,
                        role = BirdRole.COMPANION,
                        mood = BirdMood.NEUTRAL,
                        nowMsProvider = { fakeClockMs },
                        onPoseChanged = { observedPoses.add(it) },
                        modifier = Modifier.testTag("pet_bird"),
                    )
                }
            }
        }

        composeRule.mainClock.advanceTimeBy(200L)
        composeRule.onNodeWithTag("pet_bird").performTouchInput {
            val crownY = height * 0.28f
            down(Offset(width * 0.25f, crownY))
            fakeClockMs += 60L
            moveTo(Offset(width * 0.72f, crownY))
            fakeClockMs += 160L
            moveTo(Offset(width * 0.28f, crownY))
            fakeClockMs += 160L
            moveTo(Offset(width * 0.68f, crownY))
        }
        composeRule.mainClock.advanceTimeBy(50L)

        assertTrue("Expected HAPPY pose while petting, got $observedPoses", BirdSpritePose.HAPPY in observedPoses)
        assertTrue("Expected at least one haptic purr pulse while petting", feedback.purrCount >= 1)

        composeRule.onNodeWithTag("pet_bird").performTouchInput { up() }
        composeRule.mainClock.advanceTimeBy(50L)

        assertEquals(listOf(FeedbackMoment.BIRD_POKE), feedback.playedMoments)
        assertTrue("Expected CHIRP pose on petting release, got $observedPoses", BirdSpritePose.CHIRP in observedPoses)
    }

    @Test
    fun idleCompanion_entersSleepyAfterDelayAndWakesOnTouch() {
        val feedback = RecordingFeedback()
        val observedPoses = mutableListOf<BirdSpritePose>()

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionOverride provides false,
                LocalCatbirdFeedback provides feedback,
            ) {
                CatbirdTheme {
                    CatbirdBirdCompanionInternal(
                        size = 72.dp,
                        role = BirdRole.COMPANION,
                        mood = BirdMood.NEUTRAL,
                        sleepyDelayMs = 1_000L,
                        onPoseChanged = { observedPoses.add(it) },
                        modifier = Modifier.testTag("sleepy_bird"),
                    )
                }
            }
        }

        composeRule.mainClock.advanceTimeBy(1_200L)
        assertTrue("Expected SLEEPY pose after idle delay, got $observedPoses", BirdSpritePose.SLEEPY in observedPoses)

        composeRule.onNodeWithTag("sleepy_bird").performTouchInput { click() }
        composeRule.mainClock.advanceTimeBy(400L)
        assertEquals(BirdSpritePose.REST, observedPoses.last())
    }

    @Test
    fun rapidFourthTapAfterEscalation_doesNotStrandHappyPulse() {
        val feedback = RecordingFeedback()
        val observedPoses = mutableListOf<BirdSpritePose>()
        var fakeClockMs = 5_000L

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionOverride provides false,
                LocalCatbirdFeedback provides feedback,
            ) {
                CatbirdTheme {
                    CatbirdBirdCompanionInternal(
                        size = 72.dp,
                        role = BirdRole.COMPANION,
                        mood = BirdMood.NEUTRAL,
                        nowMsProvider = { fakeClockMs },
                        onPoseChanged = { observedPoses.add(it) },
                        modifier = Modifier.testTag("rapid_fourth_bird"),
                    )
                }
            }
        }

        composeRule.mainClock.advanceTimeBy(200L)
        repeat(3) {
            composeRule.onNodeWithTag("rapid_fourth_bird").performTouchInput { click() }
            fakeClockMs += 200L
        }
        composeRule.mainClock.advanceTimeBy(100L)

        // Rapid 4th tap within HAPPY_PULSE_DURATION_MS during the 4s cooldown must not strand HAPPY.
        composeRule.onNodeWithTag("rapid_fourth_bird").performTouchInput { click() }
        composeRule.mainClock.advanceTimeBy(800L)

        assertEquals(4, feedback.playedMoments.size)
        assertEquals(BirdSpritePose.REST, observedPoses.last())
    }

    @Test
    fun cancelledPettingMidRub_resetsPettingStateWithoutReleasePeep() {
        val feedback = RecordingFeedback()
        val observedPoses = mutableListOf<BirdSpritePose>()
        var fakeClockMs = 10_000L

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionOverride provides false,
                LocalCatbirdFeedback provides feedback,
            ) {
                CatbirdTheme {
                    CatbirdBirdCompanionInternal(
                        size = 72.dp,
                        role = BirdRole.COMPANION,
                        mood = BirdMood.NEUTRAL,
                        nowMsProvider = { fakeClockMs },
                        onPoseChanged = { observedPoses.add(it) },
                        modifier = Modifier.testTag("cancel_pet_bird"),
                    )
                }
            }
        }

        composeRule.mainClock.advanceTimeBy(200L)
        composeRule.onNodeWithTag("cancel_pet_bird").performTouchInput {
            val crownY = height * 0.28f
            down(Offset(width * 0.25f, crownY))
            fakeClockMs += 60L
            moveTo(Offset(width * 0.72f, crownY))
            fakeClockMs += 160L
            moveTo(Offset(width * 0.28f, crownY))
        }
        composeRule.mainClock.advanceTimeBy(50L)
        assertTrue("Expected HAPPY pose while petting, got $observedPoses", BirdSpritePose.HAPPY in observedPoses)

        composeRule.onNodeWithTag("cancel_pet_bird").performTouchInput { cancel() }
        composeRule.mainClock.advanceTimeBy(200L)

        assertEquals(BirdSpritePose.REST, observedPoses.last())
        assertTrue("Cancelled petting must not fire release peep", feedback.playedMoments.isEmpty())
    }

    @Test
    fun cancelledOrConsumedRelease_doesNotFirePhantomPoke() {
        val feedback = RecordingFeedback()
        var pokeCallbacks = 0

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionOverride provides false,
                LocalCatbirdFeedback provides feedback,
            ) {
                CatbirdTheme {
                    CatbirdBirdCompanionInternal(
                        size = 72.dp,
                        role = BirdRole.COMPANION,
                        mood = BirdMood.NEUTRAL,
                        onPoke = { pokeCallbacks += 1 },
                        modifier = Modifier.testTag("cancel_tap_bird"),
                    )
                }
            }
        }

        composeRule.mainClock.advanceTimeBy(200L)
        composeRule.onNodeWithTag("cancel_tap_bird").performTouchInput {
            down(center)
            cancel()
        }
        composeRule.mainClock.advanceTimeBy(100L)

        assertEquals(0, pokeCallbacks)
        assertTrue(feedback.playedMoments.isEmpty())
    }

    @Test
    fun consumedRelease_doesNotFirePhantomPokeOrPeep() {
        val motionState = BirdCompanionMotionState()
        var directPoke = 0
        var directPeep = 0
        val consumedUp =
            PointerInputChange(
                id = PointerId(1L),
                uptimeMillis = 100L,
                position = Offset(20f, 20f),
                pressed = false,
                pressure = 0f,
                previousUptimeMillis = 80L,
                previousPosition = Offset(20f, 20f),
                previousPressed = true,
                isInitiallyConsumed = true,
            )
        BirdGestureHandler.handleRelease(
            change = consumedUp,
            lockedAxis = BirdGestureHandler.Axis.NONE,
            motionState = motionState,
            callbacks =
                BirdGestureCallbacks(
                    onPoke = { directPoke += 1 },
                    onWake = {},
                    onPurr = {},
                    onPetReleasePeep = { directPeep += 1 },
                    nowMs = { 100L },
                ),
        )
        assertEquals(0, directPoke)
        assertEquals(0, directPeep)
        assertFalse(motionState.isPetting)
    }

    @Test
    fun idleBreathing_doesNotRecomposeEveryFrame() {
        // Stitch insight 103f8896: breathing/posture values are read in graphicsLayer, not composition.
        var recompositions = 0
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionOverride provides false,
                LocalCatbirdFeedback provides RecordingFeedback(),
            ) {
                CatbirdTheme {
                    CatbirdBirdCompanionInternal(
                        size = 72.dp,
                        role = BirdRole.COMPANION,
                        mood = BirdMood.NEUTRAL,
                        sleepyDelayMs = 60_000L,
                        onRecomposed = { recompositions += 1 },
                    )
                }
            }
        }
        // Let the greet hop settle; the first organic blink is >= 3.2 s away.
        composeRule.mainClock.advanceTimeBy(1_000L)
        val before = recompositions
        // ~2 s of idle breathing = ~120 frames; every frame used to recompose the subtree.
        composeRule.mainClock.advanceTimeBy(2_000L)
        val idleRecompositions = recompositions - before
        assertTrue("Expected no per-frame recomposition, got $idleRecompositions", idleRecompositions <= 2)
    }
}
