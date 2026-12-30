package blue.catbird.feature.profile

import android.os.Build
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.ActivitySubscription
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileViewerState
import blue.catbird.domain.model.ResolvedLiveStatus
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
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

    private fun sampleProfile(
        viewer: ProfileViewerState = ProfileViewerState(followedBy = "at://did:plc:alice/app.bsky.graph.follow/1"),
    ): ProfileDetailed =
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
            viewer = viewer,
        )

    private fun renderHeader(
        profile: ProfileDetailed = sampleProfile(),
        isMe: Boolean = false,
        canSubscribeToActivity: Boolean = false,
        onActivitySubscription: () -> Unit = {},
    ) {
        composeTestRule.setContent {
            CatbirdTheme {
                ProfileHeader(
                    profile = profile,
                    isMe = isMe,
                    hasSession = true,
                    moderation = ModerationDecision(emptyList(), false),
                    resolvedLiveStatus = ResolvedLiveStatus.NOT_LIVE,
                    suggestedFollows = emptyList(),
                    showSuggestedFollows = false,
                    canSubscribeToActivity = canSubscribeToActivity,
                    onFollow = {},
                    onUnfollow = {},
                    onUnblock = {},
                    onEditProfile = {},
                    onInviteFriends = {},
                    onMessage = {},
                    onActivitySubscription = onActivitySubscription,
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
    }

    @Test
    fun `followers and following are clickable 48dp targets while posts count is non-clickable inline text`() {
        renderHeader()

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

    @Test
    fun `activity bell button is 48dp target and triggers callback when unsubscribed`() {
        var clicks = 0
        renderHeader(
            canSubscribeToActivity = true,
            onActivitySubscription = { clicks++ },
        )

        composeTestRule
            .onNodeWithContentDescription("Get activity notifications")
            .assertIsDisplayed()
            .assert(hasClickAction())
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeTestRule.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun `activity bell button shows active description and triggers callback when subscribed`() {
        var clicks = 0
        renderHeader(
            profile =
                sampleProfile(
                    viewer =
                        ProfileViewerState(
                            activitySubscription = ActivitySubscription(post = true, reply = false),
                        ),
                ),
            canSubscribeToActivity = true,
            onActivitySubscription = { clicks++ },
        )

        composeTestRule
            .onNodeWithContentDescription("Edit activity notifications")
            .assertIsDisplayed()
            .assert(hasClickAction())
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeTestRule.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun `activity bell button is hidden when canSubscribeToActivity is false`() {
        renderHeader(canSubscribeToActivity = false)

        composeTestRule.onNodeWithContentDescription("Get activity notifications").assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("Edit activity notifications").assertDoesNotExist()
    }

    @Test
    fun `activity bell button is hidden on own profile`() {
        renderHeader(isMe = true, canSubscribeToActivity = true)

        composeTestRule.onNodeWithContentDescription("Get activity notifications").assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("Edit activity notifications").assertDoesNotExist()
    }

    @Test
    fun `activity bell button is hidden when account is blocked`() {
        renderHeader(
            profile =
                sampleProfile(
                    viewer = ProfileViewerState(blocking = "at://did:plc:me/app.bsky.graph.block/1"),
                ),
            canSubscribeToActivity = true,
        )

        composeTestRule.onNodeWithContentDescription("Get activity notifications").assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("Edit activity notifications").assertDoesNotExist()
    }
}
