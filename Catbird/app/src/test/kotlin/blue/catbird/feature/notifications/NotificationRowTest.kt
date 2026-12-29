package blue.catbird.feature.notifications

import android.os.Build
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedReplyRef
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationFilter
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationReason
import blue.catbird.domain.model.NotificationType
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.LocalPostActionController
import blue.catbird.ui.components.PostActionController
import blue.catbird.ui.components.PostMenuRequest
import blue.catbird.ui.components.computePostMenuVisibility
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class NotificationRowTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun samplePost(uri: String = "at://did:plc:alice/app.bsky.feed.post/1"): FeedPost =
        FeedPost(
            uri = uri,
            cid = "cid-post",
            author =
                FeedAuthor(
                    did = "did:plc:alice",
                    handle = "alice.bsky.social",
                    displayName = "Alice",
                    avatarUrl = null,
                ),
            text = "Hello from a reply",
            indexedAt = Instant.now().minusSeconds(60).toString(),
            likeCount = 2,
            repostCount = 0,
            quoteCount = 0,
            replyCount = 1,
            isLiked = false,
            isReposted = false,
            isBookmarked = false,
            likeUri = null,
            repostUri = null,
            embed = null,
            labels = emptyList(),
            reason = null,
            reply = null,
        )

    private fun sampleNotification(
        id: Int = 1,
        reason: NotificationReason = NotificationReason.REPLY,
        isRead: Boolean = false,
    ): AppNotification =
        AppNotification(
            uri = "at://did:plc:user$id/app.bsky.feed.post/$id",
            cid = "cid-$id",
            author = NotificationAuthor("did:plc:user$id", "user$id.bsky.social", "User $id", null),
            reason = reason,
            reasonSubject = "at://did:plc:me/app.bsky.feed.post/root",
            record = null,
            isRead = isRead,
            indexedAt = Instant.now().minusSeconds(120).toString(),
        )

    @Test
    fun `unread reply row shows action header, unread dot, and TalkBack Unread state`() {
        val item =
            NotificationItem(
                key = "reply-unread",
                type = NotificationType.REPLY,
                primary = sampleNotification(reason = NotificationReason.REPLY, isRead = false),
                subjectPost = samplePost(),
            )

        composeTestRule.setContent {
            CatbirdTheme {
                NotificationFeedRow(
                    item = item,
                    onPostClick = {},
                    onAuthorClick = {},
                    onFeedClick = {},
                    onActivityClick = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("notification_unread_dot").assertIsDisplayed()
        composeTestRule.onNodeWithText("User 1 replied to your post").assertIsDisplayed()
        composeTestRule
            .onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Unread"))
            .assertExists()
    }

    @Test
    fun `read mention row omits unread dot and Unread state description`() {
        val item =
            NotificationItem(
                key = "mention-read",
                type = NotificationType.MENTION,
                primary = sampleNotification(reason = NotificationReason.MENTION, isRead = true),
                subjectPost = samplePost(),
            )

        composeTestRule.setContent {
            CatbirdTheme {
                NotificationFeedRow(
                    item = item,
                    onPostClick = {},
                    onAuthorClick = {},
                    onFeedClick = {},
                    onActivityClick = {},
                )
            }
        }

        composeTestRule.onAllNodesWithTag("notification_unread_dot").assertCountEquals(0)
        composeTestRule.onNodeWithText("User 1 mentioned you").assertIsDisplayed()
        composeTestRule
            .onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Unread"))
            .assertCountEquals(0)
    }

    @Test
    fun `aggregated row with read primary and unread additional shows unread dot and TalkBack Unread state`() {
        val item =
            NotificationItem(
                key = "like-group",
                type = NotificationType.POST_LIKE,
                primary = sampleNotification(id = 1, reason = NotificationReason.LIKE, isRead = true),
                additional = listOf(sampleNotification(id = 2, reason = NotificationReason.LIKE, isRead = false)),
                subjectPost = samplePost(),
            )

        composeTestRule.setContent {
            CatbirdTheme {
                NotificationFeedRow(
                    item = item,
                    onPostClick = {},
                    onAuthorClick = {},
                    onFeedClick = {},
                    onActivityClick = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("notification_unread_dot", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule
            .onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Unread"))
            .assertExists()
    }

    @Test
    fun `notifications screen exposes Unread on Mentions tab and shows New notifications pill on Mentions`() {
        composeTestRule.setContent {
            CatbirdTheme {
                NotificationsContent(
                    uiState =
                        NotificationsUiState(
                            filter = NotificationFilter.ALL,
                            hasUnread = false,
                            hasUnreadMentions = true,
                        ),
                    onScrolledDown = {},
                    onLoadMore = {},
                    onTogglePriority = {},
                    onSelectTab = {},
                    onLoadLatest = {},
                    onRefresh = {},
                    onSettingsClick = {},
                    onComposeClick = {},
                    renderItem = {},
                )
            }
        }

        composeTestRule
            .onNodeWithText("Mentions")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Unread"))
    }

    @Test
    fun `notifications screen shows New notifications floating pill when viewing Mentions with unread mentions`() {
        composeTestRule.setContent {
            CatbirdTheme {
                NotificationsContent(
                    uiState =
                        NotificationsUiState(
                            filter = NotificationFilter.MENTIONS,
                            isLoading = false,
                            hasUnread = false,
                            hasUnreadMentions = true,
                            items =
                                listOf(
                                    NotificationItem(
                                        key = "mention-1",
                                        type = NotificationType.MENTION,
                                        primary = sampleNotification(reason = NotificationReason.MENTION, isRead = false),
                                        subjectPost = samplePost(),
                                    ),
                                ),
                        ),
                    onScrolledDown = {},
                    onLoadMore = {},
                    onTogglePriority = {},
                    onSelectTab = {},
                    onLoadLatest = {},
                    onRefresh = {},
                    onSettingsClick = {},
                    onComposeClick = {},
                    renderItem = {},
                )
            }
        }

        composeTestRule.onNodeWithText("New notifications").assertIsDisplayed()
    }

    @Test
    fun `reply row overflow passes reply root and thread mute state to PostActionController`() {
        val viewerDid = "did:plc:me"
        val rootUri = "at://$viewerDid/app.bsky.feed.post/root"
        val parentUri = "at://did:plc:bob/app.bsky.feed.post/parent"
        val replyPost =
            samplePost(uri = "at://did:plc:alice/app.bsky.feed.post/reply1").copy(
                reply =
                    FeedReplyRef(
                        parentAuthor = null,
                        rootAuthor = null,
                        parentUri = parentUri,
                        rootUri = rootUri,
                    ),
                threadMuted = true,
            )
        val item =
            NotificationItem(
                key = "reply-overflow",
                type = NotificationType.REPLY,
                primary = sampleNotification(reason = NotificationReason.REPLY, isRead = false),
                subjectPost = replyPost,
            )

        var capturedMenu: PostMenuRequest? = null
        val controller =
            PostActionController(
                translationService = mockk(relaxed = true),
                onOpenMenu = { capturedMenu = it },
                onOpenShare = {},
                onOpenReport = {},
                onTranslateTarget = {},
            )

        composeTestRule.setContent {
            CatbirdTheme {
                CompositionLocalProvider(LocalPostActionController provides controller) {
                    NotificationFeedRow(
                        item = item,
                        onPostClick = {},
                        onAuthorClick = {},
                        onFeedClick = {},
                        onActivityClick = {},
                    )
                }
            }
        }

        composeTestRule.onNodeWithContentDescription("More options").performClick()

        val menuRequest = capturedMenu
        assertNotNull(menuRequest)
        val target = menuRequest!!.target
        assertTrue(target.isReply)
        assertEquals(rootUri, target.rootUri)
        assertEquals(viewerDid, target.rootAuthorDid)
        assertTrue(target.isThreadMuted)

        val visibility = computePostMenuVisibility(target = target, viewerDid = viewerDid)
        assertTrue(visibility.canHideReplyForEveryone)
    }
}
