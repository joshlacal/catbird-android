package blue.catbird.feature.notifications

import blue.catbird.data.notifications.UnreadNotificationsManager
import blue.catbird.data.repository.NotificationPref
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.repository.NotificationRepository
import blue.catbird.data.repository.PrefCategory
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationFeedPage
import blue.catbird.domain.model.NotificationFilter
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationReason
import blue.catbird.domain.model.NotificationType
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.interactions.PostInteractionService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsPriorityFilterTest {
    private val repository = mockk<NotificationRepository>(relaxed = true)
    private val unreadNotificationsManager = mockk<UnreadNotificationsManager>(relaxed = true)
    private val notificationPrefsRepository = mockk<NotificationPrefsRepository>(relaxed = true)
    private val postInteractionService = mockk<PostInteractionService>(relaxed = true)
    private val profileRepository = mockk<ProfileRepository>(relaxed = true)
    private val profileShadowManager = ProfileShadowManager()

    private val isPriorityEnabledFlow = MutableStateFlow(false)
    private val unreadStateFlow = MutableStateFlow(false)
    private val prefsFlow = MutableStateFlow<Map<PrefCategory, NotificationPref>?>(emptyMap())
    private val testDispatcher = StandardTestDispatcher()

    private fun createViewModel(): NotificationsViewModel {
        return NotificationsViewModel(
            repository = repository,
            unreadNotificationsManager = unreadNotificationsManager,
            notificationPrefsRepository = notificationPrefsRepository,
            postInteractionService = postInteractionService,
            profileRepository = profileRepository,
            profileShadowManager = profileShadowManager,
        )
    }

    private fun samplePage(): NotificationFeedPage {
        val now = Instant.parse("2026-08-24T12:00:00Z")
        return NotificationFeedPage(
            items =
                listOf(
                    NotificationItem(
                        key = "notif-1",
                        type = NotificationType.POST_LIKE,
                        primary =
                            AppNotification(
                                uri = "at://did:plc:user1/like/1",
                                cid = "cid-1",
                                author = NotificationAuthor("did:plc:user1", "user1", "User 1", null),
                                reason = NotificationReason.LIKE,
                                reasonSubject = "at://did:plc:me/post/1",
                                record = null,
                                isRead = false,
                                indexedAt = now.toString(),
                            ),
                        additional = emptyList(),
                    ),
                ),
            cursor = null,
            seenAt = now,
            unreadCountOnPage = 1,
        )
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { notificationPrefsRepository.isPriorityEnabled } returns isPriorityEnabledFlow
        every { notificationPrefsRepository.preferences } returns prefsFlow
        every { unreadNotificationsManager.hasUnread } returns unreadStateFlow
        every { unreadNotificationsManager.feedInvalidations } returns MutableStateFlow(Unit)
        coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } returns Result.success(samplePage())
        coEvery { notificationPrefsRepository.setPriorityEnabled(any()) } returns Result.success(Unit)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial uiState reflects priority preference disabled`() =
        runTest(testDispatcher) {
            isPriorityEnabledFlow.value = false
            val viewModel = createViewModel()
            advanceUntilIdle()

            assertFalse(viewModel.uiState.value.isPriorityOnly)
        }

    @Test
    fun `initial uiState reflects priority preference enabled`() =
        runTest(testDispatcher) {
            isPriorityEnabledFlow.value = true
            val viewModel = createViewModel()
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value.isPriorityOnly)
        }

    @Test
    fun `togglePriorityFilter toggles preference and reloads feed with priority flag`() =
        runTest(testDispatcher) {
            isPriorityEnabledFlow.value = false
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.togglePriorityFilter()
            advanceUntilIdle()

            coVerify { notificationPrefsRepository.setPriorityEnabled(true) }
            coVerify { unreadNotificationsManager.invalidateCache() }
            coVerify { repository.getFeedPage(NotificationFilter.ALL, cursor = null, limit = 30, hydrateSubjects = true, priority = true) }
            coVerify { unreadNotificationsManager.checkUnread(invalidate = true) }
        }

    @Test
    fun `refresh with priority enabled passes priority true`() =
        runTest(testDispatcher) {
            isPriorityEnabledFlow.value = true
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.refresh()
            advanceUntilIdle()

            coVerify { repository.getFeedPage(NotificationFilter.ALL, cursor = null, limit = 30, hydrateSubjects = true, priority = true) }
        }
}
