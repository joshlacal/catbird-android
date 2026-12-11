package blue.catbird.feature.home

import blue.catbird.data.feed.FeedFeedbackManager
import blue.catbird.data.feed.FeedPageState
import blue.catbird.data.feed.FeedPager
import blue.catbird.data.feed.FeedPagerFactory
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.feature.smartfilters.SmartFilterStore
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.util.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FeedPageViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val pagerFactory = mockk<FeedPagerFactory>()
    private val feedbackManager = mockk<FeedFeedbackManager>(relaxed = true)
    private val postInteractionService = mockk<PostInteractionService>(relaxed = true)
    private val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
    private val smartFilters = mockk<SmartFilterStore>(relaxed = true)

    @Test
    fun `poll triggers hasNew when pager reports new posts`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val pagerStateFlow = MutableStateFlow(FeedPageState(isLoading = false))
            every { pager.state } returns pagerStateFlow
            coEvery { pager.hasNewPosts() } returns true

            every { pagerFactory.create(any(), any(), any(), any()) } returns pager

            val vm =
                FeedPageViewModel(
                    pagerFactory = pagerFactory,
                    feedbackManager = feedbackManager,
                    postInteractionService = postInteractionService,
                    preferencesRepository = prefsRepo,
                    smartFilters = smartFilters,
                )

            vm.initDescriptor(FeedDescriptor.Following)
            vm.setPageFocused(true)
            advanceTimeBy(61_000)

            assertTrue(vm.hasNew.value)

            coEvery { pager.hasNewPosts() } returns false
            vm.onLoadLatest()
            assertFalse(vm.hasNew.value)
            coVerify { pager.refresh(truncate = true) }
            vm.setPageFocused(false)
        }
}
