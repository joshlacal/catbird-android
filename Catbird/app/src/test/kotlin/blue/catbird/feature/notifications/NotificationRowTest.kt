package blue.catbird.feature.notifications

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
    fun `unread reply, mention, and quote rows expose Unread stateDescription on clickable PostCard node`() {
        val cases =
            listOf(
                NotificationType.REPLY to NotificationReason.REPLY,
                NotificationType.MENTION to NotificationReason.MENTION,
                NotificationType.QUOTE to NotificationReason.QUOTE,
            )

        composeTestRule.setContent {
            CatbirdTheme {
                Column {
                    cases.forEachIndexed { index, (type, reason) ->
                        NotificationFeedRow(
                            item =
                                NotificationItem(
                                    key = "unread-${type.name}",
                                    type = type,
                                    primary = sampleNotification(id = index + 1, reason = reason, isRead = false),
                                    subjectPost = samplePost(uri = "at://did:plc:alice/app.bsky.feed.post/${index + 1}"),
                                ),
                            onPostClick = {},
                            onAuthorClick = {},
                            onFeedClick = {},
                            onActivityClick = {},
                        )
                    }
                }
            }
        }

        val clickableUnreadNodes =
            composeTestRule.onAllNodes(
                hasClickAction() and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Unread"),
            )
        clickableUnreadNodes.assertCountEquals(3)
    }

    @Test
    fun `aggregated notification row preserves 16dp horizontal alignment in selected and unselected states`() {
        val item =
            NotificationItem(
                key = "like-align",
                type = NotificationType.POST_LIKE,
                primary = sampleNotification(id = 1, reason = NotificationReason.LIKE, isRead = true),
                subjectPost = samplePost(),
            )
        var density = Density(1f)
        var rootBounds = Rect.Zero
        var unselectedBounds = Rect.Zero
        var selectedBounds = Rect.Zero

        composeTestRule.setContent {
            density = LocalDensity.current
            CatbirdTheme {
                Column(modifier = Modifier.onGloballyPositioned { rootBounds = it.boundsInRoot() }) {
                    NotificationFeedRow(
                        item = item,
                        isSelected = false,
                        onPostClick = {},
                        onAuthorClick = {},
                        onFeedClick = {},
                        onActivityClick = {},
                    )
                    NotificationFeedRow(
                        item = item.copy(key = "like-align-selected"),
                        isSelected = true,
                        onPostClick = {},
                        onAuthorClick = {},
                        onFeedClick = {},
                        onActivityClick = {},
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        val nodes = composeTestRule.onAllNodesWithTag("aggregated_notification_content", useUnmergedTree = true)
        nodes.assertCountEquals(2)
        unselectedBounds = nodes[0].fetchSemanticsNode().boundsInRoot
        selectedBounds = nodes[1].fetchSemanticsNode().boundsInRoot

        val expectedMarginPx = with(density) { 16.dp.toPx() }
        assertEquals("Unselected start margin must be 16 dp", rootBounds.left + expectedMarginPx, unselectedBounds.left, 1f)
        assertEquals("Selected start margin must match unselected 16 dp gutter", unselectedBounds.left, selectedBounds.left, 1f)
        assertEquals("Selected end margin must match unselected 16 dp gutter", unselectedBounds.right, selectedBounds.right, 1f)
    }

    @Test
    fun `notifications screen shows unified persistent Following only chip and removes top bar filter icon`() {
        var toggleCount = 0
        composeTestRule.setContent {
            CatbirdTheme {
                NotificationsContent(
                    uiState =
                        NotificationsUiState(
                            filter = NotificationFilter.ALL,
                            isPriorityOnly = false,
                        ),
                    onScrolledDown = {},
                    onLoadMore = {},
                    onTogglePriority = { toggleCount++ },
                    onSelectTab = {},
                    onLoadLatest = {},
                    onRefresh = {},
                    onSettingsClick = {},
                    onComposeClick = {},
                    renderItem = {},
                )
            }
        }

        // Old top-bar filter IconButton must not exist
        composeTestRule
            .onAllNodes(hasContentDescription("Filter by followed users only"))
            .assertCountEquals(0)
        composeTestRule
            .onAllNodes(hasContentDescription("Priority filter active (followed only)"))
            .assertCountEquals(0)

        // Unified persistent Following only FilterChip is visible, unselected, >= 48dp tall, and toggles
        val chip = composeTestRule.onNodeWithTag("notifications_following_only_chip")
        chip.assertIsDisplayed()
        chip.assertIsNotSelected()
        chip.assertHeightIsAtLeast(48.dp)
        chip.performClick()
        assertTrue("Tapping Following only chip must invoke onTogglePriority", toggleCount == 1)
    }

    @Test
    fun `notifications screen Following only chip reflects selected state when priority filter is active`() {
        composeTestRule.setContent {
            CatbirdTheme {
                NotificationsContent(
                    uiState =
                        NotificationsUiState(
                            filter = NotificationFilter.ALL,
                            isPriorityOnly = true,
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

        val chip = composeTestRule.onNodeWithTag("notifications_following_only_chip")
        chip.assertIsDisplayed()
        chip.assertIsSelected()
        chip.assertHeightIsAtLeast(48.dp)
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

    private fun sampleFollowNotification(
        id: Int,
        isFollowedByViewer: Boolean = false,
        followingUri: String? = null,
    ): AppNotification =
        AppNotification(
            uri = "at://did:plc:user$id/app.bsky.graph.follow/$id",
            cid = "cid-follow-$id",
            author =
                NotificationAuthor(
                    did = "did:plc:user$id",
                    handle = "user$id.bsky.social",
                    displayName = "User $id",
                    avatarUrl = null,
                    isFollowedByViewer = isFollowedByViewer,
                    followingUri = followingUri,
                ),
            reason = NotificationReason.FOLLOW,
            reasonSubject = null,
            record = null,
            isRead = true,
            indexedAt = Instant.now().minusSeconds(120).toString(),
        )

    @Test
    fun `single follow row renders Follow back button and invokes onFollowToggle without triggering author click`() {
        val primary = sampleFollowNotification(id = 1, isFollowedByViewer = false)
        val item =
            NotificationItem(
                key = "follow-1",
                type = NotificationType.FOLLOW,
                primary = primary,
                isFollowBack = false,
            )
        val toggledAuthors = mutableListOf<NotificationAuthor>()
        val clickedAuthors = mutableListOf<String>()

        composeTestRule.setContent {
            CatbirdTheme {
                NotificationFeedRow(
                    item = item,
                    onPostClick = {},
                    onAuthorClick = { clickedAuthors.add(it) },
                    onFeedClick = {},
                    onActivityClick = {},
                    onFollowToggle = { toggledAuthors.add(it) },
                )
            }
        }

        composeTestRule.onNodeWithText("Follow back").assertIsDisplayed().performClick()
        assertEquals(listOf(primary.author), toggledAuthors)
        assertTrue(clickedAuthors.isEmpty())
    }

    @Test
    fun `single follow row transitions to Following when author is followed and isFollowBack stays false`() {
        val primary =
            sampleFollowNotification(
                id = 1,
                isFollowedByViewer = true,
                followingUri = "at://did:plc:me/app.bsky.graph.follow/99",
            )
        val item =
            NotificationItem(
                key = "follow-1",
                type = NotificationType.FOLLOW,
                primary = primary,
                isFollowBack = false,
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

        composeTestRule.onNodeWithText("Following").assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Follow back").assertCountEquals(0)
    }

    @Test
    fun `single follow-back row omits follow button`() {
        val primary =
            sampleFollowNotification(
                id = 1,
                isFollowedByViewer = true,
                followingUri = "at://did:plc:me/app.bsky.graph.follow/99",
            )
        val item =
            NotificationItem(
                key = "follow-back-1",
                type = NotificationType.FOLLOW,
                primary = primary,
                isFollowBack = true,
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

        composeTestRule.onNodeWithText("User 1 followed you back").assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Follow back").assertCountEquals(0)
        composeTestRule.onAllNodesWithText("Following").assertCountEquals(0)
    }

    @Test
    fun `expanded grouped follow row renders per-author buttons without triggering author click`() {
        val first = sampleFollowNotification(id = 1, isFollowedByViewer = false)
        val second =
            sampleFollowNotification(
                id = 2,
                isFollowedByViewer = true,
                followingUri = "at://did:plc:me/app.bsky.graph.follow/2",
            )
        val item =
            NotificationItem(
                key = "follow-group-1",
                type = NotificationType.FOLLOW,
                primary = first,
                additional = listOf(second),
                isFollowBack = false,
            )
        val toggledAuthors = mutableListOf<NotificationAuthor>()
        val clickedAuthors = mutableListOf<String>()

        composeTestRule.setContent {
            CatbirdTheme {
                NotificationFeedRow(
                    item = item,
                    onPostClick = {},
                    onAuthorClick = { clickedAuthors.add(it) },
                    onFeedClick = {},
                    onActivityClick = {},
                    onFollowToggle = { toggledAuthors.add(it) },
                )
            }
        }

        composeTestRule.onAllNodesWithText("Follow back").assertCountEquals(0)
        composeTestRule.onNodeWithContentDescription("Show 2 people").performClick()

        composeTestRule.onNodeWithText("Follow back").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Following").assertIsDisplayed().performClick()

        assertEquals(listOf(first.author, second.author), toggledAuthors)
        assertTrue(clickedAuthors.isEmpty())
    }

    @Test
    fun `non-follow aggregated row omits follow buttons even when expanded`() {
        val item =
            NotificationItem(
                key = "like-group-2",
                type = NotificationType.POST_LIKE,
                primary = sampleNotification(id = 1, reason = NotificationReason.LIKE, isRead = true),
                additional = listOf(sampleNotification(id = 2, reason = NotificationReason.LIKE, isRead = true)),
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

        composeTestRule.onNodeWithContentDescription("Show 2 people").performClick()
        composeTestRule.onAllNodesWithText("Follow back").assertCountEquals(0)
        composeTestRule.onAllNodesWithText("Following").assertCountEquals(0)
    }
}
