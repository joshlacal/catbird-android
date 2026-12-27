package blue.catbird

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.ProfileView
import blue.catbird.feature.profile.SuggestedFollowsRow
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SuggestedFollowsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun phone() = checkSuggestions(400, 1f, LayoutDirection.Ltr)

    @Test
    fun compactLargeText() = checkSuggestions(320, 2f, LayoutDirection.Ltr)

    @Test
    fun compactLargeTextRtl() = checkSuggestions(320, 2f, LayoutDirection.Rtl)

    private fun checkSuggestions(
        width: Int,
        scale: Float,
        direction: LayoutDirection,
    ) {
        val first = ProfileView("did:example:sky", "sky.example", "Sky Chen", null, null)
        val second = ProfileView("did:example:alex", "alex.example", "Alex Kim", null, null, isFollowing = true)
        val selected = mutableStateOf(first)
        val events = mutableListOf<String>()
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, scale),
                LocalLayoutDirection provides direction,
            ) {
                CatbirdTheme(darkTheme = direction == LayoutDirection.Rtl) {
                    Surface(Modifier.width(width.dp).testTag("suggestions")) {
                        SuggestedFollowsRow(
                            visible = true,
                            profiles = listOf(selected.value, second),
                            onProfileClick = { events.add(it) },
                            onToggleFollow = {
                                events.add("toggle ${it.did}")
                                selected.value = it.copy(isFollowing = !it.isFollowing)
                            },
                            onDismiss = { events.add("dismiss") },
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
            }
        }
        val surface = compose.onNodeWithTag("suggestions")
        val name = "suggestions-$width-$direction"
        captureExpressiveScreen(name, surface)
        val activity = compose.activity
        val heading = compose.onNodeWithText(activity.getString(R.string.suggested_follows_title), useUnmergedTree = true)
        val lines = mutableListOf<TextLayoutResult>()
        heading.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(lines) }
        assertEquals(1, lines.single().lineCount)
        val dismiss = compose.onNodeWithContentDescription(activity.getString(R.string.suggested_follows_dismiss))
        val profile = compose.onNodeWithText("@sky.example")
        val follow = compose.onNodeWithContentDescription(activity.getString(R.string.suggested_follows_follow_handle, first.handle))
        listOf(dismiss, profile, follow).forEach {
            it.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
        assertTrue(profile.fetchSemanticsNode().boundsInRoot.bottom <= follow.fetchSemanticsNode().boundsInRoot.top)
        profile.performTouchInput { click() }
        follow.performTouchInput { click() }
        val following =
            compose.onNodeWithContentDescription(activity.getString(R.string.suggested_follows_unfollow_handle, first.handle))
        following.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        captureExpressiveScreen("$name-following", surface)
        following.performTouchInput { click() }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        compose.onNodeWithText("@alex.example").assertIsDisplayed().performTouchInput { click() }
        dismiss.performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(listOf(first.did, "toggle ${first.did}", "toggle ${first.did}", second.did, "dismiss"), events)
        }
    }
}
