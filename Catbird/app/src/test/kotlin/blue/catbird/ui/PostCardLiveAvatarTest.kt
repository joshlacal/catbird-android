package blue.catbird.ui

import android.app.Application
import android.os.Build
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.LiveExternal
import blue.catbird.domain.model.LiveStatus
import blue.catbird.domain.model.QuotePost
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.LiveAvatar
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PostCardData
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = Application::class)
class PostCardLiveAvatarTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun hasRole(expected: Role): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, expected)

    private fun sampleLiveStatus(
        uri: String? = "at://did:plc:alice/app.bsky.actor.status/self",
        streamUri: String = "https://twitch.tv/alice",
        title: String = "Alice Live Stream",
        expiresAt: Instant? = Instant.now().plusSeconds(3600),
        isDisabled: Boolean = false,
    ): LiveStatus =
        LiveStatus(
            uri = uri,
            cid = "cid-live",
            expiresAt = expiresAt,
            isDisabled = isDisabled,
            external =
                LiveExternal(
                    uri = streamUri,
                    title = title,
                    description = "Streaming now",
                    thumbUrl = null,
                ),
        )

    private fun samplePost(
        authorLiveStatus: LiveStatus? = null,
        moderationListUi: ModerationUi? = null,
        embed: FeedEmbed? = null,
    ): PostCardData =
        PostCardData(
            authorName = "Alice",
            authorHandle = "alice.bsky.social",
            authorAvatarUrl = null,
            authorDid = "did:plc:alice",
            text = "Hello from Catbird!",
            postUri = "at://did:plc:alice/app.bsky.feed.post/1",
            embed = embed,
            moderationListUi = moderationListUi,
            authorLiveStatus = authorLiveStatus,
        )

    @Test
    fun `active live post shows LIVE pill, keeps 48dp target, and opens LiveStatusDialog on tap`() {
        var authorClicks = 0

        composeTestRule.setContent {
            CatbirdTheme {
                PostCard(
                    post = samplePost(authorLiveStatus = sampleLiveStatus()),
                    onAuthorClick = { authorClicks += 1 },
                )
            }
        }

        composeTestRule.onNodeWithText("LIVE", useUnmergedTree = true).assertIsDisplayed()

        val avatarNode = composeTestRule.onNodeWithContentDescription("Avatar for Alice", useUnmergedTree = true)
        avatarNode
            .assert(hasRole(Role.Button))
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(0, authorClicks)
        composeTestRule.onNodeWithText("Live Stream").assertIsDisplayed()
        composeTestRule.onNodeWithText("Alice Live Stream").assertIsDisplayed()

        composeTestRule
            .onNode(hasText("@alice.bsky.social") and hasRole(Role.Button))
            .performClick()
        assertEquals(1, authorClicks)
    }

    @Test
    fun `offline post hides LIVE pill and invokes onAuthorClick directly`() {
        var authorClicks = 0

        composeTestRule.setContent {
            CatbirdTheme {
                PostCard(
                    post = samplePost(authorLiveStatus = null),
                    onAuthorClick = { authorClicks += 1 },
                )
            }
        }

        composeTestRule.onNodeWithText("LIVE", useUnmergedTree = true).assertDoesNotExist()
        composeTestRule
            .onNodeWithContentDescription("Avatar for Alice", useUnmergedTree = true)
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, authorClicks)
    }

    @Test
    fun `expired live status does not show LIVE pill and invokes onAuthorClick`() {
        var authorClicks = 0
        val expired = sampleLiveStatus(expiresAt = Instant.now().minusSeconds(60))

        composeTestRule.setContent {
            CatbirdTheme {
                PostCard(
                    post = samplePost(authorLiveStatus = expired),
                    onAuthorClick = { authorClicks += 1 },
                )
            }
        }

        composeTestRule.onNodeWithText("LIVE", useUnmergedTree = true).assertDoesNotExist()
        composeTestRule
            .onNodeWithContentDescription("Avatar for Alice", useUnmergedTree = true)
            .performClick()

        assertEquals(1, authorClicks)
    }

    @Test
    fun `disabled live status does not show LIVE pill and invokes onAuthorClick`() {
        var authorClicks = 0
        val disabled = sampleLiveStatus(isDisabled = true)

        composeTestRule.setContent {
            CatbirdTheme {
                PostCard(
                    post = samplePost(authorLiveStatus = disabled),
                    onAuthorClick = { authorClicks += 1 },
                )
            }
        }

        composeTestRule.onNodeWithText("LIVE", useUnmergedTree = true).assertDoesNotExist()
        composeTestRule
            .onNodeWithContentDescription("Avatar for Alice", useUnmergedTree = true)
            .performClick()

        assertEquals(1, authorClicks)
    }

    @Test
    fun `unsupported host live status does not show LIVE pill`() {
        val unsupported = sampleLiveStatus(streamUri = "https://example.invalid/live")

        composeTestRule.setContent {
            CatbirdTheme {
                PostCard(post = samplePost(authorLiveStatus = unsupported))
            }
        }

        composeTestRule.onNodeWithText("LIVE", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `moderation filtered post suppresses LIVE pill`() {
        composeTestRule.setContent {
            CatbirdTheme {
                PostCard(
                    post =
                        samplePost(
                            authorLiveStatus = sampleLiveStatus(),
                            moderationListUi =
                                ModerationUi(
                                    filter = true,
                                    blur = false,
                                    alert = false,
                                    inform = false,
                                    noOverride = false,
                                    primaryCause = null,
                                ),
                        ),
                )
            }
        }

        composeTestRule.onNodeWithText("LIVE", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `compact quote embed live avatar suppresses LIVE pill`() {
        val quoteEmbed =
            FeedEmbed.Record(
                post =
                    QuotePost(
                        uri = "at://did:plc:bob/app.bsky.feed.post/2",
                        cid = "cid-2",
                        author =
                            FeedAuthor(
                                did = "did:plc:bob",
                                handle = "bob.bsky.social",
                                displayName = "Bob",
                                avatarUrl = null,
                                status = sampleLiveStatus(),
                            ),
                        text = "Quoted live author",
                        indexedAt = "2026-01-01T00:00:00Z",
                        embed = null,
                    ),
            )

        composeTestRule.setContent {
            CatbirdTheme {
                PostCard(post = samplePost(authorLiveStatus = null, embed = quoteEmbed))
            }
        }

        composeTestRule.onNodeWithText("LIVE", useUnmergedTree = true).assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("Avatar for Bob", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `clickable LiveAvatar preserves Button role and 48dp minimum touch target`() {
        var clicks = 0

        composeTestRule.setContent {
            CatbirdTheme {
                LiveAvatar(
                    avatarUrl = null,
                    sizeDp = 40.dp,
                    isLive = true,
                    displayName = "Alice",
                    onClick = { clicks += 1 },
                )
            }
        }

        composeTestRule
            .onNodeWithContentDescription("Avatar for Alice", useUnmergedTree = true)
            .assert(hasRole(Role.Button))
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, clicks)
    }

    @Test
    fun `PostCard live dialog omits Report stream even when onReportClick is set`() {
        var reportClicks = 0

        composeTestRule.setContent {
            CatbirdTheme {
                PostCard(
                    post = samplePost(authorLiveStatus = sampleLiveStatus()),
                    onReportClick = { reportClicks += 1 },
                )
            }
        }

        composeTestRule
            .onNodeWithContentDescription("Avatar for Alice", useUnmergedTree = true)
            .performClick()

        composeTestRule.onNodeWithText("Live Stream").assertIsDisplayed()
        composeTestRule.onNodeWithText("Report stream").assertDoesNotExist()
        assertEquals(0, reportClicks)
    }

    @Test
    fun `LIVE badge disappears when mainClock advances past expiresAt`() {
        val expiringSoon = sampleLiveStatus(expiresAt = Instant.now().plusSeconds(5))

        composeTestRule.setContent {
            CatbirdTheme {
                PostCard(post = samplePost(authorLiveStatus = expiringSoon))
            }
        }

        composeTestRule.onNodeWithText("LIVE", useUnmergedTree = true).assertIsDisplayed()

        composeTestRule.mainClock.advanceTimeBy(6_000L)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("LIVE", useUnmergedTree = true).assertDoesNotExist()
    }
}
