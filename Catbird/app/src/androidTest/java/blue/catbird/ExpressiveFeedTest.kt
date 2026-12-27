package blue.catbird

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.feed.FeedPageState
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.feed.FeedRow
import blue.catbird.domain.feed.FeedSlice
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedReason
import blue.catbird.domain.model.FeedReplyRef
import blue.catbird.feature.home.FeedHeader
import blue.catbird.feature.home.NoFeedsPinnedState
import blue.catbird.feature.home.rememberFeedScrollBehavior
import blue.catbird.navigation.TopLevelDestination
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.PostSpacing
import blue.catbird.ui.CatbirdDestinationScaffold
import blue.catbird.ui.adaptive.adaptiveContentWidth
import blue.catbird.ui.calculateAdaptiveNavigationSuiteType
import blue.catbird.ui.feed.FeedCardSkeleton
import blue.catbird.ui.feed.FeedPageList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(AndroidJUnit4::class)
class ExpressiveFeedTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun populatedFeedExposesPostComposeDrawerAndAccountActions() {
        val posts = populatedPosts()
        val rows = feedRows(posts)
        val feeds = sources("Following", "Discover", "Field notes")
        val actions = mutableListOf<String>()
        lateinit var inputMode: InputModeManager
        ui.setContent {
            inputMode = LocalInputModeManager.current
            var selected by remember { mutableIntStateOf(0) }
            CatbirdTheme(dynamicColor = false) {
                CatbirdDestinationScaffold(
                    layoutType = calculateAdaptiveNavigationSuiteType(currentWindowAdaptiveInfo()),
                    currentTab = TopLevelDestination.Home.route,
                    unreadChatCount = 0,
                    notificationBadgeLabel = "",
                    onSelect = {},
                ) {
                    val behavior = rememberFeedScrollBehavior()
                    Scaffold(
                        modifier = Modifier.nestedScroll(behavior.nestedScrollConnection),
                        topBar = {
                            FeedHeader(
                                feeds = feeds,
                                selectedIndex = selected,
                                avatarUrl = null,
                                onOpenFeeds = { actions += "drawer" },
                                onOpenAccount = { actions += "account" },
                                onSelectFeed = { selected = it },
                                onNewPost = { actions += "compose" },
                                scrollBehavior = behavior,
                            )
                        },
                    ) { insets ->
                        FeedPageList(
                            state = FeedPageState(rows = rows, hasMore = false),
                            descriptor = FeedDescriptor.Following,
                            listState = rememberLazyListState(),
                            onRefresh = {},
                            onLoadMore = {},
                            onRetryLoadMore = {},
                            onPostClick = { actions += it.uri },
                            onAuthorClick = {},
                            onLikeClick = {},
                            onRepostClick = {},
                            contentPadding = PaddingValues(bottom = PostSpacing.Bottom),
                            modifier = Modifier.padding(insets).adaptiveContentWidth(),
                        )
                    }
                }
            }
        }
        verifyFeedLayout(rows.lastIndex, inputMode)
        ui.onNodeWithContentDescription("Open feeds").performClick()
        ui.onNodeWithContentDescription("Open account menu").performClick()
        ui.onNodeWithTag("fab_compose").performClick()
        ui.runOnIdle { assertEquals(listOf(posts.first().uri, "drawer", "account", "compose"), actions) }
    }

    @Test
    fun contextLabelsAlignWithTextAndLeaveOneGutterBeforeAuthors() {
        val source = post("moss", "Moss Journal", "A bird in the marsh.")
        val repost = post("jo", "Jo Blake", "An early start.").copy(reason = FeedReason.Repost(source.author, source.indexedAt))
        val reply = post("river", "River Journal", "Same here.").copy(reply = FeedReplyRef(source.author, source.author))
        val rows =
            listOf(repost, reply).map { item ->
                val slice = FeedSlice(item.uri, listOf(item), item.uri, isIncompleteThread = false)
                FeedRow.Slice(slice, 0, showReplyTo = item.reply != null, key = item.uri)
            }
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                FeedPageList(
                    state = FeedPageState(rows = rows, hasMore = false),
                    descriptor = FeedDescriptor.Following,
                    listState = rememberLazyListState(),
                    onRefresh = {},
                    onLoadMore = {},
                    onRetryLoadMore = {},
                    onPostClick = {},
                    onAuthorClick = {},
                    onLikeClick = {},
                    onRepostClick = {},
                )
            }
        }
        val labels = listOf("Reposted by Moss Journal", "Replying to @moss.example")
        for ((index, author) in listOf("Jo Blake", "River Journal").withIndex()) {
            val label = ui.onNodeWithText(labels[index], useUnmergedTree = true).getUnclippedBoundsInRoot()
            val name = ui.onNodeWithText(author, useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertEquals(label.left.value, name.left.value, 1f)
            assertEquals(8f, (name.top - label.bottom).value, 1f)
        }
        captureExpressiveScreen("feed-context", ui.onRoot())
    }

    @Test
    fun repostBannerOpensTheReposterAndThePostStillOpensItsThread() {
        val source = post("moss", "Moss Journal With A Much Longer Display Name", "A bird in the marsh.")
        val repost = post("jo", "Jo Blake", "An early start.").copy(reason = FeedReason.Repost(source.author, source.indexedAt))
        val slice = FeedSlice(repost.uri, listOf(repost), repost.uri, isIncompleteThread = false)
        val opened = mutableListOf<String>()
        var direction by mutableStateOf(LayoutDirection.Ltr)
        ui.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(
                LocalDensity provides Density(density, fontScale = 2f),
                LocalLayoutDirection provides direction,
            ) {
                CatbirdTheme(dynamicColor = false) {
                    FeedPageList(
                        state =
                            FeedPageState(
                                rows = listOf(FeedRow.Slice(slice, 0, showReplyTo = false, key = repost.uri)),
                                hasMore = false,
                            ),
                        descriptor = FeedDescriptor.Following,
                        listState = rememberLazyListState(),
                        onRefresh = {},
                        onLoadMore = {},
                        onRetryLoadMore = {},
                        onPostClick = { opened += "thread:${it.uri}" },
                        onAuthorClick = { opened += "profile:$it" },
                        onLikeClick = {},
                        onRepostClick = {},
                        modifier = Modifier.width(320.dp),
                    )
                }
            }
        }
        for (next in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            ui.runOnIdle {
                direction = next
                opened.clear()
            }
            val banner = ui.onNodeWithText("Reposted by ${source.author.displayName}")
            banner.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val bounds = banner.getUnclippedBoundsInRoot()
            assertTrue("Banner leaves the row: $bounds", bounds.left >= 0.dp && bounds.right <= 320.dp)
            captureExpressiveScreen("repost-banner-$next", ui.onRoot())
            banner.performClick()
            ui.onNodeWithText("An early start.", useUnmergedTree = true).performClick()
            ui.runOnIdle { assertEquals(listOf("profile:${source.author.did}", "thread:${repost.uri}"), opened) }
        }
    }

    @Test
    fun loadingRowsKeepTheFeedGutters() {
        ui.setContent { CatbirdTheme(dynamicColor = false) { FeedCardSkeleton(count = 3) } }
        captureExpressiveScreen("feed-skeleton", ui.onRoot())
    }

    private fun populatedPosts() =
        listOf(
            post("lena", "Lena Park", "Sketching the seed heads that stayed standing through the first frost."),
            post("river", "River Journal", "A kingfisher spent the morning fishing from the same low branch."),
            post("mika", "Mika Silva", "The tiny bookshop on the corner has a whole shelf for local field guides."),
            post("jo", "Jo Blake", "Back from the marsh trail just before the rain arrived."),
        )

    private fun feedRows(posts: List<FeedPost>) =
        posts.map { post ->
            val slice = FeedSlice(post.uri, listOf(post), post.uri, isIncompleteThread = false)
            FeedRow.Slice(slice, 0, showReplyTo = false, key = post.uri)
        }

    private fun verifyFeedLayout(
        lastIndex: Int,
        inputMode: InputModeManager,
    ) {
        for (label in listOf("Open feeds", "Open account menu")) {
            ui
                .onNodeWithContentDescription(label)
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
        ui.onNodeWithTag("feed_list").assertIsDisplayed()
        ui.onAllNodesWithTag("post_card")[0].assertIsDisplayed()
        ui.waitForIdle()
        assertComposeClearOfPosts()
        captureExpressiveScreen("home-populated", ui.onRoot())
        ui.onAllNodesWithTag("post_card")[0].performClick()
        ui.onNodeWithTag("feed_list").performScrollToIndex(lastIndex)
        ui.waitForIdle()
        assertComposeClearOfPosts()
        captureExpressiveScreen("home-end", ui.onRoot())
        ui.onNodeWithTag("feed_list").performTouchInput { swipeUp() }
        ui.waitForIdle()
        ui.onNodeWithText("Following").assertIsSelected().assertIsDisplayed()
        captureExpressiveScreen("home-reading", ui.onRoot())
        ui.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        ui.waitForIdle()
        ui
            .onNodeWithTag("fab_compose")
            .requestFocus()
            .assertIsFocused()
            .assertIsDisplayed()
        ui.onNodeWithTag("feed_list").performTouchInput { swipeUp() }
        ui.onNodeWithTag("feed_list").performTouchInput { swipeDown(endY = centerY + 80.dp.toPx(), startY = centerY) }
        ui.waitForIdle()
        assertComposeClearOfPosts()
    }

    private fun assertComposeClearOfPosts() {
        val action =
            ui
                .onNodeWithTag("fab_compose")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(56.dp)
                .assertHeightIsAtLeast(56.dp)
                .fetchSemanticsNode()
        val compose = action.boundsInRoot
        val spokenText = action.config.getOrNull(SemanticsProperties.Text).orEmpty()
        val descriptions = action.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        val label = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.home_new_post)
        assertEquals(listOf(label), spokenText.map { it.text } + descriptions)
        val account = ui.onNodeWithContentDescription("Open account menu").fetchSemanticsNode().boundsInRoot
        val menu = ui.onNodeWithContentDescription("Open feeds").fetchSemanticsNode().boundsInRoot
        val title = ui.onNodeWithTag("feed_title").fetchSemanticsNode().boundsInRoot
        val gap = with(ui.density) { 8.dp.roundToPx() }
        val titleGap = maxOf(title.left - menu.right, menu.left - title.right)
        val actionGap = maxOf(account.left - compose.right, compose.left - account.right)
        assertTrue("The title needs space after the feed menu", titleGap >= gap)
        assertTrue("Compose needs space beside the account button", actionGap >= gap)
        val posts = ui.onAllNodesWithTag("post_card").fetchSemanticsNodes()
        assertTrue("Compose must stay clear of every visible post", posts.none { compose.overlaps(it.boundsInRoot) })
    }

    @Test
    fun headerKeepsSingleFeedNameAndOneComposeAtLargeFontScale() {
        val name = "Birding on the north coast"
        ui.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(
                LocalDensity provides Density(density, 2f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                CatbirdTheme(dynamicColor = false) {
                    Box(Modifier.width(320.dp)) {
                        FeedHeader(sources(name), 0, null, {}, {}, {}, {})
                    }
                }
            }
        }
        ui.onNodeWithText(name).assertIsDisplayed()
        assertComposeClearOfPosts()
        ui.onNodeWithTag("feed_switcher").assertDoesNotExist()
        captureExpressiveScreen("home-single-large", ui.onRoot())
    }

    @Test
    fun pinnedFeedsCanSelectReselectAndBringOffscreenFeedIntoView() {
        val feeds = sources("Following", "Discover", "Field notes", "Books and reading", "Art and illustration")
        val choices = mutableListOf<Int>()
        ui.setContent {
            var selected by remember { mutableIntStateOf(0) }
            CatbirdTheme(dynamicColor = false) {
                Box(Modifier.width(300.dp)) {
                    FeedHeader(feeds, selected, null, {}, {}, { index ->
                        choices += index
                        selected = index
                    }, {})
                }
            }
        }
        ui.onNodeWithText("Home").assertIsDisplayed()
        ui.onNodeWithText("Following").assertIsDisplayed()
        val role = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        ui.onNode(role and hasText("Following")).assertIsSelected()
        ui
            .onNode(role and hasText("Discover"))
            .performClick()
            .assertIsSelected()
            .performClick()
        ui.onNodeWithTag("feed_switcher").performScrollToIndex(feeds.lastIndex)
        ui
            .onNode(role and hasText(feeds.last().displayName))
            .performClick()
            .assertIsSelected()
            .assertIsDisplayed()
        ui.runOnIdle { assertEquals(listOf(1, 1, feeds.lastIndex), choices) }
    }

    @Test
    fun emptyPinnedStateKeepsBothRecoveryActionsReachableAtLargeFontScale() {
        val actions = mutableListOf<String>()
        ui.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                CatbirdTheme(dynamicColor = false) {
                    NoFeedsPinnedState(
                        onAddRecommendedFeeds = { actions += "recommendations" },
                        onManageFeeds = { actions += "manage" },
                    )
                }
            }
        }
        ui.onNodeWithText("No feeds pinned").performScrollTo().assertIsDisplayed()
        ui
            .onNodeWithText("Add recommended feeds")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        ui
            .onNodeWithText("Manage my feeds")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        ui.runOnIdle { assertEquals(listOf("recommendations", "manage"), actions) }
    }

    @Test
    fun navigationRailPreservesSelectionBadgesAndReselection() {
        val actions = mutableListOf<TopLevelDestination>()
        ui.setContent {
            var destination by remember { mutableStateOf(TopLevelDestination.Home) }
            CatbirdTheme(dynamicColor = false) {
                CatbirdDestinationScaffold(
                    layoutType = NavigationSuiteType.NavigationRail,
                    currentTab = destination.route,
                    unreadChatCount = 101,
                    notificationBadgeLabel = "4",
                    onSelect = {
                        destination = it
                        actions += it
                    },
                ) { Box(Modifier.fillMaxSize()) }
            }
        }
        ui.onNodeWithText("99+", useUnmergedTree = true).assertIsDisplayed()
        ui.onNodeWithText("4", useUnmergedTree = true).assertIsDisplayed()
        ui
            .onNodeWithText("Chats")
            .performClick()
            .assertIsSelected()
            .performClick()
        ui.runOnIdle { assertEquals(listOf(TopLevelDestination.Chats, TopLevelDestination.Chats), actions) }
    }

    private fun sources(vararg labels: String) =
        labels.mapIndexed { index, label ->
            val descriptor = if (index == 0) FeedDescriptor.Following else FeedDescriptor.Feedgen("feed/$index")
            FeedSourceInfo(null, descriptor, descriptor.key, label, null, null, null, null, false, null, null)
        }

    private fun post(
        handle: String,
        name: String,
        text: String,
    ) = FeedPost(
        uri = "at://did:example:$handle/app.bsky.feed.post/1",
        cid = handle,
        author = FeedAuthor("did:example:$handle", "$handle.example", name, null),
        text = text,
        indexedAt = "2026-11-24T12:00:00Z",
        replyCount = 0,
        repostCount = 0,
        likeCount = 0,
        quoteCount = 0,
        isLiked = false,
        isReposted = false,
        isBookmarked = false,
        likeUri = null,
        repostUri = null,
        embed = null,
        reason = null,
        reply = null,
    )
}
