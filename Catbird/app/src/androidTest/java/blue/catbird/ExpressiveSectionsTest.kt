package blue.catbird

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationFilter
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationReason
import blue.catbird.domain.model.NotificationType
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ResolvedLiveStatus
import blue.catbird.feature.profile.ProfileHeader
import blue.catbird.feature.profile.profileTabs
import blue.catbird.feature.profile.sections.ProfileEmptyState
import blue.catbird.feature.search.PeopleResultsList
import blue.catbird.feature.search.SearchResultTabs
import blue.catbird.feature.search.SearchTab
import blue.catbird.feature.search.TabPage
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.feature.composer.ComposerTopBar
import blue.catbird.feature.notifications.NotificationFeedRow
import blue.catbird.feature.notifications.NotificationsContent
import blue.catbird.feature.notifications.NotificationsUiState
import blue.catbird.feature.profile.ProfileTab
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.SectionTabs
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExpressiveSectionsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun notificationTabsAndPriorityFilterPreserveActions() {
        val names = listOf("Morgan", "Sam", "Ada", "Lea", "Rowan", "Ari")
        val items = names.mapIndexed { index, name ->
            val type = if (index % 2 == 0) NotificationType.FOLLOW else NotificationType.POST_LIKE
            val author = NotificationAuthor("did:example:$index", "user$index.example", name, null)
            val notification = AppNotification(
                uri = "at://did:example:$index/app.bsky.graph.follow/$index",
                cid = "fixture-$index",
                author = author,
                reason = if (type == NotificationType.FOLLOW) NotificationReason.FOLLOW else NotificationReason.LIKE,
                reasonSubject = null,
                record = null,
                isRead = index > 1,
                indexedAt = "2026-11-24T11:30:00Z",
            )
            NotificationItem(key = notification.uri, type = type, primary = notification)
        }
        var refreshCount = 0
        var openedAuthor: String? = null
        compose.setContent {
            var filter by remember { mutableStateOf(NotificationFilter.ALL) }
            var priority by remember { mutableStateOf(false) }
            CatbirdTheme(dynamicColor = false, darkTheme = false) {
                NotificationsContent(
                    uiState = NotificationsUiState(
                        filter = filter,
                        items = if (filter == NotificationFilter.ALL) items else emptyList(),
                        isPriorityOnly = priority,
                        isLoading = false,
                        hasUnread = filter == NotificationFilter.MENTIONS,
                    ),
                    onScrolledDown = {},
                    onLoadMore = {},
                    onTogglePriority = { priority = !priority },
                    onSelectTab = { filter = it },
                    onLoadLatest = { refreshCount++ },
                    onRefresh = {},
                    onSettingsClick = {},
                    onComposeClick = {},
                ) { item ->
                    NotificationFeedRow(item, onPostClick = {}, onAuthorClick = { openedAuthor = it }, onFeedClick = {}, onActivityClick = {})
                }
            }
        }

        compose.onNodeWithText("All").assertIsSelected().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Morgan followed you", substring = true).assertIsDisplayed()
        captureExpressiveScreen("notifications-populated", compose.onRoot())
        // The avatar strip has its own expand gesture. Tap the actual headline.
        compose.onNodeWithText("Morgan followed you", substring = true, useUnmergedTree = true)
            .performTouchInput { click() }
        compose.runOnIdle { assertEquals("did:example:0", openedAuthor) }
        compose.onNodeWithText("Mentions").assertIsNotSelected().performClick()
        compose.onNodeWithText("Mentions").assertIsSelected().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.notifications_empty_mentions)).assertIsDisplayed()
        compose.onNodeWithText("All").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Unread"))
        compose.onNodeWithContentDescription("Filter by followed users only").performClick()
        compose.onNodeWithText("Following only").performClick()
        compose.onNodeWithText("Following only").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, refreshCount) }
    }

    @Test
    fun narrowLargeTextRtlProfileTabsScrollAndSelect() {
        compose.setContent {
            var selected by remember { mutableStateOf(ProfileTab.POSTS) }
            val density = LocalDensity.current.density
            CatbirdTheme(dynamicColor = false) {
                CompositionLocalProvider(
                    LocalDensity provides Density(density, fontScale = 1.8f),
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                ) {
                    Box(Modifier.width(235.dp)) {
                        SectionTabs(
                            tabs = ProfileTab.entries,
                            selected = selected,
                            label = { it.label },
                            onSelect = { selected = it },
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("Posts").assertIsSelected()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(ProfileTab.STARTER_PACKS.ordinal)
        compose.onNodeWithText("Starter Packs").assertIsDisplayed().performClick().assertIsSelected()
    }

    @Test
    fun peopleResultFiltersRevealProfilesAndOpenSelectedAuthor() {
        val names = listOf("Morgan Park", "Park Bird Club", "Adrian Park")
        val profiles = names.mapIndexed { index, name ->
            ProfileView(
                did = "did:example:park$index",
                handle = "park$index.example",
                displayName = name,
                avatarUrl = null,
                description = null,
            )
        }
        var opened: String? = null
        compose.setContent {
            var selected by remember { mutableStateOf(SearchTab.TOP) }
            CatbirdTheme(dynamicColor = false, darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        SearchResultTabs(SearchTab.entries, selected, onSelect = { selected = it })
                        if (selected == SearchTab.PEOPLE) {
                            PeopleResultsList(
                                page = TabPage(items = profiles, isFetched = true),
                                query = "park",
                                onAuthorClick = { opened = it },
                                onLoadMore = {},
                                onRefresh = {},
                                isRefreshing = false,
                            )
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("People").performClick().assertIsSelected()
        compose.onNodeWithText("Park Bird Club").assertIsDisplayed()
        captureExpressiveScreen("search-populated-components", compose.onRoot())
        compose.onNodeWithText("Park Bird Club").performClick()
        compose.runOnIdle { assertEquals(profiles[1].did, opened) }
    }

    @Test
    fun profileHeaderAndConnectedViewsRemainActionableTogether() {
        val profile = ProfileDetailed(
            did = "did:example:morgan", handle = "morgan.example", displayName = "Morgan Park",
            description = "Photographing shorebirds and the places they call home.",
            avatarUrl = null, bannerUrl = null, followersCount = 325, followsCount = 132, postsCount = 0,
        )
        var follows = 0
        compose.setContent {
            var selected by remember { mutableStateOf(ProfileTab.POSTS) }
            CatbirdTheme(dynamicColor = false, darkTheme = true) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        ProfileHeader(
                            profile = profile, isMe = false, hasSession = true,
                            moderation = remember { ModerationDecision(emptyList(), false) },
                            resolvedLiveStatus = ResolvedLiveStatus.NOT_LIVE,
                            suggestedFollows = emptyList(), showSuggestedFollows = false,
                            onFollow = { follows++ }, onUnfollow = {}, onUnblock = {},
                            onEditProfile = {}, onInviteFriends = {}, onMessage = {},
                            onFollowersClick = {}, onFollowingClick = {}, onKnownFollowersClick = {},
                            onShowModerationDetails = {}, onDismissSuggestedFollows = {},
                            onSuggestedProfileClick = {}, onSuggestedProfileToggleFollow = {},
                            onBack = {}, menu = {},
                        )
                        SectionTabs(
                            tabs = profileTabs(profile, isMe = false, hasSession = true),
                            selected = selected,
                            label = { it.label },
                            onSelect = { selected = it },
                        )
                        ProfileEmptyState(if (selected == ProfileTab.MEDIA) "No media yet" else "No posts yet")
                    }
                }
            }
        }
        compose.onNodeWithText("Morgan Park").assertIsDisplayed()
        compose.onNodeWithText("Media").performClick().assertIsSelected()
        compose.onNodeWithText("No media yet").assertIsDisplayed()
        captureExpressiveScreen("profile-populated-components", compose.onRoot())
        compose.onNodeWithText("+ Follow").performClick()
        compose.runOnIdle { assertEquals(1, follows) }
    }

    @Test
    fun composerActionsFollowDraftAndPublishState() {
        var closed = 0
        var drafts = 0
        var posts = 0
        val canPost = mutableStateOf(false)
        val isPosting = mutableStateOf(false)
        val reply = mutableStateOf(false)
        compose.setContent {
            CatbirdTheme(dynamicColor = false) {
                ComposerTopBar(
                    title = if (reply.value) "Reply" else "New Post",
                    postLabel = if (isPosting.value) "Posting..." else "Post",
                    canPost = canPost.value,
                    isPosting = isPosting.value,
                    onClose = { closed++ },
                    onDrafts = if (reply.value) null else { { drafts++ } },
                    onPost = { posts++ },
                )
            }
        }
        compose.onNodeWithText("Post").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Drafts").performClick()
        compose.runOnIdle { canPost.value = true }
        compose.onNodeWithText("Post").performClick()
        compose.runOnIdle {
            isPosting.value = true
            reply.value = true
        }
        compose.onNodeWithText("Reply").assertIsDisplayed()
        compose.onNodeWithContentDescription("Drafts").assertDoesNotExist()
        compose.onNodeWithContentDescription("Posting...").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close").performClick()
        compose.runOnIdle {
            assertEquals(1, drafts)
            assertEquals(1, posts)
            assertEquals(1, closed)
        }
    }
}
