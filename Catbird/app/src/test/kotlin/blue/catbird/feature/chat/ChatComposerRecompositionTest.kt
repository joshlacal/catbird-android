package blue.catbird.feature.chat

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.CurrentConvoTracker
import blue.catbird.data.chat.MessageDraftStore
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.PostLookupRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.feature.chat.bluesky.BskyConversationScreen
import blue.catbird.feature.chat.bluesky.BskyConversationViewModel
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.client.ATProtoClient
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date

/**
 * Regression for Stitch insight f70dded0: typing in either chat composer must recompose only
 * the composer, not the screen root or any message row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ChatComposerRecompositionTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val busScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val counts = mutableMapOf<ChatCompositionProbe, Int>()
    private val probe: (ChatCompositionProbe) -> Unit = { counts[it] = (counts[it] ?: 0) + 1 }

    @After
    fun tearDown() {
        busScope.cancel()
    }

    private fun typeAndAssertNoListRecomposition(typed: String) {
        composeRule.waitForIdle()
        assertTrue("message rows rendered", (counts[ChatCompositionProbe.MESSAGE_ROW] ?: 0) > 0)
        assertTrue("screen root rendered", (counts[ChatCompositionProbe.SCREEN_ROOT] ?: 0) > 0)
        val before = counts.toMap()

        val field = composeRule.onNode(hasSetTextAction())
        typed.forEach { ch ->
            field.performTextInput(ch.toString())
            composeRule.waitForIdle()
        }

        assertEquals("typing recomposed the screen root or message rows", before, counts.toMap())
    }

    @Test
    fun `typing in the Bluesky DM composer recomposes neither the screen root nor message rows`() {
        val repo =
            FakeBlueskyConversationRepository().apply {
                conversations =
                    listOf(
                        BlueskyConvo(
                            id = "convo-1",
                            rev = "1",
                            members =
                                listOf(
                                    BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
                                    BlueskyProfile("did:plc:other", "other.bsky.social", "Other", null),
                                ),
                            lastMessage = null,
                            unreadCount = 0,
                            muted = false,
                            status = null,
                        ),
                    )
                messages =
                    (1..15).map { i ->
                        BlueskyMessage(
                            id = "m$i",
                            rev = "$i",
                            senderDid = if (i % 2 == 0) "did:plc:me" else "did:plc:other",
                            text = "message $i",
                            sentAt = Date(1_700_000_000_000L + i * 1_000L),
                            isFromMe = i % 2 == 0,
                        )
                    }
            }
        val profileRepository: ProfileRepository = mockk(relaxed = true)
        coEvery { profileRepository.getProfile(any()) } returns Result.failure(RuntimeException("n/a"))
        val atProtoClient: ATProtoClient = mockk(relaxed = true)
        every { atProtoClient.getDid() } returns "did:plc:me"
        val sessionManager: SessionManager = mockk(relaxed = true)
        val draftStore = MessageDraftStore()
        val vm =
            BskyConversationViewModel(
                repository = repo,
                moderationRepository = mockk(relaxed = true),
                profileRepository = profileRepository,
                postLookupRepository = mockk<PostLookupRepository>(relaxed = true),
                chatEventBus = ChatEventBus(repo, sessionManager, busScope, Dispatchers.Unconfined),
                draftStore = draftStore,
                currentConvoTracker = CurrentConvoTracker(),
                atProtoClient = atProtoClient,
                savedStateHandle = SavedStateHandle(mapOf("convoId" to "convo-1")),
            )

        composeRule.setContent {
            CompositionLocalProvider(LocalChatCompositionProbe provides probe) {
                MaterialTheme { BskyConversationScreen(convoId = "convo-1", onBack = {}, viewModel = vm) }
            }
        }

        typeAndAssertNoListRecomposition("hello there friend!!")
        assertEquals("draft persisted per keystroke", "hello there friend!!", draftStore.get("convo-1"))
        assertEquals("hello there friend!!", vm.getDraft())
    }

    @Test
    fun `typing in the MLS conversation composer recomposes neither the screen root nor message rows`() {
        val mlsSdkManager: MlsSdkManager = mockk(relaxed = true)
        val sessionManager: SessionManager = mockk(relaxed = true)
        every { sessionManager.getSession() } returns
            mockk(relaxed = true) {
                every { did } returns "did:plc:me"
            }
        every { mlsSdkManager.observeConversation(any()) } returns emptyFlow()
        every { mlsSdkManager.observeReactions(any()) } returns emptyFlow()
        every { mlsSdkManager.getConversationSnapshot(any()) } returns null
        every { mlsSdkManager.observeMessages(any()) } returns
            flowOf(
                (1..15).map { i ->
                    MessageEntity(
                        messageID = "m$i",
                        currentUserDID = "did:plc:me",
                        conversationID = "convo-1",
                        senderDID = if (i % 2 == 0) "did:plc:me" else "did:plc:other",
                        plaintext = "message $i",
                        sentAt = Date(1_700_000_000_000L + i * 1_000L),
                        epoch = 1L,
                        sequenceNumber = i.toLong(),
                    )
                },
            )
        val draftStore = MessageDraftStore()
        val vm =
            ConversationDetailViewModel(
                savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-1")),
                mlsSdkManager = mlsSdkManager,
                sessionManager = sessionManager,
                messageProcessor = mockk<MLSMessageProcessor>(relaxed = true),
                mlsClient = mockk<MLSClient>(relaxed = true),
                mlsImageSender = mockk<MLSImageSender>(relaxed = true),
                mlsImageCache = mockk<MLSImageCache>(relaxed = true),
                blockCoordinator = mockk<MLSBlockCoordinator>(relaxed = true),
                moderationRepository = mockk<ModerationRepository>(relaxed = true),
                ioDispatcher = Dispatchers.Unconfined,
                applicationScope = busScope,
                draftStore = draftStore,
            )

        composeRule.setContent {
            CompositionLocalProvider(LocalChatCompositionProbe provides probe) {
                MaterialTheme { ConversationDetailScreen(conversationId = "convo-1", onBack = {}, viewModel = vm) }
            }
        }

        typeAndAssertNoListRecomposition("encrypted hello 1234")
        assertEquals("encrypted hello 1234", vm.getDraft())
    }
}
