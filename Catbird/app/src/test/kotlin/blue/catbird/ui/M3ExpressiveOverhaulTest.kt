package blue.catbird.ui

import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.feed.FeedRow
import blue.catbird.domain.feed.FeedSlice
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.feature.home.FeedPickerDrawerContent
import blue.catbird.theme.AccentColor
import blue.catbird.theme.CatbirdEditorialTypography
import blue.catbird.theme.CatbirdShapes
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.CatbirdTypography
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.formatRelativeTime
import blue.catbird.ui.components.toPostCardData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class M3ExpressiveOverhaulTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleFeedPost(
        uri: String = "at://did:plc:alice/app.bsky.feed.post/1",
        text: String = "Hello Material 3 Expressive!",
        indexedAt: String = "2026-10-13T12:00:00Z",
        isLiked: Boolean = false,
        isBookmarked: Boolean = false,
    ) = FeedPost(
        uri = uri,
        cid = "cid-1",
        author =
            FeedAuthor(
                did = "did:plc:alice",
                handle = "alice.bsky.social",
                displayName = "Alice Expressive",
                avatarUrl = "https://cdn.bsky.app/img/avatar/plain/did:plc:alice/abc@jpeg",
            ),
        text = text,
        indexedAt = indexedAt,
        likeCount = 14,
        repostCount = 5,
        quoteCount = 1,
        replyCount = 2,
        isLiked = isLiked,
        isReposted = false,
        isBookmarked = isBookmarked,
        likeUri = if (isLiked) "at://did:plc:viewer/app.bsky.feed.like/1" else null,
        repostUri = null,
        embed = null,
        reason = null,
        reply = null,
    )

    // =========================================================================
    // Wave 1: Precomputed PostCardData, Timestamp Fast-Path & FeedRow Caching
    // =========================================================================

    @Test
    fun `toPostCardData precomputes formattedTimeAgo and preserves identity in FeedRow Slice`() {
        val post = sampleFeedPost()

        val precomputed = post.toPostCardData()
        assertTrue("formattedTimeAgo should be non-blank for valid ISO timestamp", precomputed.formattedTimeAgo.isNotBlank())

        val slice =
            FeedSlice(
                key = "slice-1",
                items = listOf(post),
                rootUri = post.uri,
                isIncompleteThread = false,
            )
        val row =
            FeedRow.Slice(
                slice = slice,
                indexInSlice = 0,
                showReplyTo = false,
                key = "row-1",
                cardData = precomputed,
            )

        assertSame("FeedRow.Slice must retain exact precomputed PostCardData reference", precomputed, row.cardData)
    }

    @Test
    fun `formatRelativeTime fast-paths non-ISO strings without throwing`() {
        assertEquals("", formatRelativeTime(""))
        assertEquals("", formatRelativeTime("   "))
        assertEquals("10m", formatRelativeTime("10m"))
        assertEquals("just now", formatRelativeTime("just now"))
        assertEquals("2h", formatRelativeTime("2h"))
    }

    // =========================================================================
    // Wave 2: Material 3 Expressive Shapes, Accents & Variable Editorial Type
    // =========================================================================

    @Test
    fun `AccentColor fromTokenKey maps all brand palettes and defaults unknown to Catbird`() {
        assertEquals(AccentColor.Catbird, AccentColor.fromTokenKey("catbird"))
        assertEquals(AccentColor.Twilight, AccentColor.fromTokenKey("twilight"))
        assertEquals(AccentColor.Lavender, AccentColor.fromTokenKey("lavender"))
        assertEquals(AccentColor.Sunrise, AccentColor.fromTokenKey("sunrise"))
        assertEquals(AccentColor.Aurora, AccentColor.fromTokenKey("aurora"))
        assertEquals(AccentColor.Dusk, AccentColor.fromTokenKey("dusk"))
        assertEquals(AccentColor.Midnight, AccentColor.fromTokenKey("midnight"))
        assertEquals(AccentColor.Twilight, AccentColor.fromTokenKey("TWILIGHT"))
        assertEquals(AccentColor.Sunrise, AccentColor.fromTokenKey("  SuNrIsE "))
        assertEquals(AccentColor.Catbird, AccentColor.fromTokenKey("unknown_accent"))
        assertEquals(AccentColor.Catbird, AccentColor.fromTokenKey(""))
    }

    @Test
    fun `CatbirdShapes uses M3 Expressive corner radii`() {
        assertEquals(RoundedCornerShape(8.dp), CatbirdShapes.extraSmall)
        assertEquals(RoundedCornerShape(12.dp), CatbirdShapes.small)
        assertEquals(RoundedCornerShape(18.dp), CatbirdShapes.medium)
        assertEquals(RoundedCornerShape(24.dp), CatbirdShapes.large)
        assertEquals(RoundedCornerShape(32.dp), CatbirdShapes.extraLarge)
    }

    @Test
    fun `CatbirdEditorialTypography differentiates headline and title styles from standard CatbirdTypography`() {
        assertNotEquals(
            "Editorial typography should differ from standard typography on displaySmall",
            CatbirdTypography.displaySmall.fontFamily,
            CatbirdEditorialTypography.displaySmall.fontFamily,
        )
        assertNotEquals(
            "Editorial typography should differ from standard typography on headlineLarge",
            CatbirdTypography.headlineLarge.fontFamily,
            CatbirdEditorialTypography.headlineLarge.fontFamily,
        )
        assertNotEquals(
            "Editorial typography should differ from standard typography on titleLarge",
            CatbirdTypography.titleLarge.fontFamily,
            CatbirdEditorialTypography.titleLarge.fontFamily,
        )
        assertNotEquals(
            "Editorial typography should differ from standard typography on titleMedium",
            CatbirdTypography.titleMedium.fontFamily,
            CatbirdEditorialTypography.titleMedium.fontFamily,
        )
        assertNotEquals(
            "Editorial typography should differ from standard typography on titleSmall",
            CatbirdTypography.titleSmall.fontFamily,
            CatbirdEditorialTypography.titleSmall.fontFamily,
        )
        assertEquals(
            "Body medium should remain readable sans-serif across both scales",
            CatbirdTypography.bodyMedium,
            CatbirdEditorialTypography.bodyMedium,
        )
    }

    @Test
    fun `CatbirdTheme applies selected accent color to primary and secondaryContainer roles`() {
        var sunrisePrimary: androidx.compose.ui.graphics.Color? = null
        var sunriseSecondaryContainer: androidx.compose.ui.graphics.Color? = null
        var duskPrimary: androidx.compose.ui.graphics.Color? = null
        var duskSecondaryContainer: androidx.compose.ui.graphics.Color? = null
        var catbirdSecondaryContainer: androidx.compose.ui.graphics.Color? = null

        composeTestRule.setContent {
            CatbirdTheme(
                darkTheme = true,
                dynamicColor = false,
                accentColor = AccentColor.Catbird,
                useEditorialTypography = false,
            ) {
                catbirdSecondaryContainer = androidx.compose.material3.MaterialTheme.colorScheme.secondaryContainer
            }
            CatbirdTheme(
                darkTheme = true,
                dynamicColor = false,
                accentColor = AccentColor.Sunrise,
                useEditorialTypography = true,
            ) {
                sunrisePrimary = androidx.compose.material3.MaterialTheme.colorScheme.primary
                sunriseSecondaryContainer = androidx.compose.material3.MaterialTheme.colorScheme.secondaryContainer
            }
            CatbirdTheme(
                darkTheme = true,
                dynamicColor = false,
                accentColor = AccentColor.Dusk,
                useEditorialTypography = false,
            ) {
                duskPrimary = androidx.compose.material3.MaterialTheme.colorScheme.primary
                duskSecondaryContainer = androidx.compose.material3.MaterialTheme.colorScheme.secondaryContainer
            }
        }

        assertNotNull(sunrisePrimary)
        assertNotNull(duskPrimary)
        assertNotEquals("Sunrise and Dusk accents must produce distinct primary colors", sunrisePrimary, duskPrimary)
        assertNotEquals(
            "Dusk accent must tint secondaryContainer away from default Catbird Blue so NavigationBar pills match",
            catbirdSecondaryContainer,
            duskSecondaryContainer,
        )
        assertNotEquals(
            "Sunrise and Dusk accents must produce distinct secondaryContainer colors",
            sunriseSecondaryContainer,
            duskSecondaryContainer,
        )
        assertEquals(AccentColor.Sunrise.dark, sunrisePrimary)
        assertEquals(AccentColor.Dusk.dark, duskPrimary)
    }

    // =========================================================================
    // Wave 3: Expressive PostCard & Hydrated FeedPickerDrawerContent
    // =========================================================================

    @Test
    fun `PostCard renders two-tier author header, overflow menu, and 5-slot action bar`() {
        val post =
            sampleFeedPost(
                uri = "at://did:plc:alice/app.bsky.feed.post/42",
                text = "Testing the two-tier M3 Expressive PostCard header and action pills.",
                indexedAt = "5m",
                isLiked = true,
                isBookmarked = true,
            )

        var showMoreClicked = false
        var reportClicked = false
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, dynamicColor = false) {
                PostCard(
                    post = post,
                    precomputedCardData = post.toPostCardData(),
                    onBookmark = {},
                    onShowMore = { showMoreClicked = true },
                    onShowLess = {},
                    onReport = { reportClicked = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Alice Expressive", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText(" · 5m", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("@alice.bsky.social", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("More options", useUnmergedTree = true).assertIsDisplayed().performClick()

        // Default overflow menu should show Bookmark, Show more/less, and Report post
        composeTestRule.onNodeWithText("Remove bookmark").assertIsDisplayed()
        composeTestRule.onNodeWithText("Show less like this").assertIsDisplayed()
        composeTestRule.onNodeWithText("Report post").assertIsDisplayed()
        composeTestRule.onNodeWithText("Show more like this").assertIsDisplayed().performClick()
        assertTrue("Clicking Show more like this in overflow menu must invoke onShowMoreClick", showMoreClicked)
    }

    @Test
    fun `FeedPickerDrawerContent renders hydrated pinned and saved feeds with creator handles and pin toggles`() {
        val pinnedDiscover =
            FeedSourceInfo(
                savedFeed =
                    SavedFeed(
                        id = "sf-2",
                        type = SavedFeedType.FEED,
                        value = "at://did:plc:bsky/app.bsky.feed.generator/whats-hot",
                        pinned = true,
                    ),
                descriptor = FeedDescriptor.Feedgen("at://did:plc:bsky/app.bsky.feed.generator/whats-hot"),
                uri = "at://did:plc:bsky/app.bsky.feed.generator/whats-hot",
                displayName = "Discover",
                avatarUrl = "https://cdn.bsky.app/img/avatar/plain/did:plc:bsky/discover@jpeg",
                creatorDid = "did:plc:bsky",
                creatorHandle = "bsky.app",
                likeCount = 12000,
                acceptsInteractions = true,
                generatorDid = "did:web:discover.bsky.app",
                contentMode = null,
            )
        val unpinnedScience =
            FeedSourceInfo(
                savedFeed =
                    SavedFeed(
                        id = "sf-3",
                        type = SavedFeedType.FEED,
                        value = "at://did:plc:sci/app.bsky.feed.generator/science",
                        pinned = false,
                    ),
                descriptor = FeedDescriptor.Feedgen("at://did:plc:sci/app.bsky.feed.generator/science"),
                uri = "at://did:plc:sci/app.bsky.feed.generator/science",
                displayName = "Science Feed",
                avatarUrl = null,
                creatorDid = "did:plc:sci",
                creatorHandle = "bossett.bsky.social",
                likeCount = 500,
                acceptsInteractions = false,
                generatorDid = "did:web:sci.example",
                contentMode = null,
            )

        var toggledFeed: SavedFeed? = null
        var manageClicked = false

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, dynamicColor = false) {
                FeedPickerDrawerContent(
                    pinnedFeedInfos = listOf(pinnedDiscover),
                    unpinnedFeedInfos = listOf(unpinnedScience),
                    selectedPinnedIndex = 0,
                    onPinnedFeedInfoSelected = { _, _ -> },
                    onTogglePin = { feed -> toggledFeed = feed },
                    onDiscoverFeeds = {},
                    onManageFeeds = { manageClicked = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Your Feeds", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("PINNED TO HOME", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("SAVED FEEDS", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("by @bsky.app", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Science Feed", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("by @bossett.bsky.social", useUnmergedTree = true).performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithContentDescription("Pin Science Feed").performClick()
        assertEquals("sf-3", toggledFeed?.id)

        composeTestRule.onNodeWithText("Manage").performClick()
        assertTrue(manageClicked)
    }

    // =========================================================================
    // Wave 4: Facet Highlighting, LoadLatestPill States, ComposerFooter & Avatar Monogram
    // =========================================================================

    @Test
    fun `rememberHighlightedPostText styles mentions Unicode hashtags and links while stripping trailing punctuation and skipping abbreviations`() {
        var annotated: androidx.compose.ui.text.AnnotatedString? = null
        var unicodeAnnotated: androidx.compose.ui.text.AnnotatedString? = null
        var plainAnnotated: androidx.compose.ui.text.AnnotatedString? = null

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, dynamicColor = false) {
                annotated =
                    blue.catbird.ui.components.rememberHighlightedPostText(
                        "Shoutout to (@alice.bsky.social). For #Material3Expressive at https://catbird.blue! Visit bsky.app/profile/alice.",
                    )
                unicodeAnnotated =
                    blue.catbird.ui.components.rememberHighlightedPostText(
                        "Unicode tags #йобанарусня and #日本語タグ work, while #123 does not.",
                    )
                plainAnnotated =
                    blue.catbird.ui.components.rememberHighlightedPostText(
                        "Plain text e.g. version 1.5 or i.e. done.Now with no facets.",
                    )
            }
        }

        val result = annotated!!
        val matchedTokens = result.spanStyles.map { result.text.substring(it.start, it.end) }
        assertEquals(
            listOf("@alice.bsky.social", "#Material3Expressive", "https://catbird.blue", "bsky.app/profile/alice"),
            matchedTokens,
        )

        val unicodeResult = unicodeAnnotated!!
        val unicodeTokens = unicodeResult.spanStyles.map { unicodeResult.text.substring(it.start, it.end) }
        assertEquals(
            listOf("#йобанарусня", "#日本語タグ"),
            unicodeTokens,
        )

        val plainResult = plainAnnotated!!
        assertTrue(
            "Abbreviations (e.g., i.e.), decimals (1.5), and sentence-boundary typos (done.Now) must have zero span styles, got: ${
                plainResult.spanStyles.map { plainResult.text.substring(it.start, it.end) }
            }",
            plainResult.spanStyles.isEmpty(),
        )
    }

    @Test
    fun `LoadLatestPill distinguishes Load new posts from Back to top`() {
        var clickedCount = 0
        val showNewState = androidx.compose.runtime.mutableStateOf(true)

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, dynamicColor = false) {
                blue.catbird.ui.feed.LoadLatestPill(
                    visible = true,
                    hasNewPosts = showNewState.value,
                    onClick = { clickedCount++ },
                )
            }
        }

        composeTestRule.onNodeWithText("Load new posts").assertIsDisplayed().performClick()
        assertEquals(1, clickedCount)

        showNewState.value = false
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Back to top").assertIsDisplayed().performClick()
        assertEquals(2, clickedCount)
    }

    @Test
    fun `ComposerFooter preserves expressive portrait pills even when IME keyboard is open`() {
        val draft =
            blue.catbird.feature.composer.state.ComposerPostDraft(
                id = "draft-1",
                text = "Building expressive Android UI!",
            )
        val threadState =
            blue.catbird.feature.composer.state.ComposerThreadState(
                posts = listOf(draft),
                languages = listOf("en"),
            )
        var openedInteraction = false
        var openedLanguages = false

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, dynamicColor = false) {
                blue.catbird.feature.composer.ComposerFooter(
                    activePost = draft,
                    threadState = threadState,
                    requireAltText = false,
                    suggestedLanguage = null,
                    isLandscape = false,
                    isImeOpen = true,
                    onAddPost = {},
                    onOpenPhotos = {},
                    onOpenVideo = {},
                    onOpenGif = {},
                    onOpenInteractionSettings = { openedInteraction = true },
                    onOpenLanguages = { openedLanguages = true },
                    onOpenLabels = {},
                    onAcceptLanguage = {},
                    onDismissLanguage = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Anybody can reply").assertIsDisplayed().performClick()
        assertTrue(openedInteraction)

        composeTestRule.onNodeWithText("EN").assertIsDisplayed().performClick()
        assertTrue(openedLanguages)

        // 300 - 31 chars = 269 remaining
        composeTestRule.onNodeWithText("269").assertIsDisplayed()
        composeTestRule.onNodeWithText("Add").assertIsDisplayed()
    }

    @Test
    fun `AvatarImage renders expressive monogram initial when avatarUrl is null`() {
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, dynamicColor = false) {
                blue.catbird.ui.components.AvatarImage(
                    avatarUrl = null,
                    displayName = "@catbird.blue",
                    size = 44.dp,
                )
            }
        }

        composeTestRule.onNodeWithText("C", useUnmergedTree = true).assertIsDisplayed()
    }

    // =========================================================================
    // Wave 5: Quick Access Drawer Shortcuts, ProfileRow & Copy Text
    // =========================================================================

    @Test
    fun `FeedPickerDrawerContent renders Quick Access shortcuts and invokes navigation callbacks`() {
        var bookmarksClicked = false
        var listsClicked = false
        var profileClicked = false
        var settingsClicked = false

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, dynamicColor = false) {
                FeedPickerDrawerContent(
                    pinnedFeedInfos = emptyList(),
                    unpinnedFeedInfos = emptyList(),
                    selectedPinnedIndex = 0,
                    onPinnedFeedInfoSelected = { _, _ -> },
                    onTogglePin = {},
                    onDiscoverFeeds = {},
                    onManageFeeds = {},
                    onNavigateToBookmarks = { bookmarksClicked = true },
                    onNavigateToLists = { listsClicked = true },
                    onNavigateToProfile = { profileClicked = true },
                    onNavigateToSettings = { settingsClicked = true },
                )
            }
        }

        composeTestRule.onNodeWithText("QUICK ACCESS", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Saved", useUnmergedTree = true).assertIsDisplayed().performClick()
        assertTrue(bookmarksClicked)

        composeTestRule.onNodeWithText("Lists", useUnmergedTree = true).assertIsDisplayed().performClick()
        assertTrue(listsClicked)

        composeTestRule.onNodeWithText("Profile", useUnmergedTree = true).assertIsDisplayed().performClick()
        assertTrue(profileClicked)

        composeTestRule.onNodeWithText("Settings", useUnmergedTree = true).assertIsDisplayed().performClick()
        assertTrue(settingsClicked)
    }

    @Test
    fun `PostCard overflow menu displays Copy post text action when post text is non-blank`() {
        val post =
            sampleFeedPost(
                uri = "at://did:plc:alice/app.bsky.feed.post/99",
                text = "Copyable post text with #BlueskyParity",
            )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, dynamicColor = false) {
                PostCard(
                    post = post,
                    precomputedCardData = post.toPostCardData(),
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("More options", useUnmergedTree = true).performClick()
        composeTestRule.onNodeWithText("Copy post text").assertIsDisplayed().performClick()
    }

    @Test
    fun `ProfileRow renders Follows you pill and Follow back button state`() {
        val profile =
            blue.catbird.domain.model.ProfileView(
                did = "did:plc:carol",
                handle = "carol.bsky.social",
                displayName = "Carol Danvers",
                avatarUrl = null,
                description = "Starforce captain @avengers.bsky.social #higherfurtherfaster",
                isFollowing = false,
                isFollowedBy = true,
            )

        var followToggled = false
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, dynamicColor = false) {
                blue.catbird.ui.components.ProfileRow(
                    profile = profile,
                    showFollowButton = true,
                    onClick = {},
                    onToggleFollow = { followToggled = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Carol Danvers", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("@carol.bsky.social", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Follows you", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Follow back", useUnmergedTree = true).assertIsDisplayed().performClick()
        assertTrue(followToggled)
    }

    // =========================================================================
    // Wave 6: Profile Sections in LazyColumn, LiveAvatar Monogram & PostResultsList Actions
    // =========================================================================

    @Test
    fun `ProfileFeedsSection ProfileListsSection and ProfileStarterPacksSection compose inside LazyColumn without nested scroll crash`() {
        val sampleCreator =
            blue.catbird.domain.model.ProfileView(
                did = "did:plc:alice",
                handle = "alice.bsky.social",
                displayName = "Alice",
                avatarUrl = null,
                description = null,
            )
        val sampleFeed =
            blue.catbird.domain.model.FeedGenerator(
                uri = "at://did:plc:alice/app.bsky.feed.generator/catbird-dev",
                cid = "cid-feed-1",
                did = "did:web:feed.catbird.blue",
                creator = sampleCreator,
                displayName = "Catbird Dev Feed",
                description = "Curated updates for #Android and @catbird.blue",
                avatarUrl = null,
                likeCount = 42,
                isOnline = true,
                isValid = true,
            )
        val sampleList =
            blue.catbird.domain.model.AppList(
                uri = "at://did:plc:alice/app.bsky.graph.list/core-team",
                cid = "cid-list-1",
                name = "Core Contributors",
                purpose = blue.catbird.domain.model.ListPurpose.CURATE_LIST,
                description = "Engineers working on #Catbird",
                avatarUrl = null,
                creator =
                    blue.catbird.domain.model.ListCreator(
                        did = "did:plc:alice",
                        handle = "alice.bsky.social",
                        displayName = "Alice",
                        avatarUrl = null,
                    ),
                memberCount = 12,
                indexedAt = "2026-04-01T12:00:00Z",
            )
        var clickedFeedUri: String? = null
        var clickedListUri: String? = null
        var createStarterPackClicked = false

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, dynamicColor = false) {
                androidx.compose.foundation.lazy.LazyColumn {
                    item {
                        blue.catbird.feature.profile.sections.ProfileFeedsSection(
                            feeds = listOf(sampleFeed),
                            isLoading = false,
                            isOwnProfile = false,
                            onFeedClick = { clickedFeedUri = it },
                        )
                    }
                    item {
                        blue.catbird.feature.profile.sections.ProfileListsSection(
                            lists = listOf(sampleList),
                            isLoading = false,
                            isOwnProfile = false,
                            onListClick = { clickedListUri = it },
                        )
                    }
                    item {
                        blue.catbird.feature.profile.sections.ProfileStarterPacksSection(
                            starterPacks = emptyList(),
                            isLoading = false,
                            isOwnProfile = true,
                            onStarterPackClick = {},
                            onCreateStarterPackClick = { createStarterPackClicked = true },
                        )
                    }
                }
            }
        }

        composeTestRule.onNodeWithText("Catbird Dev Feed", useUnmergedTree = true).assertIsDisplayed().performClick()
        assertEquals(sampleFeed.uri, clickedFeedUri)

        composeTestRule.onNodeWithText("Core Contributors", useUnmergedTree = true).assertIsDisplayed().performClick()
        assertEquals(sampleList.uri, clickedListUri)

        composeTestRule.onNodeWithText("Create a starter pack").performScrollTo().performClick()
        assertTrue(createStarterPackClicked)
    }

    @Test
    fun `LiveAvatar and KnownFollowersRow render monogram initials instead of question marks when avatarUrl is null`() {
        val follower =
            blue.catbird.domain.model.ProfileView(
                did = "did:plc:dan",
                handle = "dan.bsky.social",
                displayName = "Dan Abramov",
                avatarUrl = null,
                description = null,
                isFollowing = true,
                isFollowedBy = true,
            )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, dynamicColor = false) {
                androidx.compose.foundation.layout.Column {
                    blue.catbird.ui.components.LiveAvatar(
                        avatarUrl = null,
                        sizeDp = 80.dp,
                        isLive = false,
                        displayName = "Josh Lacalamito",
                    )
                    blue.catbird.ui.components.KnownFollowersRow(
                        followers = listOf(follower),
                        totalCount = 1,
                        onClick = {},
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("J", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("D", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Followed by Dan Abramov", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `PostResultsList wires reply like and bookmark interaction callbacks to PostCard`() {
        val post =
            sampleFeedPost(
                uri = "at://did:plc:alice/app.bsky.feed.post/search-1",
                text = "Search result post with #M3Expressive",
            )
        var likedPost: FeedPost? = null
        var repliedUri: String? = null
        var bookmarkedPost: FeedPost? = null

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, dynamicColor = false) {
                blue.catbird.feature.search.PostResultsList(
                    page =
                        blue.catbird.feature.search.TabPage(
                            items = listOf(post),
                            isFetched = true,
                        ),
                    query = "M3Expressive",
                    hasFilters = false,
                    onPostClick = {},
                    onAuthorClick = {},
                    onHashtagClick = {},
                    onLoadMore = {},
                    onRefresh = {},
                    isRefreshing = false,
                    onLikePost = { likedPost = it },
                    onBookmarkPost = { bookmarkedPost = it },
                    onReplyToPost = { repliedUri = it },
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("Like", substring = true, useUnmergedTree = true).performClick()
        assertEquals(post.uri, likedPost?.uri)

        composeTestRule.onNodeWithContentDescription("Reply", substring = true, useUnmergedTree = true).performClick()
        assertEquals(post.uri, repliedUri)

        composeTestRule.onNodeWithContentDescription("Bookmark", substring = true, useUnmergedTree = true).performClick()
        assertEquals(post.uri, bookmarkedPost?.uri)
    }

    @Test
    fun `NotificationFeedRow renders media fallback preview snippet for blank-text post`() {
        val mediaOnlySubjectPost =
            sampleFeedPost(
                uri = "at://did:plc:alice/app.bsky.feed.post/photo-1",
                text = "",
            ).copy(
                embed =
                    blue.catbird.domain.model.FeedEmbed.Images(
                        images =
                            listOf(
                                blue.catbird.domain.model.FeedImage(
                                    thumb = "https://cdn.bsky.app/img/feed_thumbnail/plain/did:plc:alice/img1@jpeg",
                                    fullsize = "https://cdn.bsky.app/img/feed_fullsize/plain/did:plc:alice/img1@jpeg",
                                    alt = "Sunset over the bay",
                                    aspectRatio = null,
                                ),
                            ),
                    ),
            )
        val likeNotification =
            blue.catbird.domain.model.NotificationItem(
                key = "notif-like-photo",
                type = blue.catbird.domain.model.NotificationType.POST_LIKE,
                primary =
                    blue.catbird.domain.model.AppNotification(
                        uri = "at://did:plc:bob/app.bsky.feed.like/1",
                        cid = "cid-like-1",
                        author =
                            blue.catbird.domain.model.NotificationAuthor(
                                did = "did:plc:bob",
                                handle = "bob.bsky.social",
                                displayName = "Bob Photographer",
                                avatarUrl = null,
                            ),
                        reason = blue.catbird.domain.model.NotificationReason.LIKE,
                        reasonSubject = mediaOnlySubjectPost.uri,
                        record = null,
                        isRead = true,
                        indexedAt = "2026-10-14T12:00:00Z",
                    ),
                additional = emptyList(),
                subjectPost = mediaOnlySubjectPost,
            )

        var clickedPostUri: String? = null
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, dynamicColor = false) {
                blue.catbird.feature.notifications.NotificationFeedRow(
                    item = likeNotification,
                    onPostClick = { clickedPostUri = it },
                    onAuthorClick = {},
                    onFeedClick = {},
                    onActivityClick = {},
                )
            }
        }

        composeTestRule
            .onNodeWithText("📷 Photo · Sunset over the bay", useUnmergedTree = true)
            .assertIsDisplayed()
            .performClick()
        assertEquals(mediaOnlySubjectPost.uri, clickedPostUri)
    }
}
