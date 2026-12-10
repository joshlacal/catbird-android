package blue.catbird.ui.adaptive

import android.content.res.Configuration
import android.os.Build
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class AdaptiveComponentBoundsTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun responsiveSingleImageMaxHeight_inPortrait_capsAt480dp() {
        var computedHeight = 0.dp

        composeTestRule.setContent {
            val config =
                Configuration().apply {
                    screenHeightDp = 800
                    screenWidthDp = 400
                    orientation = Configuration.ORIENTATION_PORTRAIT
                }
            CompositionLocalProvider(
                LocalConfiguration provides config,
                LocalDensity provides Density(1f),
                LocalWindowInfo provides windowInfoOf(config),
            ) {
                computedHeight = rememberResponsiveSingleImageMaxHeight()
            }
        }

        assertEquals(480.dp, computedHeight)
    }

    @Test
    fun responsiveSingleImageMaxHeight_inLandscape_scalesToFractionOfScreenHeight() {
        var computedHeight = 0.dp

        composeTestRule.setContent {
            val config =
                Configuration().apply {
                    screenHeightDp = 360
                    screenWidthDp = 800
                    orientation = Configuration.ORIENTATION_LANDSCAPE
                }
            CompositionLocalProvider(
                LocalConfiguration provides config,
                LocalDensity provides Density(1f),
                LocalWindowInfo provides windowInfoOf(config),
            ) {
                computedHeight = rememberResponsiveSingleImageMaxHeight()
            }
        }

        // 360dp * 0.65f = 234dp, which is < 480dp
        assertEquals(234f, computedHeight.value, 0.01f)
    }

    @Test
    fun responsiveSingleImageMaxHeight_inShortViewport_scalesDown() {
        var computedHeight = 0.dp

        composeTestRule.setContent {
            val config =
                Configuration().apply {
                    screenHeightDp = 400
                    screenWidthDp = 900
                    orientation = Configuration.ORIENTATION_LANDSCAPE
                }
            CompositionLocalProvider(
                LocalConfiguration provides config,
                LocalDensity provides Density(1f),
                LocalWindowInfo provides windowInfoOf(config),
            ) {
                computedHeight = rememberResponsiveSingleImageMaxHeight()
            }
        }

        // 400dp * 0.65f = 260dp
        assertEquals(260.dp, computedHeight)
    }

    @Test
    fun adaptiveSheetWidth_structureAndDimensions() {
        assertEquals(640.dp, AdaptiveDimensions.MaxSheetWidth)
        val modifier = Modifier.adaptiveSheetWidth()
        val elementCount = modifier.foldIn(0) { acc, _ -> acc + 1 }
        assertTrue("Expected modifier chain containing fillMaxWidth, wrapContentWidth, and widthIn", elementCount >= 3)
    }

    @Test
    fun adaptiveDialogWidth_structureAndDimensions() {
        assertEquals(560.dp, AdaptiveDimensions.MaxDialogWidth)
        val modifier = Modifier.adaptiveDialogWidth()
        val elementCount = modifier.foldIn(0) { acc, _ -> acc + 1 }
        assertTrue("Expected modifier chain containing fillMaxWidth, wrapContentWidth, and widthIn", elementCount >= 3)
    }

    @Test
    fun responsiveSingleImageMaxHeight_inSplitScreen_usesWindowNotScreenHeight() {
        var computedHeight = 0.dp
        val splitWindow =
            object : WindowInfo {
                override val isWindowFocused: Boolean = true
                override val containerSize: IntSize = IntSize(400, 400)
            }

        composeTestRule.setContent {
            // Full screen is 800dp tall but the app window is only the 400dp top half.
            val config =
                Configuration().apply {
                    screenHeightDp = 800
                    screenWidthDp = 400
                    orientation = Configuration.ORIENTATION_PORTRAIT
                }
            CompositionLocalProvider(
                LocalConfiguration provides config,
                LocalDensity provides Density(1f),
                LocalWindowInfo provides splitWindow,
            ) {
                computedHeight = rememberResponsiveSingleImageMaxHeight()
            }
        }

        // 400dp * 0.65f = 260dp, not the 480dp cap a full-screen read would give.
        assertEquals(260f, computedHeight.value, 0.01f)
    }

    @Test
    fun responsiveSingleImageMaxHeight_beforeFirstLayout_doesNotCollapse() {
        var computedHeight = 0.dp
        val unmeasured =
            object : WindowInfo {
                override val isWindowFocused: Boolean = true
                override val containerSize: IntSize = IntSize.Zero
            }

        composeTestRule.setContent {
            CompositionLocalProvider(LocalWindowInfo provides unmeasured) {
                computedHeight = rememberResponsiveSingleImageMaxHeight()
            }
        }

        assertEquals(AdaptiveDimensions.MaxSingleImageHeight, computedHeight)
    }

    /** Window container matching [config] at density 1, as a real (single-window) host reports it. */
    private fun windowInfoOf(config: Configuration): WindowInfo =
        object : WindowInfo {
            override val isWindowFocused: Boolean = true
            override val containerSize: IntSize = IntSize(config.screenWidthDp, config.screenHeightDp)
        }
}
