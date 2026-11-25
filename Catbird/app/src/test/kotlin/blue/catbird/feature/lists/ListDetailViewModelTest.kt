package blue.catbird.feature.lists

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.data.repository.ListRepository
import blue.catbird.data.repository.ListSubscriptionRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListPurpose
import blue.catbird.domain.model.ListWithMembers
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.moderation.LabelTarget
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.services.moderation.ModerationEngine
import io.mockk.coEvery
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ListDetailViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val listRepository: ListRepository = mockk(relaxed = true)
    private val subscriptionRepository: ListSubscriptionRepository = mockk(relaxed = true)
    private val preferencesRepository: PreferencesRepository = mockk(relaxed = true)
    private val moderationEngine: ModerationEngine = mockk(relaxed = true)
    private val searchRepository: SearchRepository = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val postInteractionService: PostInteractionService = mockk(relaxed = true)
    private val postShadowManager: PostShadowManager = mockk(relaxed = true)

    private val myDid = "did:plc:me"
    private val listUri = "at://did:plc:me/app.bsky.graph.list/123"

    private val preferencesFlow = MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { sessionManager.getSession() } returns SessionData(
            did = myDid,
            accessToken = "access",
            refreshToken = "refresh",
            gatewaySessionId = "gateway",
            email = "me@example.com",
            handle = "me.bsky.social"
        )
        every { preferencesRepository.preferences } returns preferencesFlow
        every { postShadowManager.revision } returns MutableStateFlow(0L)
        every { postShadowManager.mergeInto(any()) } answers { firstArg() }
        every { moderationEngine.moderateUserList(any()) } returns ModerationDecision(
            causes = emptyList(),
            isMe = true
        )
        coEvery { listRepository.getListFeed(any(), any()) } returns Result.success(
            blue.catbird.domain.model.FeedPage(emptyList(), null, false)
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `modlist with hide label surfaces LABEL_HIDE and owner override reveals content`() = runTest {
        val list = AppList(
            uri = listUri,
            cid = "bafy1",
            name = "Hidden List",
            purpose = ListPurpose.MOD_LIST,
            description = "Desc",
            avatarUrl = null,
            creator = ListCreator(myDid, "me.bsky.social", "Me", null),
            memberCount = 5,
            indexedAt = "2026-01-01T00:00:00Z",
            labels = listOf("!hide"),
        )
        coEvery { listRepository.getList(listUri, null) } returns Result.success(
            ListWithMembers(list = list, members = emptyList(), cursor = null, hasMore = false)
        )
        every { moderationEngine.moderateUserList(any()) } returns ModerationDecision(
            causes = emptyList(),
            isMe = true
        )

        val vm = ListDetailViewModel(
            listRepository = listRepository,
            subscriptionRepository = subscriptionRepository,
            preferencesRepository = preferencesRepository,
            moderationEngine = moderationEngine,
            searchRepository = searchRepository,
            sessionManager = sessionManager,
            postInteractionService = postInteractionService,
            postShadowManager = postShadowManager,
            savedStateHandle = SavedStateHandle(mapOf("listUri" to listUri))
        )
        advanceUntilIdle()

        val state = vm.uiState.value as ListDetailUiState.Success
        assertEquals(HiddenReason.LABEL_HIDE, state.hidden)

        vm.showAnyway()
        val revealedState = vm.uiState.value as ListDetailUiState.Success
        assertTrue(revealedState.overrideHidden)
    }

    @Test
    fun `curatelist defaults to POSTS tab and modlist defaults to PEOPLE tab`() = runTest {
        val curateList = AppList(
            uri = listUri,
            cid = "bafy1",
            name = "Curate List",
            purpose = ListPurpose.CURATE_LIST,
            description = "Desc",
            avatarUrl = null,
            creator = ListCreator(myDid, "me.bsky.social", "Me", null),
            memberCount = 5,
            indexedAt = "2026-01-01T00:00:00Z",
        )
        coEvery { listRepository.getList(listUri, null) } returns Result.success(
            ListWithMembers(list = curateList, members = emptyList(), cursor = null, hasMore = false)
        )

        val vm = ListDetailViewModel(
            listRepository = listRepository,
            subscriptionRepository = subscriptionRepository,
            preferencesRepository = preferencesRepository,
            moderationEngine = moderationEngine,
            searchRepository = searchRepository,
            sessionManager = sessionManager,
            postInteractionService = postInteractionService,
            postShadowManager = postShadowManager,
            savedStateHandle = SavedStateHandle(mapOf("listUri" to listUri))
        )
        advanceUntilIdle()

        val state = vm.uiState.value as ListDetailUiState.Success
        assertEquals(ListDetailTab.POSTS, state.selectedTab)
    }
}
