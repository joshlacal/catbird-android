package blue.catbird.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import blue.catbird.theme.AccentColor
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.CatbirdDarkScheme
import blue.catbird.theme.CatbirdLightScheme
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.TrueBlackScheme
import blue.catbird.theme.withAccent
import blue.catbird.theme.withSystemContrast
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
class CatbirdPullToRefreshBoxTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun reduceMotionFalse_rendersExpressiveLoadingIndicator() {
        composeTestRule.setContent {
            CatbirdTheme {
                CompositionLocalProvider(
                    LocalAccessibilityPreferences provides AccessibilityPreferences(reduceMotion = false),
                ) {
                    CatbirdPullToRefreshBox(
                        isRefreshing = true,
                        onRefresh = {},
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Text("Feed content")
                        }
                    }
                }
            }
        }

        composeTestRule
            .onNodeWithTag(CATBIRD_PULL_TO_REFRESH_EXPRESSIVE_INDICATOR_TAG)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(CATBIRD_PULL_TO_REFRESH_REDUCED_MOTION_INDICATOR_TAG)
            .assertDoesNotExist()
    }

    @Test
    fun reduceMotionTrue_rendersStaticReducedMotionIndicator() {
        composeTestRule.setContent {
            CatbirdTheme {
                CompositionLocalProvider(
                    LocalAccessibilityPreferences provides AccessibilityPreferences(reduceMotion = true),
                ) {
                    CatbirdPullToRefreshBox(
                        isRefreshing = true,
                        onRefresh = {},
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Text("Feed content")
                        }
                    }
                }
            }
        }

        composeTestRule
            .onNodeWithTag(CATBIRD_PULL_TO_REFRESH_REDUCED_MOTION_INDICATOR_TAG)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(CATBIRD_PULL_TO_REFRESH_EXPRESSIVE_INDICATOR_TAG)
            .assertDoesNotExist()
    }

    @Test
    fun crossingThreshold_firesHapticOncePerPull() {
        val recordedHaptics = mutableListOf<HapticFeedbackType>()
        val recorder =
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    recordedHaptics += hapticFeedbackType
                }
            }
        val pullState = PullToRefreshState()

        composeTestRule.setContent {
            CatbirdTheme {
                CompositionLocalProvider(
                    LocalAccessibilityPreferences provides AccessibilityPreferences(hapticsDisabled = false),
                    LocalHapticFeedback provides recorder,
                ) {
                    CatbirdPullToRefreshBox(
                        isRefreshing = false,
                        onRefresh = {},
                        state = pullState,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Text("Feed content")
                    }
                }
            }
        }

        composeTestRule.waitForIdle()
        assertEquals(0, recordedHaptics.size)

        runBlocking { pullState.snapTo(0.5f) }
        composeTestRule.waitForIdle()
        assertEquals(0, recordedHaptics.size)

        runBlocking { pullState.snapTo(1.0f) }
        composeTestRule.waitForIdle()
        assertEquals(listOf(HapticFeedbackType.TextHandleMove), recordedHaptics)

        runBlocking { pullState.snapTo(1.35f) }
        composeTestRule.waitForIdle()
        assertEquals(1, recordedHaptics.size)

        runBlocking { pullState.snapTo(0.4f) }
        composeTestRule.waitForIdle()
        assertEquals(1, recordedHaptics.size)

        runBlocking { pullState.snapTo(1.1f) }
        composeTestRule.waitForIdle()
        assertEquals(2, recordedHaptics.size)
    }

    @Test
    fun crossingThreshold_withHapticsDisabled_doesNotFireHaptic() {
        val recordedHaptics = mutableListOf<HapticFeedbackType>()
        val recorder =
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    recordedHaptics += hapticFeedbackType
                }
            }
        val pullState = PullToRefreshState()

        composeTestRule.setContent {
            CatbirdTheme {
                CompositionLocalProvider(
                    LocalAccessibilityPreferences provides AccessibilityPreferences(hapticsDisabled = true),
                    LocalHapticFeedback provides recorder,
                ) {
                    CatbirdPullToRefreshBox(
                        isRefreshing = false,
                        onRefresh = {},
                        state = pullState,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Text("Feed content")
                    }
                }
            }
        }

        composeTestRule.waitForIdle()
        runBlocking { pullState.snapTo(1.2f) }
        composeTestRule.waitForIdle()
        assertEquals(0, recordedHaptics.size)
    }

    @Test
    fun initialLoadingTrue_suppressesRefreshIndicatorEvenWhenIsRefreshingTrue() {
        composeTestRule.setContent {
            CatbirdTheme {
                CompositionLocalProvider(
                    LocalAccessibilityPreferences provides AccessibilityPreferences(reduceMotion = false),
                ) {
                    CatbirdPullToRefreshBox(
                        isRefreshing = true,
                        isInitialLoading = true,
                        onRefresh = {},
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Text("Initial loading skeleton")
                    }
                }
            }
        }

        composeTestRule
            .onNodeWithTag(CATBIRD_PULL_TO_REFRESH_EXPRESSIVE_INDICATOR_TAG)
            .assertDoesNotExist()
        composeTestRule
            .onNodeWithTag(CATBIRD_PULL_TO_REFRESH_REDUCED_MOTION_INDICATOR_TAG)
            .assertDoesNotExist()
    }

    @Test
    fun disabledPull_suppressesHapticAndIndicatorWhenPulled() {
        val recordedHaptics = mutableListOf<HapticFeedbackType>()
        val recorder =
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    recordedHaptics += hapticFeedbackType
                }
            }
        val pullState = PullToRefreshState()

        composeTestRule.setContent {
            CatbirdTheme {
                CompositionLocalProvider(
                    LocalAccessibilityPreferences provides AccessibilityPreferences(hapticsDisabled = false),
                    LocalHapticFeedback provides recorder,
                ) {
                    CatbirdPullToRefreshBox(
                        isRefreshing = false,
                        enabled = false,
                        onRefresh = {},
                        state = pullState,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Text("Disabled content")
                    }
                }
            }
        }

        composeTestRule.waitForIdle()
        runBlocking { pullState.snapTo(1.2f) }
        composeTestRule.waitForIdle()

        assertEquals(0, recordedHaptics.size)
        composeTestRule
            .onNodeWithTag(CATBIRD_PULL_TO_REFRESH_EXPRESSIVE_INDICATOR_TAG)
            .assertDoesNotExist()
    }

    @Test
    fun initialLoadingPull_suppressesHapticAndIndicatorWhenPulled() {
        val recordedHaptics = mutableListOf<HapticFeedbackType>()
        val recorder =
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    recordedHaptics += hapticFeedbackType
                }
            }
        val pullState = PullToRefreshState()

        composeTestRule.setContent {
            CatbirdTheme {
                CompositionLocalProvider(
                    LocalAccessibilityPreferences provides AccessibilityPreferences(hapticsDisabled = false),
                    LocalHapticFeedback provides recorder,
                ) {
                    CatbirdPullToRefreshBox(
                        isRefreshing = false,
                        isInitialLoading = true,
                        onRefresh = {},
                        state = pullState,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Text("Initial loading content")
                    }
                }
            }
        }

        composeTestRule.waitForIdle()
        runBlocking { pullState.snapTo(1.2f) }
        composeTestRule.waitForIdle()

        assertEquals(0, recordedHaptics.size)
        composeTestRule
            .onNodeWithTag(CATBIRD_PULL_TO_REFRESH_EXPRESSIVE_INDICATOR_TAG)
            .assertDoesNotExist()
    }

    @Test
    fun indicatorContrast_meetsMinimum3To1AcrossThemesAndAccents() {
        val baseSchemes =
            listOf(
                "Light" to (CatbirdLightScheme to false),
                "Dim" to (CatbirdDarkScheme to true),
                "TrueBlack" to (TrueBlackScheme to true),
            )
        for ((modeName, pair) in baseSchemes) {
            val (baseScheme, isDark) = pair
            for (accent in AccentColor.entries) {
                val accented = baseScheme.withAccent(accent, darkTheme = isDark)
                for (contrast in listOf(0f, 1f)) {
                    val scheme = accented.withSystemContrast(contrast)
                    val ratio = contrastRatio(scheme.primary, scheme.surfaceContainerHigh)
                    assertTrue(
                        "Expected >= 3.0 contrast for $modeName/${accent.name}/contrast=$contrast, got $ratio",
                        ratio >= 3.0,
                    )
                }
            }
        }
    }

    private fun contrastRatio(
        foreground: Color,
        background: Color,
    ): Double {
        val l1 = foreground.luminance().toDouble()
        val l2 = background.luminance().toDouble()
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }
}
