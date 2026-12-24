package blue.catbird.feature.chat

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.MessageDraftStore
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MlsSdkManager
import blue.catbird.ui.components.applyMentionReplacement
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class MlsConversationMentionsTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val testDispatcher = StandardTestDispatcher()
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private lateinit var mlsSdkManager: MlsSdkManager
    private lateinit var sessionManager: SessionManager
    private lateinit var messageProcessor: MLSMessageProcessor
    private lateinit var mlsClient: MLSClient
    private lateinit var mlsImageSender: MLSImageSender
    private lateinit var mlsImageCache: MLSImageCache
    private lateinit var blockCoordinator: MLSBlockCoordinator
    private lateinit var moderationRepository: ModerationRepository

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        mlsSdkManager = mockk(relaxed = true)
        sessionManager = mockk(relaxed = true)
        messageProcessor = mockk(relaxed = true)
        mlsClient = mockk(relaxed = true)
        mlsImageSender = mockk(relaxed = true)
        mlsImageCache = mockk(relaxed = true)
        blockCoordinator = mockk(relaxed = true)
        moderationRepository = mockk(relaxed = true)

        every { sessionManager.getSession() } returns
            mockk(relaxed = true) {
                every { did } returns "did:plc:me"
            }
        every { mlsSdkManager.observeConversation(any()) } returns emptyFlow()
        every { mlsSdkManager.observeReactions(any()) } returns emptyFlow()
        every { mlsSdkManager.observeMembers(any()) } returns emptyFlow()
        every { mlsSdkManager.observeMessages(any()) } returns flowOf(emptyList())
        every { mlsSdkManager.getConversationSnapshot(any()) } returns
            ConversationEntity(
                conversationID = "mls-convo-1",
                currentUserDID = "did:plc:me",
                groupId = ByteArray(16),
                epoch = 1L,
                title = "Encrypted Crew",
                createdAt = Date(),
                updatedAt = Date(),
            )
    }

    @After
    fun tearDown() {
        uiScope.cancel()
        Dispatchers.resetMain()
    }

    private fun member(
        did: String,
        handle: String?,
        displayName: String? = null,
        isActive: Boolean = true,
        leafIndex: Int = 0,
    ) = MemberEntity(
        memberID = "$did-$leafIndex",
        conversationID = "mls-convo-1",
        currentUserDID = "did:plc:me",
        did = did,
        handle = handle,
        displayName = displayName,
        leafIndex = leafIndex,
        addedAt = Date(),
        updatedAt = Date(),
        isActive = isActive,
    )

    private fun createViewModel(
        ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = testDispatcher,
        appScope: CoroutineScope = CoroutineScope(testDispatcher),
    ): ConversationDetailViewModel =
        ConversationDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("conversationId" to "mls-convo-1")),
            mlsSdkManager = mlsSdkManager,
            sessionManager = sessionManager,
            messageProcessor = messageProcessor,
            mlsClient = mlsClient,
            mlsImageSender = mlsImageSender,
            mlsImageCache = mlsImageCache,
            blockCoordinator = blockCoordinator,
            moderationRepository = moderationRepository,
            ioDispatcher = ioDispatcher,
            applicationScope = appScope,
            draftStore = MessageDraftStore(),
        )

    @Test
    fun `ConversationDetailViewModel has zero SearchRepository dependency (strict MLS privacy boundary)`() {
        val ctorParamTypes =
            ConversationDetailViewModel::class.java.declaredConstructors.flatMap { it.parameterTypes.toList() }
        val fieldTypes = ConversationDetailViewModel::class.java.declaredFields.map { it.type }
        assertTrue(
            "Encrypted MLS ViewModel must never reference SearchRepository",
            (ctorParamTypes + fieldTypes).none { SearchRepository::class.java.isAssignableFrom(it) },
        )
    }

    @Test
    fun `bare at and filtered queries use only local active MLS members excluding self and invalid handles`() =
        runTest {
            val members =
                listOf(
                    member("did:plc:me#dev1", "me.bsky.social", "Me", leafIndex = 0),
                    member("did:plc:alice#dev1", "alice.bsky.social", "Alice", leafIndex = 1),
                    member("did:plc:alice#dev2", "alice.bsky.social", "Alice", leafIndex = 2),
                    member("did:plc:bob", "real-alice-fan.bsky.social", "Bob", leafIndex = 3),
                    member("did:plc:carol", "carol.bsky.social", "Alice Carol", leafIndex = 4),
                    member("did:plc:nohandle", null, "No Handle", leafIndex = 5),
                    member("did:plc:inactive", "inactive.bsky.social", "Inactive", isActive = false, leafIndex = 6),
                )
            every { mlsSdkManager.getActiveMembersSnapshot("mls-convo-1") } returns members.filter { it.isActive }

            val vm = createViewModel()
            advanceUntilIdle()

            // Bare @ shows all 3 eligible non-self local members
            vm.onComposerValueChanged(TextFieldValue("@", TextRange(1)))
            val bare = vm.mentionState.value
            assertTrue(bare.isVisible)
            assertFalse(bare.isLoading)
            assertEquals(3, bare.suggestions.size)
            assertTrue(bare.suggestions.none { it.did.startsWith("did:plc:me") })

            // Prefix matches rank ahead of substring matches
            vm.onComposerValueChanged(TextFieldValue("hey @ali", TextRange(8)))
            val rankedHandles =
                vm.mentionState.value.suggestions
                    .map { it.handle }
            assertEquals(
                listOf("alice.bsky.social", "carol.bsky.social", "real-alice-fan.bsky.social"),
                rankedHandles,
            )

            // Mid-email does not trigger
            vm.onComposerValueChanged(TextFieldValue("mail a@b.com", TextRange(12)))
            assertFalse(vm.mentionState.value.isVisible)

            // Dismissing hides until query changes
            vm.onComposerValueChanged(TextFieldValue("@al", TextRange(3)))
            assertTrue(vm.mentionState.value.isVisible)
            vm.dismissMentions()
            assertFalse(vm.mentionState.value.isVisible)
            vm.onComposerValueChanged(TextFieldValue("@al", TextRange(3)))
            assertFalse(vm.mentionState.value.isVisible)
            vm.onComposerValueChanged(TextFieldValue("@ali", TextRange(4)))
            assertTrue(vm.mentionState.value.isVisible)
        }

    @Test
    fun `live member updates refresh active MLS suggestions and selection sends plain text`() =
        runTest {
            val membersFlow =
                MutableStateFlow(
                    listOf(
                        member("did:plc:me", "me.bsky.social", "Me", leafIndex = 0),
                        member("did:plc:alice", "alice.bsky.social", "Alice", leafIndex = 1),
                    ),
                )
            every { mlsSdkManager.observeMembers("mls-convo-1") } returns membersFlow
            every { mlsSdkManager.getActiveMembersSnapshot("mls-convo-1") } returns membersFlow.value

            val vm = createViewModel()
            advanceUntilIdle()

            val initialInput = TextFieldValue("hi @al there", TextRange(6))
            vm.onComposerValueChanged(initialInput)
            val initialHandles =
                vm.mentionState.value.suggestions
                    .map { it.handle }
            assertEquals(listOf("alice.bsky.social"), initialHandles)

            // New member joins mid-chat
            membersFlow.value =
                membersFlow.value + member("did:plc:alex", "alex.uno", "Alex", leafIndex = 2)
            advanceUntilIdle()
            val updatedHandles =
                vm.mentionState.value.suggestions
                    .map { it.handle }
            assertEquals(listOf("alex.uno", "alice.bsky.social"), updatedHandles)

            // Select @alex.uno preserving trailing text & cursor
            val token = vm.mentionState.value.token!!
            val updated = applyMentionReplacement(initialInput, token, "alex.uno")
            vm.onMentionSelected(updated)
            assertEquals("hi @alex.uno  there", updated.text)
            assertEquals(TextRange(13), updated.selection)
            assertFalse(vm.mentionState.value.isVisible)

            // Plain text sent without altering MLS wire format
            vm.sendMessage(updated.text)
            advanceUntilIdle()
            coVerify(exactly = 1) {
                messageProcessor.sendMessage("mls-convo-1", "hi @alex.uno  there", null)
            }
        }

    private fun mountMlsScreenWithTwoPeers(counts: MutableMap<ChatCompositionProbe, Int> = mutableMapOf()): ConversationDetailViewModel {
        val members =
            listOf(
                member("did:plc:me", "me.bsky.social", "Me", leafIndex = 0),
                member("did:plc:alice", "alice.bsky.social", "Alice", leafIndex = 1),
                member("did:plc:bob", "bob.bsky.social", "Bob", leafIndex = 2),
            )
        every { mlsSdkManager.getActiveMembersSnapshot("mls-convo-1") } returns members
        every { mlsSdkManager.observeMessages("mls-convo-1") } returns
            flowOf(
                listOf(
                    MessageEntity(
                        messageID = "m1",
                        currentUserDID = "did:plc:me",
                        conversationID = "mls-convo-1",
                        senderDID = "did:plc:alice",
                        plaintext = "Hello encrypted",
                        sentAt = Date(1_700_000_000_000L),
                        epoch = 1L,
                        sequenceNumber = 1L,
                    ),
                ),
            )
        val vm = createViewModel(ioDispatcher = Dispatchers.Unconfined, appScope = uiScope)
        val probe: (ChatCompositionProbe) -> Unit = { counts[it] = (counts[it] ?: 0) + 1 }
        composeRule.setContent {
            CompositionLocalProvider(LocalChatCompositionProbe provides probe) {
                MaterialTheme { ConversationDetailScreen(conversationId = "mls-convo-1", onBack = {}, viewModel = vm) }
            }
        }
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()
        return vm
    }

    @Test
    fun `MLS screen shows local suggestions without In chat badge, inserts on tap, and does not recompose list`() {
        val counts = mutableMapOf<ChatCompositionProbe, Int>()
        val vm = mountMlsScreenWithTwoPeers(counts)
        val beforeCounts = counts.toMap()

        composeRule.onNode(hasSetTextAction()).performTextInput("@")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("mls_mention_suggestions_strip").assertIsDisplayed()
        composeRule.onNodeWithText("@alice.bsky.social").assertIsDisplayed()
        composeRule.onNodeWithText("@bob.bsky.social").assertIsDisplayed()
        composeRule.onNodeWithText("In chat").assertDoesNotExist()
        assertEquals("typing @ must not recompose screen root or message rows", beforeCounts, counts.toMap())

        composeRule.onNodeWithTag("mls_mention_suggestions_strip_item_did:plc:alice").performClick()
        composeRule.waitForIdle()

        assertEquals("@alice.bsky.social ", vm.getDraft())
        composeRule.onNodeWithTag("mls_mention_suggestions_strip").assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `MLS screen supports hardware keyboard Down Enter without sending and Escape dismissal`() {
        val vm = mountMlsScreenWithTwoPeers()
        val field = composeRule.onNode(hasSetTextAction())

        field.performTextInput("@")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mls_mention_suggestions_strip").assertIsDisplayed()

        field.performKeyInput {
            pressKey(Key.DirectionDown)
            pressKey(Key.Enter)
        }
        composeRule.waitForIdle()
        assertEquals("@bob.bsky.social ", vm.getDraft())
        composeRule.onNodeWithTag("mls_mention_suggestions_strip").assertDoesNotExist()
        coVerify(exactly = 0) { messageProcessor.sendMessage(any(), any(), any()) }

        field.performTextInput("@")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mls_mention_suggestions_strip").assertIsDisplayed()
        field.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mls_mention_suggestions_strip").assertDoesNotExist()
    }
}
