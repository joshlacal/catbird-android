package blue.catbird.feature.chat.bluesky

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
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
class BskyConversationReportingTest {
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
        messages: List<BlueskyMessage> = emptyList(),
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

    private fun selectSpamReason() {
        composeRule.onNodeWithText("Misleading").performScrollTo().performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Spam").performScrollTo().performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()
    }

    private fun mountDirectMessage(text: String) {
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
                        text = text,
                        sentAt = Date(1_700_000_000_000L),
                        isFromMe = false,
                    ),
                ),
        )
    }

    @Test
    fun `reporting received DM message uses ReportWizardSheet and opens AfterReportDialog with Block on success`() {
        coEvery {
            moderationRepository.createReport(any(), any(), any(), any(), any())
        } returns Result.success(Unit)
        val context = composeRule.activity
        mountDirectMessage("Suspicious link")

        composeRule.onNodeWithText("Suspicious link").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.chat_report_message)).performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.thread_mod_why_are_you_reporting_this)).assertIsDisplayed()
        selectSpamReason()

        composeRule.onNodeWithText(context.getString(R.string.thread_mod_submit_report)).performScrollTo().performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        coVerify(exactly = 1) {
            moderationRepository.createReport(
                reasonType = ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM,
                subject =
                    ReportSubject.ConvoMessage(
                        convoId = "convo-1",
                        messageId = "msg-1",
                        senderDid = "did:plc:other",
                    ),
                reason = null,
                labelerDid = null,
                modToolMeta = null,
            )
        }
        composeRule.onNodeWithText(context.getString(R.string.chat_report_submitted)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.lists_block)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.chat_leave)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.common_done)).assertIsDisplayed()
    }

    @Test
    fun `failed report keeps ReportWizardSheet open with inline error and retries without opening AfterReportDialog early`() {
        coEvery {
            moderationRepository.createReport(any(), any(), any(), any(), any())
        } returns Result.failure(RuntimeException("Offline"))
        val context = composeRule.activity
        mountDirectMessage("Phishing attempt")

        composeRule.onNodeWithText("Phishing attempt").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.chat_report_message)).performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()
        selectSpamReason()

        composeRule
            .onNode(
                hasSetTextAction() and
                    hasText(context.getString(R.string.thread_mod_additional_details_optional)),
            ).performScrollTo()
            .performTextInput("Phishing details")
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.onNodeWithText(context.getString(R.string.thread_mod_submit_report)).performScrollTo().performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        // Wizard remains open, inline error shown, AfterReportDialog NOT shown
        composeRule.onNodeWithText(context.getString(R.string.chat_report_submitted)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.thread_mod_submit_report)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Phishing details").assertIsDisplayed()

        // Retry succeeds and opens AfterReportDialog
        coEvery {
            moderationRepository.createReport(any(), any(), any(), any(), any())
        } returns Result.success(Unit)
        composeRule.onNodeWithText(context.getString(R.string.thread_mod_submit_report)).performScrollTo().performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.chat_report_submitted)).assertIsDisplayed()
        coVerify(exactly = 2) {
            moderationRepository.createReport(
                reasonType = ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM,
                subject =
                    ReportSubject.ConvoMessage(
                        convoId = "convo-1",
                        messageId = "msg-1",
                        senderDid = "did:plc:other",
                    ),
                reason = "Phishing details",
                labelerDid = null,
                modToolMeta = null,
            )
        }
    }

    @Test
    fun `group conversation report with reversed member order shows guidance without submitting arbitrary participant`() {
        val context = composeRule.activity

        mountScreen(
            members =
                listOf(
                    BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
                    BlueskyProfile("did:plc:bob", "bob.bsky.social", "Bob", null),
                    BlueskyProfile("did:plc:alice", "alice.bsky.social", "Alice", null),
                ),
            messages = emptyList(),
        )

        composeRule.onNodeWithContentDescription("More").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.chat_report_conversation)).performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.chat_report_group_select_message)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.thread_mod_why_are_you_reporting_this)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.chat_report_submitted)).assertDoesNotExist()
        coVerify(exactly = 0) {
            moderationRepository.createReport(any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `group conversation report with unrelated latest reply shows guidance instead of reporting latest sender`() {
        val context = composeRule.activity

        mountScreen(
            members =
                listOf(
                    BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
                    BlueskyProfile("did:plc:alice", "alice.bsky.social", "Alice", null),
                    BlueskyProfile("did:plc:bob", "bob.bsky.social", "Bob", null),
                ),
            messages =
                listOf(
                    BlueskyMessage(
                        id = "msg-bob",
                        rev = "3",
                        senderDid = "did:plc:bob",
                        text = "Unrelated latest reply",
                        sentAt = Date(1_700_000_003_000L),
                        isFromMe = false,
                    ),
                    BlueskyMessage(
                        id = "msg-deleted",
                        rev = "2",
                        senderDid = "did:plc:alice",
                        text = "",
                        sentAt = Date(1_700_000_002_000L),
                        isFromMe = false,
                        isDeleted = true,
                    ),
                    BlueskyMessage(
                        id = "msg-alice",
                        rev = "1",
                        senderDid = "did:plc:alice",
                        text = "Abusive group message",
                        sentAt = Date(1_700_000_001_000L),
                        isFromMe = false,
                    ),
                ),
        )

        composeRule.onNodeWithContentDescription("More").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.chat_report_conversation)).performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.chat_report_group_select_message)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.thread_mod_why_are_you_reporting_this)).assertDoesNotExist()
        coVerify(exactly = 0) {
            moderationRepository.createReport(any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `explicit message selection in group reports chosen message and hides Block in AfterReportDialog`() {
        coEvery {
            moderationRepository.createReport(any(), any(), any(), any(), any())
        } returns Result.success(Unit)
        val context = composeRule.activity

        mountScreen(
            members =
                listOf(
                    BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
                    BlueskyProfile("did:plc:bob", "bob.bsky.social", "Bob", null),
                    BlueskyProfile("did:plc:alice", "alice.bsky.social", "Alice", null),
                ),
            messages =
                listOf(
                    BlueskyMessage(
                        id = "msg-bob",
                        rev = "2",
                        senderDid = "did:plc:bob",
                        text = "Unrelated latest reply",
                        sentAt = Date(1_700_000_002_000L),
                        isFromMe = false,
                    ),
                    BlueskyMessage(
                        id = "msg-alice",
                        rev = "1",
                        senderDid = "did:plc:alice",
                        text = "Abusive group message",
                        sentAt = Date(1_700_000_001_000L),
                        isFromMe = false,
                    ),
                ),
        )

        composeRule.onNodeWithText("Abusive group message").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.chat_report_message)).performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()
        selectSpamReason()
        composeRule.onNodeWithText(context.getString(R.string.thread_mod_submit_report)).performScrollTo().performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        coVerify(exactly = 1) {
            moderationRepository.createReport(
                reasonType = ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM,
                subject =
                    ReportSubject.ConvoMessage(
                        convoId = "convo-1",
                        messageId = "msg-alice",
                        senderDid = "did:plc:alice",
                    ),
                reason = null,
                labelerDid = null,
                modToolMeta = null,
            )
        }
        composeRule.onNodeWithText(context.getString(R.string.chat_report_submitted)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.lists_block)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.chat_leave)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.common_done)).assertIsDisplayed()
    }

    @Test
    fun `one-to-one conversation report with only own and deleted messages falls back to partner convoRef`() {
        coEvery {
            moderationRepository.createReport(any(), any(), any(), any(), any())
        } returns Result.success(Unit)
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
                        id = "msg-del",
                        rev = "2",
                        senderDid = "did:plc:other",
                        text = "",
                        sentAt = Date(1_700_000_002_000L),
                        isFromMe = false,
                        isDeleted = true,
                    ),
                    BlueskyMessage(
                        id = "msg-me",
                        rev = "1",
                        senderDid = "did:plc:me",
                        text = "Hello",
                        sentAt = Date(1_700_000_001_000L),
                        isFromMe = true,
                    ),
                ),
        )

        composeRule.onNodeWithContentDescription("More").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.chat_report_conversation)).performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()
        selectSpamReason()
        composeRule.onNodeWithText(context.getString(R.string.thread_mod_submit_report)).performScrollTo().performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        coVerify(exactly = 1) {
            moderationRepository.createReport(
                reasonType = ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM,
                subject =
                    ReportSubject.ConvoMessage(
                        convoId = "convo-1",
                        messageId = "",
                        senderDid = "did:plc:other",
                    ),
                reason = null,
                labelerDid = null,
                modToolMeta = null,
            )
        }
        composeRule.onNodeWithText(context.getString(R.string.chat_report_submitted)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.lists_block)).assertIsDisplayed()
    }

    @Test
    fun `conversation report while roster is missing asks for explicit message selection`() {
        val context = composeRule.activity
        mountScreen(
            members = emptyList(),
            messages =
                listOf(
                    BlueskyMessage(
                        id = "msg-early",
                        rev = "1",
                        senderDid = "did:plc:alice",
                        text = "Incoming before metadata loads",
                        sentAt = Date(1_700_000_001_000L),
                        isFromMe = false,
                    ),
                ),
        )

        composeRule.onNodeWithContentDescription("More").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.chat_report_conversation)).performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.chat_report_select_message)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.thread_mod_why_are_you_reporting_this)).assertDoesNotExist()
        coVerify(exactly = 0) {
            moderationRepository.createReport(any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `conversation report when sender disagrees with partner asks for explicit message selection`() {
        val context = composeRule.activity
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

        composeRule.onNodeWithContentDescription("More").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.chat_report_conversation)).performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.chat_report_select_message)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.thread_mod_why_are_you_reporting_this)).assertDoesNotExist()
        coVerify(exactly = 0) {
            moderationRepository.createReport(any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `reporting empty conversation shows snackbar instead of opening wizard or AfterReportDialog`() {
        val context = composeRule.activity
        mountScreen(
            members = listOf(BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null)),
            messages = emptyList(),
        )

        composeRule.onNodeWithContentDescription("More").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.chat_report_conversation)).performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.chat_report_no_target)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.thread_mod_why_are_you_reporting_this)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.chat_report_submitted)).assertDoesNotExist()
    }

    @Test
    fun `uiState error is surfaced in snackbar and cleared`() {
        coEvery { profileRepository.blockUser("did:plc:other") } returns
            Result.failure(RuntimeException("Block failed"))

        val vm =
            mountScreen(
                members =
                    listOf(
                        BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
                        BlueskyProfile("did:plc:other", "other.bsky.social", "Other", null),
                    ),
            )

        vm.blockAndReject()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Failed to block user").assertIsDisplayed()
    }
}
