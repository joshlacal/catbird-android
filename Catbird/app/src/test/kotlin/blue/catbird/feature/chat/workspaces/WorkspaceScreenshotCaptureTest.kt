package blue.catbird.feature.chat.workspaces

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.MessageDraftStore
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.feature.chat.ConversationDetailScreen
import blue.catbird.feature.chat.ConversationDetailViewModel
import blue.catbird.feature.chat.WorkspaceAdaptiveLayoutShell
import blue.catbird.mls.CategoryRecordDto
import blue.catbird.mls.ChannelHistoryPolicy
import blue.catbird.mls.ChannelNotificationMode
import blue.catbird.mls.ChannelPostPolicy
import blue.catbird.mls.ChannelRecordDto
import blue.catbird.mls.ChannelRosterLeaf
import blue.catbird.mls.ChannelRosterParticipant
import blue.catbird.mls.ChannelVerificationProgress
import blue.catbird.mls.JoinedGroupWithoutChannels
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MemberRole
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.WorkspaceBindingStatus
import blue.catbird.mls.WorkspaceConfigDto
import blue.catbird.mls.WorkspaceDriftReport
import blue.catbird.mls.WorkspaceSummary
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.CatbirdTheme
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class WorkspaceScreenshotCaptureTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun maybeSaveScreenshot(
        name: String,
        darkTheme: Boolean,
    ) {
        val fileName = if (darkTheme) "$name-dark.png" else "$name.png"
        val dirPath = System.getenv("CATBIRD_WORKSPACE_SCREENSHOTS_DIR")?.takeIf { it.isNotBlank() } ?: return
        val dir = File(dirPath).apply { mkdirs() }
        val bitmap = composeTestRule.onRoot().captureToImage().asAndroidBitmap()
        FileOutputStream(File(dir, fileName)).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    private fun sampleChannel(
        rkey: String,
        convoId: String,
        categoryRkey: String,
        name: String,
        topic: String,
        order: Long,
        postPolicy: ChannelPostPolicy = ChannelPostPolicy.ALL_MEMBERS,
        privateSpace: Boolean = false,
        inviteLinkId: String? = null,
    ): ChannelRecordDto =
        ChannelRecordDto(
            rkey = rkey,
            spaceUri =
                if (privateSpace) {
                    "at:space/did:plc:catbirdteam000000000001/blue.catbird.chat.channels/mods-private"
                } else {
                    "at:space/did:plc:catbirdteam000000000001/blue.catbird.chat.channels/default"
                },
            channelMode = "mls",
            conversationId = convoId,
            sequencerDid = "did:web:chat.catbird.blue",
            categoryRkey = categoryRkey,
            name = name,
            topic = topic,
            order = order,
            historyPolicy = ChannelHistoryPolicy.SHARED,
            rollingDays = null,
            postPolicy = postPolicy,
            inviteLinkId = inviteLinkId,
            inviteSecret = inviteLinkId?.let { "secret-hex" },
            inviteMode = if (privateSpace) "approvalRequired" else null,
            archived = false,
            createdAt = "2026-12-28T00:00:00Z",
            bindingStatus = WorkspaceBindingStatus.Verified,
        )

    private fun samplePrimaryWorkspace(): WorkspaceSummary =
        WorkspaceSummary(
            groupDid = "did:plc:catbirdteam000000000001",
            handle = "design.groups.catbird.blue",
            displayName = "Catbird Design",
            description = "Design & Engineering",
            hostOrigin = "https://groups.catbird.blue",
            hostDid = "did:web:groups.catbird.blue",
            memberCount = 42uL,
            viewerRoles = listOf("admin"),
            viewerMlsRole = MemberRole.ADMIN,
            config =
                WorkspaceConfigDto(
                    defaultSequencerDid = "did:web:chat.catbird.blue",
                    archiveIndexerDid = null,
                    defaultChannelSpace = "at:space/did:plc:catbirdteam000000000001/blue.catbird.chat.channels/default",
                    defaultChannelId = "convo-general",
                    defaultHistoryVisibility = "shared",
                    createdAt = "2026-12-28T00:00:00Z",
                ),
            categories =
                listOf(
                    CategoryRecordDto("cat-core", "Core", 100L, false, "2026-12-28T00:00:00Z"),
                    CategoryRecordDto("cat-staff", "Stewards", 200L, false, "2026-12-28T00:00:00Z"),
                ),
            channels =
                listOf(
                    sampleChannel("ch-general", "convo-general", "cat-core", "general", "Daily team coordination", 100L),
                    sampleChannel(
                        rkey = "ch-announcements",
                        convoId = "convo-announcements",
                        categoryRkey = "cat-core",
                        name = "announcements",
                        topic = "Release updates & policy notices",
                        order = 200L,
                        postPolicy = ChannelPostPolicy.ADMINS_ONLY,
                    ),
                    sampleChannel(
                        rkey = "ch-crit",
                        convoId = "convo-crit",
                        categoryRkey = "cat-core",
                        name = "design-crit",
                        topic = "Weekly UI reviews",
                        order = 300L,
                        inviteLinkId = "link-crit",
                    ),
                    sampleChannel(
                        rkey = "ch-mods",
                        convoId = "convo-mods",
                        categoryRkey = "cat-staff",
                        name = "mods",
                        topic = "Role-gated moderation",
                        order = 100L,
                        postPolicy = ChannelPostPolicy.MODERATORS_AND_ADMINS,
                        privateSpace = true,
                    ),
                ),
        )

    private fun sampleByoWorkspace(baseConfig: WorkspaceConfigDto): WorkspaceSummary =
        WorkspaceSummary(
            groupDid = "did:plc:tidderphoto000000000002",
            handle = "photos.groups.tidder.online",
            displayName = "ATProto Photography",
            description = null,
            hostOrigin = "https://groups.tidder.online",
            hostDid = "did:web:groups.tidder.online",
            memberCount = 128uL,
            viewerRoles = listOf("member"),
            viewerMlsRole = MemberRole.MEMBER,
            config = baseConfig.copy(defaultChannelId = "convo-byo-1"),
            categories = emptyList(),
            channels = listOf(sampleChannel("ch-byo", "convo-byo-1", "cat-core", "showcase", "Daily shots", 100L)),
        )

    private fun sampleChannelContext(): ChannelTranscriptContext =
        ChannelTranscriptContext(
            conversationId = "convo-announcements",
            workspaceGroupDid = "did:plc:catbirdteam000000000001",
            workspaceHandle = "design.groups.catbird.blue",
            workspaceDisplayName = "Catbird Design",
            hostOrigin = "https://groups.tidder.online",
            hostDid = "did:web:groups.tidder.online",
            channelName = "announcements",
            channelTopic = "Release updates & policy notices",
            channelSpaceUri = "at:space/did:plc:catbirdteam000000000001/blue.catbird.chat.channels/default",
            channelRkey = "ch-announcements",
            postPolicy = ChannelPostPolicy.ADMINS_ONLY,
            viewerMlsRole = MemberRole.ADMIN,
            bindingStatus = WorkspaceBindingStatus.HostUnreachable("Host offline"),
            driftReport =
                WorkspaceDriftReport(
                    groupDid = "did:plc:catbirdteam000000000001",
                    conversationId = "convo-announcements",
                    channelSpaceUri = "at:space/did:plc:catbirdteam000000000001/blue.catbird.chat.channels/default",
                    channelRkey = "ch-announcements",
                    bindingStatus = WorkspaceBindingStatus.Verified,
                    membersToRemove = listOf("did:plc:ejected0000000000000001"),
                    roleUpdates = emptyList(),
                    inviteLinkRotationNeeded = true,
                    affectedUnjoinedChannels = listOf("convo-eng"),
                ),
            actingAsGroupHandle = "@design.groups.catbird.blue",
            actingAsMemberHandle = "@alice.bsky.social",
        )

    @Test
    fun capturePhoneWorkspaceRailAndChannels() = renderPhoneWorkspaceRailAndChannels(darkTheme = false)

    @Test
    fun capturePhoneWorkspaceRailAndChannelsDark() = renderPhoneWorkspaceRailAndChannels(darkTheme = true)

    private fun renderPhoneWorkspaceRailAndChannels(darkTheme: Boolean) {
        val primary = samplePrimaryWorkspace()
        val workspaces = listOf(primary, sampleByoWorkspace(primary.config))
        val state =
            WorkspaceUiState(
                isOptedIn = true,
                workspaces = workspaces,
                selectedDestination = WorkspaceDestination.Workspace(workspaces.first().groupDid),
                unreadCountByConversationId = mapOf("convo-announcements" to 2, "convo-byo-1" to 4),
                joinedConversationIds = setOf("convo-general", "convo-announcements", "convo-mods"),
            )
        composeTestRule.setContent {
            ScreenshotTheme(darkTheme) {
                WorkspaceAdaptiveLayoutShell(
                    workspaceState = state,
                    isExpandedWidth = false,
                    dmUnreadCount = 3,
                    onSelectDirectMessages = {},
                    onSelectWorkspace = {},
                    onAddWorkspaceClick = {},
                    listContent = {
                        WorkspaceChannelListScreen(
                            workspace = workspaces.first(),
                            unenabledGroup = null,
                            sessionState = state.sessionState,
                            collapsedCategoryRkeys = emptySet(),
                            unreadCountByConversationId = state.unreadCountByConversationId,
                            joinedConversationIds = state.joinedConversationIds,
                            selectedConversationId = "convo-general",
                            hostErrorMessage = null,
                            isRefreshing = false,
                            isEnablingChannels = false,
                            onRefresh = {},
                            onToggleCategory = {},
                            onChannelClick = { _, _ -> },
                            onOpenSettings = {},
                            onEnableChannelsForGroup = {},
                        )
                    },
                    detailContent = {},
                )
            }
        }
        composeTestRule.onNodeWithTag("workspace_rail").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_channel_list_screen").assertIsDisplayed()
        maybeSaveScreenshot("w1-7-phone-rail-channels", darkTheme)
    }

    @Test
    fun capturePhoneCreateJoinWorkspaceSheet() = renderPhoneCreateJoinWorkspaceSheet(darkTheme = false)

    @Test
    fun capturePhoneCreateJoinWorkspaceSheetDark() = renderPhoneCreateJoinWorkspaceSheet(darkTheme = true)

    private fun renderPhoneCreateJoinWorkspaceSheet(darkTheme: Boolean) {
        val groups =
            listOf(
                JoinedGroupWithoutChannels(
                    groupDid = "did:plc:tidderadmin0000000000001",
                    handle = "photos.groups.tidder.online",
                    displayName = "ATProto Photography",
                    description = null,
                    hostOrigin = "https://groups.tidder.online",
                    hostDid = "did:web:groups.tidder.online",
                    memberCount = 86uL,
                    viewerRoles = listOf("admin"),
                    viewerIsAdmin = true,
                ),
                JoinedGroupWithoutChannels(
                    groupDid = "did:plc:drivemember0000000000002",
                    handle = "docs.groups.atprotodrive.app",
                    displayName = "Team Drive Docs",
                    description = null,
                    hostOrigin = "https://groups.atprotodrive.app",
                    hostDid = "did:web:groups.atprotodrive.app",
                    memberCount = 19uL,
                    viewerRoles = listOf("member"),
                    viewerIsAdmin = false,
                ),
            )
        composeTestRule.setContent {
            ScreenshotTheme(darkTheme) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxSize()) {
                    CreateJoinWorkspaceSheetContent(
                        activeTab = CreateJoinWorkspaceTab.YOUR_GROUPS,
                        joinedGroupsWithoutChannels = groups,
                        isCreatingWorkspace = false,
                        isDiscoveringExternalGroups = false,
                        enablingChannelsGroupDid = null,
                        isJoiningWorkspace = false,
                        errorMessage = null,
                        onSelectTab = {},
                        onCreateWorkspace = {},
                        onEnableChannelsForGroup = {},
                        onRefreshExternalGroups = {},
                        onJoinWorkspace = {},
                        modifier = Modifier.padding(top = 24.dp),
                    )
                }
            }
        }
        composeTestRule.onNodeWithTag("create_join_workspace_sheet").assertIsDisplayed()
        maybeSaveScreenshot("w1-7-phone-create-join-sheet", darkTheme)
    }

    @Test
    fun capturePhoneChannelTranscriptBannersAndBlockedMessage() = renderPhoneChannelTranscriptBannersAndBlockedMessage(darkTheme = false)

    @Test
    fun capturePhoneChannelTranscriptBannersAndBlockedMessageDark() = renderPhoneChannelTranscriptBannersAndBlockedMessage(darkTheme = true)

    private fun renderPhoneChannelTranscriptBannersAndBlockedMessage(darkTheme: Boolean) {
        val ctx = sampleChannelContext()
        composeTestRule.setContent {
            ScreenshotTheme(darkTheme) {
                ChannelTranscriptPreviewSurface(ctx = ctx, messageId = "msg-blocked-1")
            }
        }
        composeTestRule.onNodeWithTag("channel_roster_drift_banner").assertIsDisplayed()
        maybeSaveScreenshot("w1-7-phone-channel-transcript-banners", darkTheme)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w1024dp-h768dp-xhdpi")
    fun captureTabletThreeColumnWorkspaceLayout() = renderTabletThreeColumnWorkspaceLayout(darkTheme = false)

    @Test
    @Config(sdk = [35], qualifiers = "w1024dp-h768dp-xhdpi")
    fun captureTabletThreeColumnWorkspaceLayoutDark() = renderTabletThreeColumnWorkspaceLayout(darkTheme = true)

    private fun renderTabletThreeColumnWorkspaceLayout(darkTheme: Boolean) {
        val primary = samplePrimaryWorkspace()
        val workspaces = listOf(primary, sampleByoWorkspace(primary.config))
        val state =
            WorkspaceUiState(
                isOptedIn = true,
                workspaces = workspaces,
                selectedDestination = WorkspaceDestination.Workspace(workspaces.first().groupDid),
                unreadCountByConversationId = mapOf("convo-announcements" to 2, "convo-byo-1" to 4),
                joinedConversationIds = setOf("convo-general", "convo-announcements", "convo-mods"),
            )
        val ctx = sampleChannelContext()
        composeTestRule.setContent {
            ScreenshotTheme(darkTheme) {
                WorkspaceAdaptiveLayoutShell(
                    workspaceState = state,
                    isExpandedWidth = true,
                    dmUnreadCount = 3,
                    onSelectDirectMessages = {},
                    onSelectWorkspace = {},
                    onAddWorkspaceClick = {},
                    listContent = {
                        WorkspaceChannelListScreen(
                            workspace = workspaces.first(),
                            unenabledGroup = null,
                            sessionState = state.sessionState,
                            collapsedCategoryRkeys = emptySet(),
                            unreadCountByConversationId = state.unreadCountByConversationId,
                            joinedConversationIds = state.joinedConversationIds,
                            selectedConversationId = "convo-announcements",
                            hostErrorMessage = null,
                            isRefreshing = false,
                            isEnablingChannels = false,
                            onRefresh = {},
                            onToggleCategory = {},
                            onChannelClick = { _, _ -> },
                            onOpenSettings = {},
                            onEnableChannelsForGroup = {},
                        )
                    },
                    detailContent = { ChannelTranscriptPreviewSurface(ctx = ctx, messageId = "msg-tablet-1") },
                )
            }
        }
        composeTestRule.onNodeWithTag("workspace_three_column_layout").assertIsDisplayed()
        maybeSaveScreenshot("w1-7-tablet-three-column", darkTheme)
    }

    private val channelScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val maya = "did:plc:maya00000000000000000001"
    private val theo = "did:plc:theo00000000000000000002"

    @After
    fun cancelChannelScope() = channelScope.cancel()

    private fun sampleChannelMessages(): List<MessageEntity> =
        listOf(
            maya to "Morning! The new channel list is up for review.",
            theo to "Looks great. Can we move the unread badge a little closer to the name?",
            maya to "Good idea, I'll try that before lunch.",
            "did:plc:me" to "Works for me. I'll check it on a tablet too.",
            theo to "Thanks both. Crit is at 2, bring anything you want feedback on.",
        ).mapIndexed { i, (sender, text) ->
            MessageEntity(
                messageID = "m$i",
                currentUserDID = "did:plc:me",
                conversationID = "convo-general",
                senderDID = sender,
                plaintext = text,
                sentAt = Date(1_798_722_000_000L + i * 240_000L),
                epoch = 1L,
                sequenceNumber = i + 1L,
            )
        }.reversed()

    private fun sampleChannelViewModel(): ConversationDetailViewModel {
        val mlsSdkManager: MlsSdkManager = mockk(relaxed = true)
        every { mlsSdkManager.observeConversation(any()) } returns emptyFlow()
        every { mlsSdkManager.observeReactions(any()) } returns emptyFlow()
        every { mlsSdkManager.getConversationSnapshot(any()) } returns null
        every { mlsSdkManager.observeMessages(any()) } returns flowOf(sampleChannelMessages())
        val sessionManager: SessionManager = mockk(relaxed = true)
        every { sessionManager.getSession() } returns mockk(relaxed = true) { every { did } returns "did:plc:me" }
        return ConversationDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-general")),
            mlsSdkManager = mlsSdkManager,
            sessionManager = sessionManager,
            messageProcessor = mockk<MLSMessageProcessor>(relaxed = true),
            mlsClient = mockk<MLSClient>(relaxed = true),
            mlsImageSender = mockk<MLSImageSender>(relaxed = true),
            mlsImageCache = mockk<MLSImageCache>(relaxed = true),
            blockCoordinator = mockk<MLSBlockCoordinator>(relaxed = true),
            moderationRepository = mockk<ModerationRepository>(relaxed = true),
            ioDispatcher = Dispatchers.Unconfined,
            applicationScope = channelScope,
            draftStore = MessageDraftStore(),
        )
    }

    private fun sampleGeneralChannelContext(): ChannelTranscriptContext =
        sampleChannelContext().copy(
            conversationId = "convo-general",
            channelName = "general",
            channelTopic = "Daily team coordination",
            channelRkey = "ch-general",
            postPolicy = ChannelPostPolicy.ALL_MEMBERS,
            viewerMlsRole = MemberRole.MEMBER,
            bindingStatus = WorkspaceBindingStatus.Verified,
            driftReport = null,
            actingAsGroupHandle = null,
            actingAsMemberHandle = null,
            memberNames =
                mapOf(
                    maya to ChannelMemberName("Maya Lindqvist", "maya.bsky.social"),
                    theo to ChannelMemberName("Theo Park", "theo.bsky.social"),
                ),
        )

    @Test
    fun capturePhoneChannelWithMessages() = renderPhoneChannelWithMessages(darkTheme = false)

    @Test
    fun capturePhoneChannelWithMessagesDark() = renderPhoneChannelWithMessages(darkTheme = true)

    private fun renderPhoneChannelWithMessages(darkTheme: Boolean) {
        val viewModel = sampleChannelViewModel()
        val ctx = sampleGeneralChannelContext()
        val shownSenders = mutableSetOf<String>()
        composeTestRule.setContent {
            ScreenshotTheme(darkTheme) {
                ConversationDetailScreen(
                    conversationId = "convo-general",
                    onBack = {},
                    channelContext = ctx,
                    onOpenChannelMembers = {},
                    onChannelSendersShown = { shownSenders += it },
                    viewModel = viewModel,
                )
            }
        }
        composeTestRule.waitForIdle()
        maybeSaveScreenshot("w1-7-phone-channel-messages", darkTheme)
        composeTestRule.onAllNodesWithText("Maya Lindqvist", substring = true).onFirst().assertIsDisplayed()
        composeTestRule.onAllNodesWithText("did:plc:", substring = true).assertCountEquals(0)
        assertTrue(shownSenders.containsAll(listOf(maya, theo)))
        val dayLabel = composeTestRule.onNodeWithTag("chat_day_separator").getUnclippedBoundsInRoot()
        val firstMessage =
            composeTestRule
                .onAllNodesWithText("Morning! The new channel list", substring = true)
                .onFirst()
                .getUnclippedBoundsInRoot()
        assertTrue("The day label belongs above the day's first message", dayLabel.bottom <= firstMessage.top)
    }

    private val drawerMemberNames =
        mapOf(
            "did:plc:alice0000000000000000001" to ChannelMemberName("Alice Moreno", "alice.bsky.social"),
            "did:plc:bob000000000000000000002" to ChannelMemberName("Bob Tran", "bob.bsky.social"),
            "did:plc:carol0000000000000000003" to ChannelMemberName("Carol Osei", "carol.bsky.social"),
        )

    @Test
    fun capturePhoneChannelMemberDrawerAndScalingUi() = renderPhoneChannelMemberDrawerAndScalingUi(darkTheme = false)

    @Test
    fun capturePhoneChannelMemberDrawerAndScalingUiDark() = renderPhoneChannelMemberDrawerAndScalingUi(darkTheme = true)

    private fun renderPhoneChannelMemberDrawerAndScalingUi(darkTheme: Boolean) {
        val rosterState =
            ChannelMemberDrawerState(
                conversationId = "convo-engineering",
                rosterVersion = 14L,
                memberCount = 420,
                leafCount = 612,
                participants =
                    listOf(
                        ChannelRosterParticipant("did:plc:alice0000000000000000001", "admin", "active", 2u, null, null, null),
                        ChannelRosterParticipant("did:plc:bob000000000000000000002", "moderator", "active", 2u, null, null, null),
                        ChannelRosterParticipant("did:plc:carol0000000000000000003", "member", "active", 1u, null, null, null),
                    ),
                leaves =
                    listOf(
                        ChannelRosterLeaf("did:plc:alice0000000000000000001", "dev-1", "member", "k1", "active", false),
                        ChannelRosterLeaf("did:plc:bob000000000000000000002", "dev-old", "member", "k2", "dormant", true),
                    ),
                nextCursor = "cursor-page-2",
            )
        val progress =
            ChannelVerificationProgress(
                conversationId = "convo-engineering",
                totalLeaves = 612u,
                verifiedLeaves = 480u,
                pendingLeaves = 132u,
                failedLeaves = 0u,
                fullyVerified = false,
                quarantinedLeafIdentities = emptyList(),
            )
        composeTestRule.setContent {
            ScreenshotTheme(darkTheme) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxSize()) {
                    ChannelMemberDrawerContent(
                        channelName = "engineering",
                        canManageRoster = true,
                        rosterState = rosterState,
                        d1Progress = progress,
                        d1QuarantinedEntries = emptyList(),
                        isAdvancingD1 = false,
                        notificationMode = ChannelNotificationMode.MENTIONS,
                        isUpdatingNotificationMode = false,
                        onRefreshRoster = {},
                        onLoadMoreRoster = {},
                        onAdvanceD1Verification = {},
                        onSelectNotificationMode = {},
                        onCleanupDormantLeaves = {},
                        memberNames = drawerMemberNames,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
            }
        }
        composeTestRule.onNodeWithTag("channel_member_drawer").assertIsDisplayed()
        maybeSaveScreenshot("w2-4-phone-channel-member-drawer", darkTheme)
    }
}

@Composable
private fun ScreenshotTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit,
) {
    CatbirdTheme(
        darkTheme = darkTheme,
        dynamicColor = false,
        accessibilityPreferences = AccessibilityPreferences(reduceMotion = true),
        content = content,
    )
}

@Composable
private fun ChannelTranscriptPreviewSurface(
    ctx: ChannelTranscriptContext,
    messageId: String,
) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = "#announcements", style = MaterialTheme.typography.headlineSmall)
            ChannelHeaderBadgesRow(context = ctx)
            ChannelTranscriptBanners(
                context = ctx,
                onRetryHostSync = {},
                onReconcileDrift = {},
            )
            CollapsedBlockedChannelMessageRow(
                messageId = messageId,
                isRevealed = false,
                onToggleReveal = {},
            ) {
                Text(text = "Hidden message body")
            }
            ReadOnlyChannelComposerNotice(context = ctx.copy(viewerMlsRole = MemberRole.MEMBER))
        }
    }
}
