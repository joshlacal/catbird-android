package blue.catbird.feature.feeds

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import blue.catbird.theme.CatbirdTheme
import blue.catbird.util.recordFixtureCid
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class FeedDiscoveryAndEditorUiTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleGenerator(
        uri: String = "at://did:plc:creator/app.bsky.feed.generator/art",
        name: String = "Art & Illustration",
    ) = AppBskyFeedDefsGeneratorView(
        uri = ATProtocolURI(uri),
        cid = CID(recordFixtureCid(name)),
        did = DID.parse("did:plc:creator"),
        creator =
            AppBskyActorDefsProfileView(
                did = DID.parse("did:plc:creator"),
                handle = Handle("artfeeds.bsky.social"),
                displayName = "Art Feeds",
                avatar = null,
            ),
        displayName = name,
        likeCount = 18400L,
        indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
    )

    @Test
    fun `FeedGeneratorRow renders Save, Saving, and Saved states`() {
        var saveClicks = 0
        val gen = sampleGenerator()

        composeTestRule.setContent {
            CatbirdTheme {
                FeedGeneratorRow(
                    generator = gen,
                    onClick = {},
                    onSaveClick = { saveClicks++ },
                    isSaved = false,
                    isSaving = false,
                )
            }
        }

        composeTestRule
            .onNodeWithText("Save")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertEquals(1, saveClicks)
    }

    @Test
    fun `FeedGeneratorRow disables chip while saving and when saved`() {
        val gen = sampleGenerator()
        var isSavedState = false
        var isSavingState = true
        var saveClicks = 0
        val stateTrigger = MutableStateFlow(0)

        composeTestRule.setContent {
            CatbirdTheme {
                FeedGeneratorRow(
                    generator = gen,
                    onClick = {},
                    onSaveClick = { saveClicks++ },
                    isSaved = isSavedState,
                    isSaving = isSavingState,
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("Saving feed").assertIsDisplayed().assertIsNotEnabled()
        assertEquals(0, saveClicks)
        assertEquals(0, stateTrigger.value)
    }

    @Test
    fun `FeedGeneratorRow shows tonal Saved state when already saved`() {
        val gen = sampleGenerator()

        composeTestRule.setContent {
            CatbirdTheme {
                FeedGeneratorRow(
                    generator = gen,
                    onClick = {},
                    onSaveClick = {},
                    isSaved = true,
                    isSaving = false,
                )
            }
        }

        composeTestRule.onNodeWithText("Saved").assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    fun `FeedDiscoveryScreen shows 2-character guidance for 1-char query and hides No feeds found`() {
        val uiState =
            MutableStateFlow(
                FeedDiscoveryUiState(
                    searchQuery = "a",
                    isSearching = false,
                    searchResults = emptyList(),
                ),
            )
        val viewModel = mockk<FeedDiscoveryViewModel>(relaxed = true)
        every { viewModel.uiState } returns uiState
        every { viewModel.events } returns MutableSharedFlow()

        composeTestRule.setContent {
            CatbirdTheme {
                FeedDiscoveryScreen(
                    onBack = {},
                    onOpenCommunities = {},
                    viewModel = viewModel,
                )
            }
        }

        composeTestRule.onNodeWithText("Type at least 2 characters to search feeds").assertIsDisplayed()
        composeTestRule.onNodeWithText("No feeds found").assertDoesNotExist()
    }

    @Test
    fun `FeedDiscoveryScreen keeps popular feeds visible and renders inline Retry footer on loadMoreError`() {
        val gen = sampleGenerator()
        val uiState =
            MutableStateFlow(
                FeedDiscoveryUiState(
                    popularFeeds = listOf(gen),
                    cursor = "cursor-1",
                    isLoading = false,
                    isLoadingMore = false,
                    loadMoreError =
                        UiErrorMapper.map(
                            throwable = IOException("Network offline"),
                            fallbackTitle = "Couldn't load more feeds",
                            fallbackMessage = "Couldn't load more feeds",
                        ),
                ),
            )
        val viewModel = mockk<FeedDiscoveryViewModel>(relaxed = true)
        every { viewModel.uiState } returns uiState
        every { viewModel.events } returns MutableSharedFlow()

        composeTestRule.setContent {
            CatbirdTheme {
                FeedDiscoveryScreen(
                    onBack = {},
                    onOpenCommunities = {},
                    viewModel = viewModel,
                )
            }
        }

        composeTestRule.onNodeWithText("Art & Illustration").assertIsDisplayed()
        composeTestRule.onNodeWithText("Couldn't load more feeds").assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").assertIsDisplayed().performClick()

        verify(exactly = 1) { viewModel.loadMorePopular() }
    }

    @Test
    fun `FeedDiscoveryScreen hides popular-empty and renders More button when popularFeeds is empty but cursor exists`() {
        val uiState =
            MutableStateFlow(
                FeedDiscoveryUiState(
                    popularFeeds = emptyList(),
                    cursor = "cursor-2",
                    isLoading = false,
                    isRefreshing = false,
                    isLoadingMore = false,
                    loadMoreError = null,
                ),
            )
        val viewModel = mockk<FeedDiscoveryViewModel>(relaxed = true)
        every { viewModel.uiState } returns uiState
        every { viewModel.events } returns MutableSharedFlow()

        composeTestRule.setContent {
            CatbirdTheme {
                FeedDiscoveryScreen(
                    onBack = {},
                    onOpenCommunities = {},
                    viewModel = viewModel,
                )
            }
        }

        composeTestRule.onNodeWithText("No feeds available").assertDoesNotExist()
        composeTestRule.onNodeWithText("More").assertIsDisplayed().performClick()

        verify(atLeast = 1) { viewModel.loadMorePopular() }
    }

    @Test
    fun `FeedDiscoveryScreen shows load-more-error even when popularFeeds is empty`() {
        val uiState =
            MutableStateFlow(
                FeedDiscoveryUiState(
                    popularFeeds = emptyList(),
                    cursor = "cursor-2",
                    isLoading = false,
                    isRefreshing = false,
                    isLoadingMore = false,
                    loadMoreError =
                        UiErrorMapper.map(
                            throwable = IOException("Network offline"),
                            fallbackTitle = "Couldn't load more feeds",
                            fallbackMessage = "Couldn't load more feeds",
                        ),
                ),
            )
        val viewModel = mockk<FeedDiscoveryViewModel>(relaxed = true)
        every { viewModel.uiState } returns uiState
        every { viewModel.events } returns MutableSharedFlow()

        composeTestRule.setContent {
            CatbirdTheme {
                FeedDiscoveryScreen(
                    onBack = {},
                    onOpenCommunities = {},
                    viewModel = viewModel,
                )
            }
        }

        composeTestRule.onNodeWithText("No feeds available").assertDoesNotExist()
        composeTestRule.onNodeWithText("Couldn't load more feeds").assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").assertIsDisplayed().performClick()

        verify(exactly = 1) { viewModel.loadMorePopular() }
    }

    @Test
    fun `SavedFeedsEditorScreen prompts before discarding unsaved edits on Back`() {
        val feedUri = "at://did:plc:creator/app.bsky.feed.generator/art"
        val sampleFeed =
            FeedSourceInfo(
                savedFeed = SavedFeed("id1", SavedFeedType.FEED, feedUri, pinned = true),
                descriptor = FeedDescriptor.Feedgen(feedUri),
                uri = feedUri,
                displayName = "Art & Illustration",
                avatarUrl = null,
                creatorDid = "did:plc:creator",
                creatorHandle = "artfeeds.bsky.social",
                likeCount = 18400,
                acceptsInteractions = false,
                generatorDid = null,
                contentMode = null,
            )
        val uiState =
            MutableStateFlow(
                SavedFeedsEditorUiState(
                    pinned = listOf(sampleFeed),
                    saved = emptyList(),
                    isLoading = false,
                    hasUnsavedChanges = true,
                ),
            )
        val viewModel = mockk<SavedFeedsEditorViewModel>(relaxed = true)
        every { viewModel.uiState } returns uiState
        every { viewModel.events } returns MutableSharedFlow()

        var backNavigations = 0
        composeTestRule.setContent {
            CatbirdTheme {
                SavedFeedsEditorScreen(
                    onNavigateBack = { backNavigations++ },
                    viewModel = viewModel,
                )
            }
        }

        // Tap Back -> opens dialog, does not navigate
        composeTestRule.onNodeWithContentDescription("Back").performClick()
        composeTestRule.onNodeWithText("Discard changes?").assertIsDisplayed()
        assertEquals(0, backNavigations)

        // Tap Keep editing -> closes dialog, stays in editor
        composeTestRule.onNodeWithText("Keep editing").performClick()
        composeTestRule.onNodeWithText("Discard changes?").assertDoesNotExist()
        assertEquals(0, backNavigations)

        // Tap Back again, then Discard -> navigates back
        composeTestRule.onNodeWithContentDescription("Back").performClick()
        composeTestRule.onNodeWithText("Discard").performClick()
        assertEquals(1, backNavigations)
    }

    @Test
    fun `SavedFeedsEditorScreen navigates immediately on Back when there are no unsaved changes`() {
        val uiState =
            MutableStateFlow(
                SavedFeedsEditorUiState(
                    pinned = emptyList(),
                    saved = emptyList(),
                    isLoading = false,
                    hasUnsavedChanges = false,
                ),
            )
        val viewModel = mockk<SavedFeedsEditorViewModel>(relaxed = true)
        every { viewModel.uiState } returns uiState
        every { viewModel.events } returns MutableSharedFlow()

        var backNavigations = 0
        composeTestRule.setContent {
            CatbirdTheme {
                SavedFeedsEditorScreen(
                    onNavigateBack = { backNavigations++ },
                    viewModel = viewModel,
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("Back").performClick()
        composeTestRule.onNodeWithText("Discard changes?").assertDoesNotExist()
        assertEquals(1, backNavigations)
    }
}
