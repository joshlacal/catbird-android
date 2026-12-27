package blue.catbird

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import blue.catbird.feature.feeds.FeedLibraryProblem
import blue.catbird.feature.feeds.INCOMPLETE_FEEDS_MESSAGE
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class FeedLibraryProblemTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun compactLargeText() = checkRecovery(320, 2f)

    @Test
    fun phone() = checkRecovery(390, 1f)

    private fun checkRecovery(
        width: Int,
        scale: Float,
    ) {
        var retries = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                CatbirdTheme(darkTheme = scale > 1f) {
                    Surface(Modifier.width(width.dp).height(460.dp).testTag("editor")) {
                        FeedLibraryProblem(INCOMPLETE_FEEDS_MESSAGE, { retries++ })
                    }
                }
            }
        }
        val editor = compose.onNodeWithTag("editor")
        compose.onNodeWithText("Editing paused").assertIsDisplayed()
        captureExpressiveScreen("library-$width", editor)
        val retry = compose.onNodeWithText("Reload").performScrollTo()
        retry.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        captureExpressiveScreen("library-reload-$width", editor)
        retry.performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }
}
