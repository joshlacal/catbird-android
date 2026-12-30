package blue.catbird.feature.notifications

import blue.catbird.data.notifications.UnreadNotificationsManager
import blue.catbird.data.repository.NotificationPref
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.repository.NotificationRepository
import blue.catbird.data.repository.PrefCategory
import blue.catbird.data.repository.PrefInclude
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationFeedPage
import blue.catbird.domain.model.NotificationFilter
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationReason
import blue.catbird.domain.model.NotificationType
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
import blue.catbird.services.interactions.PostInteractionService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.SocketTimeoutException
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsViewModelTest {
    private val repository = mockk<NotificationRepository>(relaxed = true)
    private val unreadManager = mockk<UnreadNotificationsManager>(relaxed = true)
    private val prefsRepo = mockk<NotificationPrefsRepository>(relaxed = true)
    private val postInteractionService = mockk<PostInteractionService>(relaxed = true)
    private val profileRepository = mockk<ProfileRepository>(relaxed = true)
    private lateinit var profileShadowManager: ProfileShadowManager

    private fun createViewModel() =
        NotificationsViewModel(
            repository = repository,
            unreadNotificationsManager = unreadManager,
            notificationPrefsRepository = prefsRepo,
            postInteractionService = postInteractionService,
            profileRepository = profileRepository,
            profileShadowManager = profileShadowManager,
        )

    private val testDispatcher = StandardTestDispatcher()
    private val feedInvalidationsFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val hasUnreadFlow = MutableStateFlow(false)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        NotificationsViewModel.lastActiveTab = NotificationFilter.ALL
        profileShadowManager = ProfileShadowManager()

        every { unreadManager.feedInvalidations } returns feedInvalidationsFlow
        every { unreadManager.hasUnread } returns hasUnreadFlow
        every { unreadManager.consumeCachedFirstPage() } returns null
        every { prefsRepo.preferences } returns MutableStateFlow(emptyMap())
        every { prefsRepo.isPriorityEnabled } returns MutableStateFlow(false)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun samplePage(
        count: Int,
        filter: NotificationFilter,
    ): NotificationFeedPage {
        val now = Instant.parse("2026-08-24T12:00:00Z")
        val items =
            (1..count).map { i ->
                NotificationItem(
                    key = "notif-$i",
                    type = if (filter == NotificationFilter.MENTIONS) NotificationType.MENTION else NotificationType.POST_LIKE,
                    primary =
                        AppNotification(
                            uri = "at://did:plc:user$i/post/$i",
                            cid = "cid-$i",
                            author = NotificationAuthor("did:plc:user$i", "user$i", "User $i", null),
                            reason = if (filter == NotificationFilter.MENTIONS) NotificationReason.MENTION else NotificationReason.LIKE,
                            reasonSubject = "at://did:plc:me/post/1",
                            record = null,
                            isRead = false,
                            indexedAt = now.toString(),
                        ),
                    additional = emptyList(),
                )
            }
        return NotificationFeedPage(
            items = items,
            cursor = "cursor-1",
            seenAt = now,
            unreadCountOnPage = count,
        )
    }

    @Test
    fun `in-app preference changes reproject grouped members and preserve the raw page`() =
        runTest {
            val preferences = MutableStateFlow<Map<PrefCategory, NotificationPref>?>(emptyMap())
            every { prefsRepo.preferences } returns preferences
            val page = samplePage(2, NotificationFilter.ALL)
            val first = page.items.first()
            val followed =
                page.items
                    .last()
                    .primary
                    .let { it.copy(author = it.author.copy(isFollowedByViewer = true)) }
            val grouped = first.copy(additional = listOf(followed))
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any()) } returns
                Result.success(page.copy(items = listOf(grouped)))

            val vm = createViewModel()
            advanceUntilIdle()
            preferences.value = mapOf(PrefCategory.LIKE to NotificationPref(false, true, PrefInclude.FOLLOWS))
            advanceUntilIdle()
            val visible =
                vm.uiState.value.items
                    .single()
            assertEquals(grouped.key, visible.key)
            assertEquals(listOf(followed.author), visible.authors)
            preferences.value = mapOf(PrefCategory.LIKE to NotificationPref(true, false))
            advanceUntilIdle()
            assertTrue(
                vm.uiState.value.items
                    .isEmpty(),
            )
            assertEquals(page.cursor, vm.uiState.value.cursor)
            preferences.value = emptyMap()
            advanceUntilIdle()
            assertEquals(listOf(grouped), vm.uiState.value.items)
        }

    @Test
    fun `mentions tab never marks notifications read`() =
        runTest {
            NotificationsViewModel.lastActiveTab = NotificationFilter.MENTIONS
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any(), any()) } returns
                Result.success(samplePage(5, NotificationFilter.ALL))
            coEvery { repository.getFeedPage(NotificationFilter.MENTIONS, any(), any(), any(), any()) } returns
                Result.success(samplePage(3, NotificationFilter.MENTIONS))

            val vm = createViewModel()
            advanceUntilIdle()

            coVerify(exactly = 0) { unreadManager.markAllRead() }
            assertEquals(NotificationFilter.MENTIONS, vm.uiState.value.filter)
            assertEquals(3, vm.uiState.value.items.size)
        }

    @Test
    fun `all tab marks read on initial load`() =
        runTest {
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any()) } returns
                Result.success(samplePage(5, NotificationFilter.ALL))

            val vm = createViewModel()
            advanceUntilIdle()

            coVerify(atLeast = 1) { unreadManager.markAllRead() }
            assertEquals(5, vm.uiState.value.items.size)
        }

    @Test
    fun `tabs maintain isolated items and cursor state`() =
        runTest {
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any()) } returns
                Result.success(samplePage(10, NotificationFilter.ALL))
            coEvery { repository.getFeedPage(NotificationFilter.MENTIONS, any(), any(), any()) } returns
                Result.success(samplePage(4, NotificationFilter.MENTIONS))

            val vm = createViewModel()
            advanceUntilIdle()
            assertEquals(10, vm.uiState.value.items.size)

            vm.selectTab(NotificationFilter.MENTIONS)
            advanceUntilIdle()
            assertEquals(4, vm.uiState.value.items.size)

            vm.selectTab(NotificationFilter.ALL)
            advanceUntilIdle()
            assertEquals(10, vm.uiState.value.items.size)
        }

    @Test
    fun `feed invalidation refreshes ALL tab`() =
        runTest {
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any()) } returns
                Result.success(samplePage(5, NotificationFilter.ALL))

            val vm = createViewModel()
            advanceUntilIdle()

            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any()) } returns
                Result.success(samplePage(8, NotificationFilter.ALL))

            feedInvalidationsFlow.tryEmit(Unit)
            advanceUntilIdle()

            assertEquals(8, vm.uiState.value.items.size)
        }

    @Test
    fun `unhydrated cached first page triggers immediate hydrated reload`() =
        runTest {
            val now = Instant.parse("2026-08-24T12:00:00Z")
            val unhydratedItem =
                NotificationItem(
                    key = "notif-unhydrated",
                    type = NotificationType.POST_LIKE,
                    primary =
                        AppNotification(
                            uri = "at://did:plc:user1/app.bsky.feed.like/1",
                            cid = "cid-1",
                            author = NotificationAuthor("did:plc:user1", "user1", "User 1", null),
                            reason = NotificationReason.LIKE,
                            reasonSubject = "at://did:plc:me/app.bsky.feed.post/1",
                            record = null,
                            isRead = false,
                            indexedAt = now.toString(),
                        ),
                    subjectUri = "at://did:plc:me/app.bsky.feed.post/1",
                    subjectPost = null,
                )
            val unhydratedPage =
                NotificationFeedPage(
                    items = listOf(unhydratedItem),
                    cursor = "c1",
                    seenAt = now,
                    unreadCountOnPage = 1,
                )
            every { unreadManager.consumeCachedFirstPage() } returns unhydratedPage
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), hydrateSubjects = true, any()) } returns
                Result.success(samplePage(4, NotificationFilter.ALL))

            val vm = createViewModel()
            advanceUntilIdle()

            coVerify(atLeast = 1) { repository.getFeedPage(NotificationFilter.ALL, any(), any(), hydrateSubjects = true, any()) }
            assertEquals(4, vm.uiState.value.items.size)
        }

    @Test
    fun `initial load failure maps through UiErrorMapper without leaking raw exception and recovers on refresh`() =
        runTest {
            val rawException = SocketTimeoutException("Read timed out after 30000ms internal-ip=10.0.0.5")
            val expected = UiErrorMapper.map(rawException)
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any(), any()) } returnsMany
                listOf(
                    Result.failure(rawException),
                    Result.success(samplePage(3, NotificationFilter.ALL)),
                )

            val vm = createViewModel()
            advanceUntilIdle()

            val error = vm.uiState.value.error
            assertNotNull(error)
            assertEquals(expected.message, error)
            assertEquals(expected.title, vm.uiState.value.errorTitle)
            assertFalse(error!!.contains("SocketTimeoutException"))
            assertFalse(error.contains("10.0.0.5"))

            vm.refresh()
            advanceUntilIdle()

            assertNull(vm.uiState.value.error)
            assertNull(vm.uiState.value.errorTitle)
            assertEquals(3, vm.uiState.value.items.size)
        }

    @Test
    fun `hasUnreadMentions reflects unread mention items while viewing ALL tab`() =
        runTest {
            val now = Instant.parse("2026-08-24T12:00:00Z")
            val unreadMention =
                NotificationItem(
                    key = "mention-1",
                    type = NotificationType.MENTION,
                    primary =
                        AppNotification(
                            uri = "at://did:plc:user1/app.bsky.feed.post/1",
                            cid = "cid-m1",
                            author = NotificationAuthor("did:plc:user1", "user1", "User 1", null),
                            reason = NotificationReason.MENTION,
                            reasonSubject = null,
                            record = null,
                            isRead = false,
                            indexedAt = now.toString(),
                        ),
                )
            val readLike =
                NotificationItem(
                    key = "like-1",
                    type = NotificationType.POST_LIKE,
                    primary =
                        AppNotification(
                            uri = "at://did:plc:user2/app.bsky.feed.like/1",
                            cid = "cid-l1",
                            author = NotificationAuthor("did:plc:user2", "user2", "User 2", null),
                            reason = NotificationReason.LIKE,
                            reasonSubject = "at://did:plc:me/app.bsky.feed.post/1",
                            record = null,
                            isRead = true,
                            indexedAt = now.toString(),
                        ),
                )
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any(), any()) } returns
                Result.success(
                    NotificationFeedPage(
                        items = listOf(unreadMention, readLike),
                        cursor = null,
                        seenAt = now,
                        unreadCountOnPage = 1,
                    ),
                )

            val vm = createViewModel()
            advanceUntilIdle()

            assertEquals(NotificationFilter.ALL, vm.uiState.value.filter)
            assertTrue(vm.uiState.value.hasUnreadMentions)
        }

    @Test
    fun `hasUnreadMentions is false when ALL tab only has unread non-mention items`() =
        runTest {
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any(), any()) } returns
                Result.success(samplePage(3, NotificationFilter.ALL))

            val vm = createViewModel()
            advanceUntilIdle()

            assertEquals(NotificationFilter.ALL, vm.uiState.value.filter)
            assertEquals(false, vm.uiState.value.hasUnreadMentions)
        }

    private fun followNotificationItem(
        key: String = "follow-1",
        primary: NotificationAuthor,
        additional: List<NotificationAuthor> = emptyList(),
        isFollowBack: Boolean = false,
    ): NotificationItem {
        val now = Instant.parse("2026-08-24T12:00:00Z")

        fun toNotif(
            author: NotificationAuthor,
            idx: Int,
        ) = AppNotification(
            uri = "at://${author.did}/app.bsky.graph.follow/$idx",
            cid = "cid-$idx",
            author = author,
            reason = NotificationReason.FOLLOW,
            reasonSubject = null,
            record = null,
            isRead = false,
            indexedAt = now.toString(),
        )
        return NotificationItem(
            key = key,
            type = NotificationType.FOLLOW,
            primary = toNotif(primary, 0),
            additional = additional.mapIndexed { i, author -> toNotif(author, i + 1) },
            isFollowBack = isFollowBack,
        )
    }

    @Test
    fun `toggleFollow optimistically sets pending state then commits ShadowUri Set on success`() =
        runTest {
            val author = NotificationAuthor("did:plc:alice", "alice.bsky.social", "Alice", null)
            val item = followNotificationItem(primary = author, isFollowBack = false)
            val gate = CompletableDeferred<Result<String>>()
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any(), any()) } returns
                Result.success(
                    NotificationFeedPage(
                        items = listOf(item),
                        cursor = null,
                        seenAt = Instant.parse("2026-08-24T12:00:00Z"),
                        unreadCountOnPage = 1,
                    ),
                )
            coEvery { profileRepository.followUser(author.did) } coAnswers { gate.await() }

            val vm = createViewModel()
            advanceUntilIdle()

            vm.toggleFollow(author)
            advanceUntilIdle()

            val pendingItem =
                vm.uiState.value.items
                    .single()
            assertTrue(pendingItem.primary.author.isFollowedByViewer)
            assertEquals("pending", pendingItem.primary.author.followingUri)
            assertFalse(pendingItem.isFollowBack)

            // Rapid second tap while pending is ignored and does not trigger unfollow
            vm.toggleFollow(pendingItem.primary.author)
            advanceUntilIdle()
            coVerify(exactly = 0) { profileRepository.unfollowUser(any()) }

            val committedUri = "at://did:plc:me/app.bsky.graph.follow/abc"
            gate.complete(Result.success(committedUri))
            advanceUntilIdle()

            val committedItem =
                vm.uiState.value.items
                    .single()
            assertTrue(committedItem.primary.author.isFollowedByViewer)
            assertEquals(committedUri, committedItem.primary.author.followingUri)
            assertEquals(ShadowUri.Set(committedUri), profileShadowManager.shadow(author.did)?.followingUri)
        }

    @Test
    fun `toggleFollow unfollows followed author on success`() =
        runTest {
            val followUri = "at://did:plc:me/app.bsky.graph.follow/existing-ok"
            val author =
                NotificationAuthor(
                    did = "did:plc:dave",
                    handle = "dave.bsky.social",
                    displayName = "Dave",
                    avatarUrl = null,
                    isFollowedByViewer = true,
                    followingUri = followUri,
                )
            val item = followNotificationItem(primary = author, isFollowBack = false)
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any(), any()) } returns
                Result.success(
                    NotificationFeedPage(
                        items = listOf(item),
                        cursor = null,
                        seenAt = Instant.parse("2026-08-24T12:00:00Z"),
                        unreadCountOnPage = 1,
                    ),
                )
            coEvery { profileRepository.unfollowUser(followUri) } returns Result.success(Unit)

            val vm = createViewModel()
            advanceUntilIdle()

            vm.toggleFollow(author)
            advanceUntilIdle()

            coVerify(exactly = 1) { profileRepository.unfollowUser(followUri) }
            val updatedAuthor =
                vm.uiState.value.items
                    .single()
                    .primary.author
            assertFalse(updatedAuthor.isFollowedByViewer)
            assertNull(updatedAuthor.followingUri)
            assertEquals(ShadowUri.Cleared, profileShadowManager.shadow(author.did)?.followingUri)
            assertNull(vm.uiState.value.error)
        }

    @Test
    fun `toggleFollow unfollows followed author and rolls back with mapped error on failure`() =
        runTest {
            val followUri = "at://did:plc:me/app.bsky.graph.follow/existing"
            val author =
                NotificationAuthor(
                    did = "did:plc:bob",
                    handle = "bob.bsky.social",
                    displayName = "Bob",
                    avatarUrl = null,
                    isFollowedByViewer = true,
                    followingUri = followUri,
                )
            val item = followNotificationItem(primary = author, isFollowBack = false)
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any(), any()) } returns
                Result.success(
                    NotificationFeedPage(
                        items = listOf(item),
                        cursor = null,
                        seenAt = Instant.parse("2026-08-24T12:00:00Z"),
                        unreadCountOnPage = 1,
                    ),
                )
            val rawException = SocketTimeoutException("unfollow timeout internal-ip=10.0.0.9")
            coEvery { profileRepository.unfollowUser(followUri) } returns Result.failure(rawException)

            val vm = createViewModel()
            advanceUntilIdle()

            vm.toggleFollow(author)
            advanceUntilIdle()

            coVerify(exactly = 1) { profileRepository.unfollowUser(followUri) }
            val rolledBackAuthor =
                vm.uiState.value.items
                    .single()
                    .primary.author
            assertTrue(rolledBackAuthor.isFollowedByViewer)
            assertEquals(followUri, rolledBackAuthor.followingUri)
            assertEquals(ShadowUri.Set(followUri), profileShadowManager.shadow(author.did)?.followingUri)
            val error = vm.uiState.value.error
            assertNotNull(error)
            assertFalse(error!!.contains("SocketTimeoutException"))
            assertFalse(error.contains("10.0.0.9"))
        }

    @Test
    fun `toggleFollow rolls back to cleared and reports mapped error when follow fails`() =
        runTest {
            val author = NotificationAuthor("did:plc:carol", "carol.bsky.social", "Carol", null)
            val item = followNotificationItem(primary = author, isFollowBack = false)
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any(), any()) } returns
                Result.success(
                    NotificationFeedPage(
                        items = listOf(item),
                        cursor = null,
                        seenAt = Instant.parse("2026-08-24T12:00:00Z"),
                        unreadCountOnPage = 1,
                    ),
                )
            val rawException = SocketTimeoutException("follow timeout internal-ip=10.0.0.8")
            coEvery { profileRepository.followUser(author.did) } returns Result.failure(rawException)

            val vm = createViewModel()
            advanceUntilIdle()

            vm.toggleFollow(author)
            advanceUntilIdle()

            val rolledBackAuthor =
                vm.uiState.value.items
                    .single()
                    .primary.author
            assertFalse(rolledBackAuthor.isFollowedByViewer)
            assertNull(rolledBackAuthor.followingUri)
            assertEquals(ShadowUri.Cleared, profileShadowManager.shadow(author.did)?.followingUri)
            val error = vm.uiState.value.error
            assertNotNull(error)
            assertFalse(error!!.contains("SocketTimeoutException"))
            assertFalse(error.contains("10.0.0.8"))
        }

    @Test
    fun `external ProfileShadowManager updates reflect in primary, additional, and follows-only filter`() =
        runTest {
            val preferences =
                MutableStateFlow<Map<PrefCategory, NotificationPref>?>(
                    mapOf(PrefCategory.FOLLOW to NotificationPref(false, true, PrefInclude.FOLLOWS)),
                )
            every { prefsRepo.preferences } returns preferences
            val first = NotificationAuthor("did:plc:u1", "u1.bsky.social", "User 1", null, isFollowedByViewer = false)
            val second = NotificationAuthor("did:plc:u2", "u2.bsky.social", "User 2", null, isFollowedByViewer = false)
            val grouped = followNotificationItem(key = "follow-group", primary = first, additional = listOf(second))
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any(), any()) } returns
                Result.success(
                    NotificationFeedPage(
                        items = listOf(grouped),
                        cursor = null,
                        seenAt = Instant.parse("2026-08-24T12:00:00Z"),
                        unreadCountOnPage = 1,
                    ),
                )

            val vm = createViewModel()
            advanceUntilIdle()
            assertTrue(
                vm.uiState.value.items
                    .isEmpty(),
            )

            val externalUri = "at://did:plc:me/app.bsky.graph.follow/ext2"
            profileShadowManager.update(second.did) { it.copy(followingUri = ShadowUri.Set(externalUri)) }
            advanceUntilIdle()

            val visible =
                vm.uiState.value.items
                    .single()
            assertEquals(second.did, visible.primary.author.did)
            assertTrue(visible.primary.author.isFollowedByViewer)
            assertEquals(externalUri, visible.primary.author.followingUri)
        }

    @Test
    fun `toggleFollow ignores second tap while unfollow is in flight and allows refollow after completion`() =
        runTest {
            val followUri = "at://did:plc:me/app.bsky.graph.follow/in-flight"
            val refollowUri = "at://did:plc:me/app.bsky.graph.follow/refollowed"
            val author =
                NotificationAuthor(
                    did = "did:plc:eve",
                    handle = "eve.bsky.social",
                    displayName = "Eve",
                    avatarUrl = null,
                    isFollowedByViewer = true,
                    followingUri = followUri,
                )
            val item = followNotificationItem(primary = author, isFollowBack = false)
            val unfollowGate = CompletableDeferred<Result<Unit>>()
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any(), any()) } returns
                Result.success(
                    NotificationFeedPage(
                        items = listOf(item),
                        cursor = null,
                        seenAt = Instant.parse("2026-08-24T12:00:00Z"),
                        unreadCountOnPage = 1,
                    ),
                )
            coEvery { profileRepository.unfollowUser(followUri) } coAnswers { unfollowGate.await() }
            coEvery { profileRepository.followUser(author.did) } returns Result.success(refollowUri)

            val vm = createViewModel()
            advanceUntilIdle()

            // First tap initiates unfollow and optimistically clears follow state
            vm.toggleFollow(author)
            advanceUntilIdle()

            val unfollowingAuthor =
                vm.uiState.value.items
                    .single()
                    .primary.author
            assertFalse(unfollowingAuthor.isFollowedByViewer)
            assertNull(unfollowingAuthor.followingUri)

            // Second tap while unfollow is still in flight is ignored
            vm.toggleFollow(unfollowingAuthor)
            advanceUntilIdle()
            coVerify(exactly = 0) { profileRepository.followUser(any()) }
            coVerify(exactly = 1) { profileRepository.unfollowUser(followUri) }

            // Complete unfollow, then tap again to refollow cleanly
            unfollowGate.complete(Result.success(Unit))
            advanceUntilIdle()

            vm.toggleFollow(unfollowingAuthor)
            advanceUntilIdle()

            coVerify(exactly = 1) { profileRepository.followUser(author.did) }
            val refollowedAuthor =
                vm.uiState.value.items
                    .single()
                    .primary.author
            assertTrue(refollowedAuthor.isFollowedByViewer)
            assertEquals(refollowUri, refollowedAuthor.followingUri)
            assertEquals(ShadowUri.Set(refollowUri), profileShadowManager.shadow(author.did)?.followingUri)
        }
}
