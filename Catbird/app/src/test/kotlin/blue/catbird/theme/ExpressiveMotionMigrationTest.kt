package blue.catbird.theme

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import blue.catbird.data.chat.TypingIndicatorState
import blue.catbird.feature.chat.components.TypingIndicatorBubble
import blue.catbird.ui.components.loadingPulse
import blue.catbird.ui.delight.LocalReduceMotionOverride
import blue.catbird.ui.feed.LoadLatestPill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
)
class ExpressiveMotionMigrationTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `CatbirdMotion accessors resolve expressive SpringSpecs normally and linear TweenSpecs under Reduce Motion`() {
        val normalSpecs = mutableMapOf<String, FiniteAnimationSpec<Float>>()
        val reducedSpecs = mutableMapOf<String, FiniteAnimationSpec<Float>>()

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionOverride provides false) {
                CatbirdTheme {
                    normalSpecs["spatialFast"] = CatbirdMotion.spatialFast()
                    normalSpecs["spatialDefault"] = CatbirdMotion.spatialDefault()
                    normalSpecs["spatialSlow"] = CatbirdMotion.spatialSlow()
                    normalSpecs["effectsFast"] = CatbirdMotion.effectsFast()
                    normalSpecs["effectsDefault"] = CatbirdMotion.effectsDefault()
                    normalSpecs["effectsSlow"] = CatbirdMotionSpecs.effectsSlow()
                }
            }
            CompositionLocalProvider(LocalReduceMotionOverride provides true) {
                CatbirdTheme {
                    reducedSpecs["spatialFast"] = CatbirdMotion.spatialFast()
                    reducedSpecs["spatialDefault"] = CatbirdMotion.spatialDefault()
                    reducedSpecs["spatialSlow"] = CatbirdMotion.spatialSlow()
                    reducedSpecs["effectsFast"] = CatbirdMotion.effectsFast()
                    reducedSpecs["effectsDefault"] = CatbirdMotion.effectsDefault()
                    reducedSpecs["effectsSlow"] = CatbirdMotionSpecs.effectsSlow()
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(6, normalSpecs.size)
        normalSpecs.forEach { (name, spec) ->
            assertTrue("Expected SpringSpec for normal $name, got $spec", spec is SpringSpec)
        }
        for (effectsName in listOf("effectsFast", "effectsDefault", "effectsSlow")) {
            val spring = normalSpecs.getValue(effectsName) as SpringSpec<Float>
            assertTrue("$effectsName must not overshoot (damping >= 1)", spring.dampingRatio >= 1f)
        }

        assertEquals(6, reducedSpecs.size)
        reducedSpecs.forEach { (name, spec) ->
            assertTrue("Expected TweenSpec for reduced-motion $name, got $spec", spec is TweenSpec)
        }
        assertTrue(CatbirdMotionSpecs.specFor<Float>(CatbirdMotionIntent.GESTURE, reduceMotion = true) is SnapSpec)
    }

    @Test
    fun `CatbirdMotion impulse and ambientPulse produce bounded specs`() {
        val impulse = CatbirdMotionSpecs.impulse<Float>(durationMillis = 65)
        assertEquals(65, impulse.durationMillis)

        val pulse = CatbirdMotionSpecs.ambientPulse<Float>(durationMillis = CatbirdDurations.TYPING_PULSE, delayMillis = 200)
        assertEquals(RepeatMode.Reverse, pulse.repeatMode)
    }

    @Test
    fun `TypingIndicatorBubble and loadingPulse render cleanly without infinite frames under Reduce Motion`() {
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionOverride provides true) {
                CatbirdTheme {
                    Box(modifier = Modifier.size(48.dp).loadingPulse().testTag("pulse_box"))
                    TypingIndicatorBubble(
                        typingState = TypingIndicatorState.SingleUser(userDid = "did:plc:alice", displayName = "Alice"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pulse_box").assertIsDisplayed()
        composeRule.onNodeWithText("Alice is typing").assertIsDisplayed()
    }

    @Test
    fun `LoadLatestPill and stepContentTransform render under normal and Reduce Motion`() {
        var step by mutableStateOf(0)
        var reduceMotion by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionOverride provides reduceMotion) {
                CatbirdTheme {
                    LoadLatestPill(visible = true, hasNewPosts = true, onClick = {})
                    val forward = CatbirdMotionTransitions.stepContentTransform(forward = true)
                    val backward = CatbirdMotionTransitions.stepContentTransform(forward = false)
                    if (reduceMotion) {
                        assertNull(forward.sizeTransform)
                        assertNull(backward.sizeTransform)
                    }
                    AnimatedContent(
                        targetState = step,
                        transitionSpec = { if (targetState >= initialState) forward else backward },
                        label = "test_step",
                    ) { current ->
                        Text("Step $current")
                    }
                }
            }
        }

        composeRule.onNodeWithText("Load new posts").assertIsDisplayed()
        composeRule.onNodeWithText("Step 0").assertIsDisplayed()

        step = 1
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Step 1").assertIsDisplayed()

        reduceMotion = true
        step = 0
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Step 0").assertIsDisplayed()
    }
}
