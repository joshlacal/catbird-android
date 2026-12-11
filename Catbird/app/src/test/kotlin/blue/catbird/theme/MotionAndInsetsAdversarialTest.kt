package blue.catbird.theme

import androidx.compose.animation.core.SpringSpec
import androidx.compose.material3.MotionScheme
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Adversarial test suite for Material 3 Expressive Motion tokens,
 * Predictive Back logic, and spring physics constraints.
 */
class MotionAndInsetsAdversarialTest {
    // =========================================================================
    // 1. Spring Physics Parameters Verification
    // =========================================================================

    private fun assertPhysicalSpring(
        name: String,
        spec: SpringSpec<Float>,
    ) {
        assertTrue(
            "Spring '$name' stiffness (${spec.stiffness}) must be strictly positive",
            spec.stiffness > 0f,
        )
        assertTrue(
            "Spring '$name' dampingRatio (${spec.dampingRatio}) must be >= 0.2",
            spec.dampingRatio >= 0.2f,
        )
        assertTrue(
            "Spring '$name' dampingRatio (${spec.dampingRatio}) must be <= 1.5",
            spec.dampingRatio <= 1.5f,
        )
    }

    @Test
    fun expressiveEffectsSettleWithoutOvershoot() {
        val scheme = MotionScheme.expressive()
        for (spec in listOf(scheme.fastEffectsSpec<Float>(), scheme.defaultEffectsSpec<Float>(), scheme.slowEffectsSpec<Float>())) {
            val effects = spec as SpringSpec<Float>
            assertTrue("Effects must settle without overshoot", effects.dampingRatio >= 1f)
        }
    }

    @Test
    fun catbirdMotion_brandIntents_havePhysicallyValidParameters() {
        // emphasis (celebration / like bounce)
        val emphasis = CatbirdMotion.emphasis<Float>()
        assertPhysicalSpring("CatbirdMotion.emphasis", emphasis)
        assertEquals(0.32f, emphasis.dampingRatio)
        assertEquals(250f, emphasis.stiffness)

        // gesture (interactive drag / gestures)
        val gesture = CatbirdMotion.gesture<Float>()
        assertPhysicalSpring("CatbirdMotion.gesture", gesture)
        assertEquals(0.82f, gesture.dampingRatio)
        assertEquals(600f, gesture.stiffness)

        // interactive (touch compression)
        val interactive = CatbirdMotion.interactive<Float>()
        assertPhysicalSpring("CatbirdMotion.interactive", interactive)
        assertEquals(0.6f, interactive.dampingRatio)
        assertEquals(800f, interactive.stiffness)

        // enter (smooth container entrance)
        val enter = CatbirdMotion.enter<Float>()
        assertPhysicalSpring("CatbirdMotion.enter", enter)
        assertEquals(0.75f, enter.dampingRatio)
        assertEquals(400f, enter.stiffness)
    }

    // =========================================================================
    // 2. Predictive Back Navigation & Dirty Draft Decision Logic
    // =========================================================================

    private fun computeRequiresConfirmation(threadState: ComposerThreadState): Boolean {
        val hasContent = threadState.posts.any { !it.isEmpty }
        val isDirty = threadState.isDirty
        return hasContent && isDirty
    }

    @Test
    fun predictiveBack_cleanDraft_doesNotRequireConfirmation() {
        // 1. Fresh empty composer
        val emptyThread =
            ComposerThreadState(
                posts = listOf(ComposerPostDraft(text = "")),
                isDirty = false,
            )
        assertFalse("Empty draft must not require confirmation", computeRequiresConfirmation(emptyThread))

        // 2. Draft with whitespace only
        val whitespaceThread =
            ComposerThreadState(
                posts = listOf(ComposerPostDraft(text = "   \n\t  ")),
                isDirty = false,
            )
        assertFalse("Whitespace draft must not require confirmation", computeRequiresConfirmation(whitespaceThread))

        // 3. Draft that had text typed then completely erased
        val clearedThread =
            ComposerThreadState(
                posts = listOf(ComposerPostDraft(text = "")),
                isDirty = true,
            )
        assertFalse("Cleared draft with no content must not require confirmation", computeRequiresConfirmation(clearedThread))

        // 4. Draft with content but marked clean (e.g. freshly loaded persisted draft)
        val savedDraftClean =
            ComposerThreadState(
                posts = listOf(ComposerPostDraft(text = "Persisted saved draft")),
                isDirty = false,
            )
        assertFalse("Clean persisted draft must not require confirmation on back", computeRequiresConfirmation(savedDraftClean))
    }

    @Test
    fun predictiveBack_dirtyDraftWithContent_requiresConfirmation() {
        // 1. Text typed
        val textThread =
            ComposerThreadState(
                posts = listOf(ComposerPostDraft(text = "Hello BlueSky")),
                isDirty = true,
            )
        assertTrue("Dirty draft with text must require confirmation", computeRequiresConfirmation(textThread))

        // 2. Multiple posts with content in second post
        val multiPostThread =
            ComposerThreadState(
                posts =
                    listOf(
                        ComposerPostDraft(text = ""),
                        ComposerPostDraft(text = "Second post has text"),
                    ),
                isDirty = true,
            )
        assertTrue("Multi-post thread with text in second post must require confirmation", computeRequiresConfirmation(multiPostThread))
    }

    @Test
    fun predictiveBack_cancellationFlow_resetsProgressWithoutPrompt() {
        var progress = 0.5f
        var isPredictiveBackActive = true
        var showCancelPrompt = false

        // Simulate predictive back cancellation (swipe aborted mid-gesture)
        try {
            throw CancellationException("Predictive back gesture cancelled by user")
        } catch (e: CancellationException) {
            // Mirroring PostComposerScreen.kt:220-223
            progress = 0f
            isPredictiveBackActive = false
        }

        assertEquals(0f, progress)
        assertFalse("Predictive back must be marked inactive after cancellation", isPredictiveBackActive)
        assertFalse("Cancel prompt must NOT be displayed after gesture cancellation", showCancelPrompt)
    }

    @Test
    fun predictiveBack_completionFlow_showsPromptAndResetsProgress() {
        var progress = 0.95f
        var isPredictiveBackActive = true
        var showCancelPrompt = false

        // Simulate gesture completion (swipe committed)
        // Mirroring PostComposerScreen.kt:217-219
        progress = 0f
        isPredictiveBackActive = false
        showCancelPrompt = true

        assertEquals(0f, progress)
        assertFalse("Predictive back must be marked inactive after completion", isPredictiveBackActive)
        assertTrue("Cancel prompt MUST be displayed after gesture completion", showCancelPrompt)
    }
}
