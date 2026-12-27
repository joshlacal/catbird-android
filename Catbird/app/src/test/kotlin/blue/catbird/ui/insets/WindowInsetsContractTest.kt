package blue.catbird.ui.insets

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.DisplayCutoutCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import android.graphics.Rect as AndroidRect

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(
    application = android.app.Application::class,
    sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE],
    qualifiers = "w412dp-h915dp-xxhdpi",
)
class WindowInsetsContractTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun dispatchInsets(
        statusTopPx: Int = 0,
        navBottomPx: Int = 0,
        cutoutLeftPx: Int = 0,
        cutoutTopPx: Int = 0,
        cutoutRightPx: Int = 0,
        cutoutBottomPx: Int = 0,
    ) {
        composeRule.runOnUiThread {
            WindowCompat.setDecorFitsSystemWindows(composeRule.activity.window, false)
            val cutout =
                DisplayCutoutCompat(
                    Insets.of(cutoutLeftPx, cutoutTopPx, cutoutRightPx, cutoutBottomPx),
                    if (cutoutLeftPx > 0) AndroidRect(0, 0, cutoutLeftPx, 100) else null,
                    if (cutoutTopPx > 0) AndroidRect(0, 0, 100, cutoutTopPx) else null,
                    if (cutoutRightPx > 0) AndroidRect(0, 0, cutoutRightPx, 100) else null,
                    if (cutoutBottomPx > 0) AndroidRect(0, 0, 100, cutoutBottomPx) else null,
                    Insets.NONE,
                )
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTopPx, 0, 0))
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottomPx))
                    .setInsets(
                        WindowInsetsCompat.Type.displayCutout(),
                        Insets.of(cutoutLeftPx, cutoutTopPx, cutoutRightPx, cutoutBottomPx),
                    ).setDisplayCutout(cutout)
                    .build()
            ViewCompat.dispatchApplyWindowInsets(composeRule.activity.window.decorView, insets)
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `topAppBarWindowInsets paints bar behind top cutout while padding title below it`() {
        var density = Density(1f)
        var barBounds = Rect.Zero
        var titleBounds = Rect.Zero

        composeRule.setContent {
            density = LocalDensity.current
            MaterialTheme {
                Scaffold(
                    contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
                    topBar = {
                        TopAppBar(
                            windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
                            modifier = Modifier.onGloballyPositioned { barBounds = it.boundsInRoot() },
                            title = {
                                Text(
                                    text = "Maya Lin",
                                    modifier = Modifier.onGloballyPositioned { titleBounds = it.boundsInRoot() },
                                )
                            },
                        )
                    },
                ) { padding ->
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(padding)
                                .consumeWindowInsets(padding),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val statusTopPx = with(density) { 28.dp.roundToPx() }
        val cutoutTopPx = with(density) { 44.dp.roundToPx() }
        dispatchInsets(statusTopPx = statusTopPx, cutoutTopPx = cutoutTopPx)

        assertEquals("TopAppBar surface must start at top edge y=0", 0f, barBounds.top, 1f)
        assertTrue(
            "TopAppBar title (${titleBounds.top}) must sit below top display cutout ($cutoutTopPx)",
            titleBounds.top >= cutoutTopPx - 1f,
        )
    }

    @Test
    fun `bottomOverlayInsets has zero portrait top-cutout dead space and clears landscape side cutouts`() {
        var density = Density(1f)
        var rootHeightPx = 0
        var barBounds = Rect.Zero
        var contentBounds = Rect.Zero

        composeRule.setContent {
            density = LocalDensity.current
            MaterialTheme {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { rootHeightPx = it.size.height },
                ) {
                    Box(
                        modifier =
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .background(Color.Black)
                                .onGloballyPositioned { barBounds = it.boundsInRoot() }
                                .windowInsetsPadding(CatbirdWindowInsets.bottomOverlayInsets()),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .onGloballyPositioned { contentBounds = it.boundsInRoot() },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val navBottomPx = with(density) { 24.dp.roundToPx() }
        val portraitTopCutoutPx = with(density) { 44.dp.roundToPx() }
        val barContentHeightPx = with(density) { 48.dp.roundToPx() }
        dispatchInsets(navBottomPx = navBottomPx, cutoutTopPx = portraitTopCutoutPx)

        assertEquals(
            "Portrait bottom overlay must not add top-cutout dead space",
            (barContentHeightPx + navBottomPx).toFloat(),
            barBounds.height,
            1f,
        )
        assertEquals(
            "Bottom overlay content must sit directly above navigationBars",
            (rootHeightPx - navBottomPx).toFloat(),
            contentBounds.bottom,
            1f,
        )

        val landscapeLeftCutoutPx = with(density) { 40.dp.roundToPx() }
        dispatchInsets(navBottomPx = navBottomPx, cutoutLeftPx = landscapeLeftCutoutPx)
        assertEquals(
            "Landscape bottom overlay content must clear left display cutout",
            landscapeLeftCutoutPx.toFloat(),
            contentBounds.left,
            1f,
        )
    }

    @Test
    fun `scaffoldContentWindowInsets with consumeWindowInsets prevents double horizontal cutout padding`() {
        var density = Density(1f)
        var childBounds = Rect.Zero

        composeRule.setContent {
            density = LocalDensity.current
            MaterialTheme {
                Scaffold(
                    contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
                ) { padding ->
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(padding)
                                .consumeWindowInsets(padding),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                                    .height(48.dp)
                                    .fillMaxWidth()
                                    .onGloballyPositioned { childBounds = it.boundsInRoot() },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val cutoutLeftPx = with(density) { 42.dp.roundToPx() }
        dispatchInsets(cutoutLeftPx = cutoutLeftPx)

        assertEquals(
            "Horizontal display cutout must be applied once by Scaffold and consumed for descendants",
            cutoutLeftPx.toFloat(),
            childBounds.left,
            1f,
        )
    }
}
