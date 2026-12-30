package blue.catbird.feature.chat.bluesky

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.SavedStateHandle
import blue.catbird.R
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.CurrentConvoTracker
import blue.catbird.data.chat.MessageDraftStore
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.PostLookupRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ReportSubject
import blue.catbird.feature.moderation.report.ReportWizardViewModel
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.ComAtprotoModerationDefsReasonType
import blue.catbird.services.moderation.BSKY_MODERATION_DID
import blue.catbird.services.moderation.LabelerSubscriptionService
import blue.catbird.services.moderation.LabelerView
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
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
class BskyConversationAfterReportBlockTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val testDispatcher = StandardTestDispatcher()
    private val uiBusScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private lateinit var fakeRepository: FakeBlueskyConversationRepository
    private lateinit var moderationRepository: ModerationRepository
    private lateinit var labelerSubscriptionService: LabelerSubscriptionService
    private lateinit var profileRepository: ProfileRepository
    private lateinit var postLookupRepository: PostLookupRepository
    private lateinit var sessionManager: SessionManager
    private lateinit var draftStore: MessageDraftStore
    private lateinit var currentConvoTracker: CurrentConvoTracker
    private lateinit var atProtoClient: ATProtoClient
    private lateinit var reportWizardViewModel: ReportWizardViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        fakeRepository = FakeBlueskyConversationRepository()
        moderationRepository = mockk(relaxed = true)
        labelerSubscriptionService = mockk()
        profileRepository = mockk(relaxed = true)
        postLookupRepository = mockk(relaxed = true)
        sessionManager = mockk(relaxed = true)
        draftStore = MessageDraftStore()
        currentConvoTracker = CurrentConvoTracker()
        atProtoClient = mockk(relaxed = true)
        every { atProtoClient.getDid() } returns "did:plc:me"
        coEvery { profileRepository.getProfile(any()) } returns Result.failure(RuntimeException("n/a"))
        coEvery {
            moderationRepository.createReport(any(), any(), any(), any(), any())
        } returns Result.success(Unit)
        val labelersFlow =
            MutableStateFlow(
                listOf(
                    LabelerView(
                        uri = "at://$BSKY_MODERATION_DID/app.bsky.labeler.service/self",
                        did = BSKY_MODERATION_DID,
                        handle = "moderation.bsky.app",
                        displayName = "Bluesky Moderation Service",
                        description = null,
                        avatarUrl = null,
                        likeCount = 0,
                        likeUri = null,
                        labelValues = emptyList(),
                        definitions = emptyList(),
                        reasonTypes = null,
                        subjectTypes = null,
                        subjectCollections = null,
                        isAppLabeler = true,
                        isRegionallyMandated = false,
                    ),
                ),
            )
        every { labelerSubscriptionService.myLabelers } returns labelersFlow
        reportWizardViewModel = ReportWizardViewModel(moderationRepository, labelerSubscriptionService)
    }

    @After
    fun tearDown() {
        uiBusScope.cancel()
        Dispatchers.resetMain()
    }

    private fun mountScreen(
        members: List<BlueskyProfile>,
        messages: List<BlueskyMessage>,
    ): BskyConversationViewModel {
        fakeRepository.conversations =
            listOf(
                BlueskyConvo(
                    id = "convo-1",
                    rev = "1",
                    members = members,
                    lastMessage = null,
                    unreadCount = 0,
                    muted = false,
                    status = null,
                ),
            )
        fakeRepository.messages = messages

        val vm =
            BskyConversationViewModel(
                repository = fakeRepository,
                profileRepository = profileRepository,
                postLookupRepository = postLookupRepository,
                chatEventBus = ChatEventBus(fakeRepository, sessionManager, uiBusScope, Dispatchers.Unconfined),
                draftStore = draftStore,
                currentConvoTracker = currentConvoTracker,
                atProtoClient = atProtoClient,
                savedStateHandle = SavedStateHandle(mapOf("convoId" to "convo-1")),
            )

        composeRule.setContent {
            MaterialTheme {
                BskyConversationScreen(
                    convoId = "convo-1",
                    onBack = {},
                    viewModel = vm,
                    reportWizardViewModel = reportWizardViewModel,
                )
            }
        }
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()
        return vm
    }

    private fun submitSpamReportForMessage(messageText: String) {
        val context = composeRule.activity
        composeRule.onNodeWithText(messageText).performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.chat_report_message)).performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Misleading").performScrollTo().performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Spam").performScrollTo().performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.thread_mod_submit_report)).performScrollTo().performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()
    }

    @Test
    fun `tapping Block in AfterReportDialog blocks matching unblocked direct partner`() {
        coEvery { profileRepository.blockUser("did:plc:other") } returns
            Result.success("at://did:plc:me/app.bsky.graph.block/new")
        val context = composeRule.activity
        mountScreen(
            members =
                listOf(
                    BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
                    BlueskyProfile("did:plc:other", "other.bsky.social", "Other", null),
                ),
            messages =
                listOf(
                    BlueskyMessage(
                        id = "msg-1",
                        rev = "1",
                        senderDid = "did:plc:other",
                        text = "Harassing message",
                        sentAt = Date(1_700_000_000_000L),
                        isFromMe = false,
                    ),
                ),
        )

        submitSpamReportForMessage("Harassing message")

        composeRule.onNodeWithText(context.getString(R.string.chat_report_submitted)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.lists_block)).assertIsDisplayed().performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        coVerify(exactly = 1) { profileRepository.blockUser("did:plc:other") }
        coVerify(exactly = 0) { profileRepository.unblockUser(any()) }
    }

    @Test
    fun `after report dialog hides Block and never unblocks when direct partner is already blocked`() {
        val blockedProfile =
            mockk<ProfileDetailed>(relaxed = true) {
                every { isBlocked } returns true
                every { blockUri } returns "at://did:plc:me/app.bsky.graph.block/existing"
            }
        coEvery { profileRepository.getProfile("did:plc:other") } returns Result.success(blockedProfile)
        val context = composeRule.activity
        val vm =
            mountScreen(
                members =
                    listOf(
                        BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
                        BlueskyProfile("did:plc:other", "other.bsky.social", "Other", null),
                    ),
                messages =
                    listOf(
                        BlueskyMessage(
                            id = "msg-1",
                            rev = "1",
                            senderDid = "did:plc:other",
                            text = "Blocked sender message",
                            sentAt = Date(1_700_000_000_000L),
                            isFromMe = false,
                        ),
                    ),
            )

        submitSpamReportForMessage("Blocked sender message")

        composeRule.onNodeWithText(context.getString(R.string.chat_report_submitted)).assertIsDisplayed()
        composeRule
            .onNodeWithText(context.getString(R.string.chat_thank_you_for_submitting_this_report_group))
            .assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.lists_block)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.chat_leave)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.common_done)).assertIsDisplayed()

        // Tap-time guard recheck must remain block-only and never unblock an already blocked partner.
        vm.blockReportedSender("did:plc:other")
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 0) { profileRepository.unblockUser(any()) }
        coVerify(exactly = 0) { profileRepository.blockUser(any()) }
    }

    @Test
    fun `after report dialog hides Block and never blocks unrelated roster member when reported sender differs`() {
        val context = composeRule.activity
        val vm =
            mountScreen(
                members =
                    listOf(
                        BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
                        BlueskyProfile("did:plc:alice", "alice.bsky.social", "Alice", null),
                    ),
                messages =
                    listOf(
                        BlueskyMessage(
                            id = "msg-bob",
                            rev = "1",
                            senderDid = "did:plc:bob",
                            text = "Message from different sender",
                            sentAt = Date(1_700_000_001_000L),
                            isFromMe = false,
                        ),
                    ),
            )

        submitSpamReportForMessage("Message from different sender")

        coVerify(exactly = 1) {
            moderationRepository.createReport(
                reasonType = ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM,
                subject =
                    ReportSubject.ConvoMessage(
                        convoId = "convo-1",
                        messageId = "msg-bob",
                        senderDid = "did:plc:bob",
                    ),
                reason = null,
                labelerDid = null,
                modToolMeta = null,
            )
        }
        composeRule.onNodeWithText(context.getString(R.string.chat_report_submitted)).assertIsDisplayed()
        composeRule
            .onNodeWithText(context.getString(R.string.chat_thank_you_for_submitting_this_report_group))
            .assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.lists_block)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.chat_leave)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.common_done)).assertIsDisplayed()

        // Tap-time guard recheck must never block the unrelated roster member.
        vm.blockReportedSender("did:plc:bob")
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 0) { profileRepository.blockUser(any()) }
        coVerify(exactly = 0) { profileRepository.unblockUser(any()) }
    }
}
