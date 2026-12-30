package blue.catbird.feature.search.explore

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.TrendingTopic
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExploreViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val searchRepository: SearchRepository = mockk(relaxed = true)
    private val preferencesRepository: PreferencesRepository = mockk(relaxed = true)
    private val settingsRepository: SettingsRepository = mockk(relaxed = true)
    private val profileRepository: ProfileRepository = mockk(relaxed = true)

    private fun makeFeed(uri: String): FeedGenerator {
        return FeedGenerator(
            uri = uri,
            cid = "cid",
            did = "did:plc:creator",
            creator = ProfileView("did:plc:creator", "creator", "Creator", null, null, false, null, false),
            displayName = "Feed $uri",
            description = "Desc",
            avatarUrl = null,
            likeCount = 10,
            isOnline = true,
            isValid = true,
        )
    }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { settingsRepository.observeTrendingTopicsDisabled() } returns MutableStateFlow(false)
        every { preferencesRepository.preferences } returns MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        coEvery { searchRepository.getTrends(any()) } returns Result.success(emptyList())
        coEvery { searchRepository.getSuggestedFeeds() } returns Result.success(emptyList())
        coEvery { searchRepository.getSuggestedUsersForExplore(any(), any()) } returns Result.success(emptyList())
        coEvery { searchRepository.getSuggestedStarterPacks() } returns Result.success(emptyList())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `saved feeds are excluded from suggested feeds module`() =
        runTest {
            coEvery { searchRepository.getSuggestedFeeds() } returns
                Result.success(
                    listOf(makeFeed("at://f1"), makeFeed("at://f2")),
                )
            every { preferencesRepository.preferences } returns
                MutableStateFlow(
                    PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(
                        savedFeeds =
                            listOf(
                                SavedFeed(id = "3l6", type = SavedFeedType.FEED, value = "at://f1", pinned = true),
                            ),
                    ),
                )

            val vm = ExploreViewModel(searchRepository, preferencesRepository, settingsRepository, profileRepository)
            advanceUntilIdle()

            val loaded = vm.uiState.first { it.suggestedFeeds is ModuleState.Loaded }
            val feeds = (loaded.suggestedFeeds as ModuleState.Loaded).value
            assertEquals(listOf("at://f2"), feeds.map { it.uri })
        }

    @Test
    fun `muted words are excluded from trending topics`() =
        runTest {
            val trends =
                listOf(
                    TrendingTopic("topic1", "Cats and Dogs", "/topic/cats", null, 100, null, null, emptyList()),
                    TrendingTopic("topic2", "Secret Spoilers", "/topic/spoilers", null, 50, null, null, emptyList()),
                )
            coEvery { searchRepository.getTrends(any()) } returns Result.success(trends)
            every { preferencesRepository.preferences } returns
                MutableStateFlow(
                    PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(
                        moderationPrefs =
                            PreferencesMapper.LOGGED_OUT_DEFAULTS.moderationPrefs.copy(
                                mutedWords =
                                    listOf(
                                        MutedWord(
                                            id = "1",
                                            value = "spoilers",
                                            targets = setOf(MutedWordTarget.CONTENT),
                                            actorTarget = null,
                                            expiresAt = null,
                                        ),
                                    ),
                            ),
                    ),
                )

            val vm = ExploreViewModel(searchRepository, preferencesRepository, settingsRepository, profileRepository)
            advanceUntilIdle()

            val loaded = vm.uiState.first { it.trending is ModuleState.Loaded }
            val topics = (loaded.trending as ModuleState.Loaded).value
            assertEquals(1, topics.size)
            assertEquals("topic1", topics.first().topic)
        }

    @Test
    fun `hideTrending updates settings repository`() =
        runTest {
            val vm = ExploreViewModel(searchRepository, preferencesRepository, settingsRepository, profileRepository)
            vm.hideTrending()
            assertTrue(vm.uiState.value.trendingHidden)
        }

    @Test
    fun `video preference is available before first frame and responds to changes`() =
        runTest {
            val disabled = MutableStateFlow(true)
            every { settingsRepository.trendingVideosDisabled } returns true
            every { settingsRepository.observeTrendingVideosDisabled() } returns disabled
            val vm = ExploreViewModel(searchRepository, preferencesRepository, settingsRepository, profileRepository)
            assertTrue(vm.videosHidden)
            assertTrue(vm.videoVisibilityChanges.first())
            disabled.value = false
            assertEquals(false, vm.videoVisibilityChanges.first())
        }

    @Test
    fun `post-initial interest updates reload suggested feeds, users, and starter packs`() =
        runTest {
            val prefsFlow = MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(interests = listOf("news")))
            every { preferencesRepository.preferences } returns prefsFlow

            val vm = ExploreViewModel(searchRepository, preferencesRepository, settingsRepository, profileRepository)
            advanceUntilIdle()

            coVerify(exactly = 1) { searchRepository.getSuggestedFeeds() }
            coVerify(exactly = 1) { searchRepository.getSuggestedUsersForExplore(null, any()) }
            coVerify(exactly = 1) { searchRepository.getSuggestedStarterPacks() }

            // Unrelated preference change with identical interests should not reload
            prefsFlow.value = prefsFlow.value.copy(verificationHideBadges = true)
            advanceUntilIdle()

            coVerify(exactly = 1) { searchRepository.getSuggestedFeeds() }
            coVerify(exactly = 1) { searchRepository.getSuggestedUsersForExplore(null, any()) }
            coVerify(exactly = 1) { searchRepository.getSuggestedStarterPacks() }

            // Updating interests should immediately reload discovery modules
            prefsFlow.value = prefsFlow.value.copy(interests = listOf("news", "tech"))
            advanceUntilIdle()

            coVerify(exactly = 2) { searchRepository.getSuggestedFeeds() }
            coVerify(exactly = 2) { searchRepository.getSuggestedUsersForExplore(null, any()) }
            coVerify(exactly = 2) { searchRepository.getSuggestedStarterPacks() }
            assertTrue("tech" in vm.uiState.value.interests)
        }
}
