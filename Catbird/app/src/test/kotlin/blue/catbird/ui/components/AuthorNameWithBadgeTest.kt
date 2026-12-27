package blue.catbird.ui.components

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import blue.catbird.data.repository.badgeState
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.QuotePost
import blue.catbird.domain.model.VerificationState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class AuthorNameWithBadgeTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val verifiedState =
        VerificationState(
            verifiedStatus = "valid",
            trustedVerifierStatus = "none",
        )

    private val verifierState =
        VerificationState(
            verifiedStatus = "none",
            trustedVerifierStatus = "valid",
        )

    private val invalidState =
        VerificationState(
            verifiedStatus = "invalid",
            trustedVerifierStatus = "invalid",
        )

    @Test
    fun verifiedAccount_displaysBadge() {
        composeTestRule.setContent {
            MaterialTheme {
                AuthorNameWithBadge(
                    displayName = "Alice",
                    verification = verifiedState,
                )
            }
        }

        composeTestRule.onNodeWithText("Alice").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Verified").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Verified").assertHasNoClickAction()
    }

    @Test
    fun trustedVerifier_displaysBadge() {
        composeTestRule.setContent {
            MaterialTheme {
                AuthorNameWithBadge(
                    displayName = "Trusted Org",
                    verification = verifierState,
                )
            }
        }

        composeTestRule.onNodeWithText("Trusted Org").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Verified").assertIsDisplayed()
    }

    @Test
    fun invalidOrNullVerification_doesNotDisplayBadge() {
        var verification by mutableStateOf<VerificationState?>(null)

        composeTestRule.setContent {
            MaterialTheme {
                AuthorNameWithBadge(
                    displayName = "Unverified User",
                    verification = verification,
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("Verified").assertDoesNotExist()

        verification = invalidState
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithContentDescription("Verified").assertDoesNotExist()
    }

    @Test
    fun localHideVerificationBadges_togglesBadgeVisibilityImmediately() {
        var hideBadges by mutableStateOf(false)

        composeTestRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalHideVerificationBadges provides hideBadges) {
                    AuthorNameWithBadge(
                        displayName = "Alice",
                        verification = verifiedState,
                    )
                }
            }
        }

        composeTestRule.onNodeWithContentDescription("Verified").assertIsDisplayed()

        hideBadges = true
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("Verified").assertDoesNotExist()

        hideBadges = false
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("Verified").assertIsDisplayed()
    }

    @Test
    fun verificationBadge_withOnClick_invokesCallback() {
        var clicks = 0
        val state = badgeState(verifiedState, hideBadges = false)

        composeTestRule.setContent {
            MaterialTheme {
                VerificationBadge(
                    state = state,
                    onClick = { clicks++ },
                )
            }
        }

        composeTestRule
            .onNodeWithContentDescription("Verified")
            .assertHasClickAction()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeTestRule.onNodeWithContentDescription("Verified").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun postCard_displaysBadgesForPostAuthorAndQuotedAuthor_andRespectsHideBadges() {
        var hideBadges by mutableStateOf(false)
        val post =
            FeedPost(
                uri = "at://did:plc:alice/app.bsky.feed.post/1",
                cid = "cid1",
                author =
                    FeedAuthor(
                        did = "did:plc:alice",
                        handle = "alice.bsky.social",
                        displayName = "Alice",
                        avatarUrl = null,
                        verification = verifiedState,
                    ),
                text = "Check this out",
                indexedAt = "2026-01-01T00:00:00Z",
                replyCount = 0,
                repostCount = 0,
                likeCount = 0,
                quoteCount = 0,
                isLiked = false,
                isReposted = false,
                isBookmarked = false,
                likeUri = null,
                repostUri = null,
                reason = null,
                reply = null,
                embed =
                    FeedEmbed.Record(
                        post =
                            QuotePost(
                                uri = "at://did:plc:verifier/app.bsky.feed.post/2",
                                cid = "cid2",
                                author =
                                    FeedAuthor(
                                        did = "did:plc:verifier",
                                        handle = "verifier.bsky.social",
                                        displayName = "Verifier",
                                        avatarUrl = null,
                                        verification = verifierState,
                                    ),
                                text = "Original post",
                                indexedAt = "2026-01-01T00:00:00Z",
                                embed = null,
                            ),
                    ),
            )

        composeTestRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalHideVerificationBadges provides hideBadges) {
                    PostCard(post = post)
                }
            }
        }

        composeTestRule.onAllNodesWithContentDescription("Verified").assertCountEquals(2)

        hideBadges = true
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithContentDescription("Verified").assertCountEquals(0)
    }
}
