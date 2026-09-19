package blue.catbird.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import blue.catbird.theme.CatbirdTypography
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class DynamicFontScalingTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun expressiveTopAppBarTitleStyle_at100PercentFontScale_returnsDisplaySmall() {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2.0f, fontScale = 1.0f)) {
                MaterialTheme(typography = CatbirdTypography) {
                    val style = expressiveTopAppBarTitleStyle()
                    assertEquals(34.sp, style.fontSize)
                    assertEquals(40.sp, style.lineHeight)
                }
            }
        }
    }

    @Test
    fun expressiveTopAppBarTitleStyle_at140PercentFontScale_returnsTitleMedium() {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2.0f, fontScale = 1.4f)) {
                MaterialTheme(typography = CatbirdTypography) {
                    val style = expressiveTopAppBarTitleStyle()
                    assertEquals(22.sp, style.fontSize)
                    assertEquals(28.sp, style.lineHeight)
                }
            }
        }
    }

    @Test
    fun expressiveTopAppBarTitleStyle_at200PercentFontScale_returnsTitleSmall() {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2.0f, fontScale = 2.0f)) {
                MaterialTheme(typography = CatbirdTypography) {
                    val style = expressiveTopAppBarTitleStyle()
                    assertEquals(16.sp, style.fontSize)
                    assertEquals(24.sp, style.lineHeight)
                }
            }
        }
    }

    @Test
    fun expressiveTitle_rendersGracefullyAt200PercentFontScale() {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2.0f, fontScale = 2.0f)) {
                MaterialTheme(typography = CatbirdTypography) {
                    Text(
                        text = "Catbird Feed",
                        style = expressiveTopAppBarTitleStyle(),
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("Catbird Feed").assertExists()
    }
}
