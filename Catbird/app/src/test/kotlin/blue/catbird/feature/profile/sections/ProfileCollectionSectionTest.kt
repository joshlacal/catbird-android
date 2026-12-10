package blue.catbird.feature.profile.sections

import android.os.Build
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.domain.model.StarterPackView
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Pins the shared loading / empty / card behaviour behind the three profile collection tabs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class ProfileCollectionSectionTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun pack(
        uri: String,
        name: String,
        count: Int,
    ) = StarterPackView(
        uri = uri,
        cid = "cid-$uri",
        name = name,
        creatorDid = "did:plc:alice",
        creatorHandle = "alice.bsky.social",
        listItemCount = count,
        joinedWeekCount = 0,
        avatarUrls = emptyList(),
    )

    @Test
    fun `non-empty starter packs render subtitle, singular and plural count pills and report clicks`() {
        val one = pack("at://p/1", "Solo Pack", 1)
        val many = pack("at://p/2", "Big Pack", 12)
        var clicked: StarterPackView? = null
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                ProfileStarterPacksSection(
                    starterPacks = listOf(one, many),
                    isLoading = false,
                    isOwnProfile = false,
                    onStarterPackClick = { clicked = it },
                )
            }
        }
        composeTestRule.onNodeWithText("1 person").assertIsDisplayed()
        composeTestRule.onNodeWithText("12 people").assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Starter pack by @alice.bsky.social").assertCountEquals(2)
        composeTestRule.onNodeWithText("Big Pack").performClick()
        assertEquals(many, clicked)
    }

    @Test
    fun `loading with no items shows no empty state, loaded empty shows it`() {
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                androidx.compose.foundation.layout.Column {
                    ProfileFeedsSection(feeds = emptyList(), isLoading = true, isOwnProfile = true, onFeedClick = {})
                    ProfileListsSection(lists = emptyList(), isLoading = false, isOwnProfile = false, onListClick = {})
                }
            }
        }
        composeTestRule.onAllNodesWithText("You have no feeds.").assertCountEquals(0)
        composeTestRule.onNodeWithText("This user has no lists.").assertIsDisplayed()
    }
}
