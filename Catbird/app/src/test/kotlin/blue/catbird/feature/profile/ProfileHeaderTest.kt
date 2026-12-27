package blue.catbird.feature.profile

import android.os.Build
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileViewerState
import blue.catbird.domain.model.ResolvedLiveStatus
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.theme.CatbirdTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class ProfileHeaderTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleProfile(): ProfileDetailed =
        ProfileDetailed(
            did = "did:plc:alice",
            handle = "alice.bsky.social",
            displayName = "Alice",
            description = "Building things",
            avatarUrl = null,
            bannerUrl = null,
            followersCount = 1420,
            followsCount = 310,
            postsCount = 87,
            viewer = ProfileViewerState(followedBy = "at://did:plc:alice/app.bsky.graph.follow/1"),
        )

    @Test
    fun `followers and following are clickable 48dp targets while posts count is non-clickable inline text`() {
        composeTestRule.setContent {
            CatbirdTheme {
                ProfileHeader(
                    profile = sampleProfile(),
                    isMe = false,
                    hasSession = true,
                    moderation = ModerationDecision(emptyList(), false),
                    resolvedLiveStatus = ResolvedLiveStatus.NOT_LIVE,
                    suggestedFollows = emptyList(),
                    showSuggestedFollows = false,
                    onFollow = {},
                    onUnfollow = {},
                    onUnblock = {},
                    onEditProfile = {},
                    onInviteFriends = {},
                    onMessage = {},
                    onFollowersClick = {},
                    onFollowingClick = {},
                    onKnownFollowersClick = {},
                    onShowModerationDetails = {},
                    onDismissSuggestedFollows = {},
                    onSuggestedProfileClick = {},
                    onSuggestedProfileToggleFollow = {},
                    onBack = {},
                    menu = {},
                )
            }
        }

        composeTestRule
            .onNodeWithText("followers", substring = true)
            .assertIsDisplayed()
            .assert(hasClickAction())
            .assertHeightIsAtLeast(48.dp)

        composeTestRule
            .onNodeWithText("following", substring = true)
            .assertIsDisplayed()
            .assert(hasClickAction())
            .assertHeightIsAtLeast(48.dp)

        composeTestRule
            .onNodeWithTag("profile_posts_count")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))

        composeTestRule
            .onNodeWithText("Follows you")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }
}
