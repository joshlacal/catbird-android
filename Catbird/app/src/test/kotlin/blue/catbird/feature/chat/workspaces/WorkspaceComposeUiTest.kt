package blue.catbird.feature.chat.workspaces

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.feature.chat.ConversationInboxContent
import blue.catbird.feature.chat.ConversationListUiState
import blue.catbird.feature.chat.WorkspaceAdaptiveLayoutShell
import blue.catbird.mls.CategoryRecordDto
import blue.catbird.mls.ChannelHistoryPolicy
import blue.catbird.mls.ChannelPostPolicy
import blue.catbird.mls.ChannelRecordDto
import blue.catbird.mls.JoinedGroupWithoutChannels
import blue.catbird.mls.MemberRole
import blue.catbird.mls.WorkspaceBindingStatus
import blue.catbird.mls.WorkspaceConfigDto
import blue.catbird.mls.WorkspaceDriftReport
import blue.catbird.mls.WorkspaceRoleUpdate
import blue.catbird.mls.WorkspaceSummary
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WorkspaceComposeUiTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleChannel(
        rkey: String,
        conversationId: String,
        name: String,
        topic: String,
        order: Long,
        postPolicy: ChannelPostPolicy = ChannelPostPolicy.ALL_MEMBERS,
    ): ChannelRecordDto =
        ChannelRecordDto(
            rkey = rkey,
            spaceUri = "at:space/did:plc:catbirdteam000000000001/blue.catbird.chat.channels/default",
            channelMode = "mls",
            conversationId = conversationId,
            sequencerDid = "did:web:chat.catbird.blue",
            categoryRkey = "cat-core",
            name = name,
            topic = topic,
            order = order,
            historyPolicy = ChannelHistoryPolicy.SHARED,
            rollingDays = null,
            postPolicy = postPolicy,
            inviteLinkId = null,
            inviteSecret = null,
            inviteMode = null,
            archived = false,
            createdAt = "2026-12-28T00:00:00Z",
            bindingStatus = WorkspaceBindingStatus.Verified,
        )

    private fun sampleWorkspace(): WorkspaceSummary =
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
            categories = listOf(CategoryRecordDto("cat-core", "Core", 100L, false, "2026-12-28T00:00:00Z")),
            channels =
                listOf(
                    sampleChannel("ch-general", "convo-general", "general", "Daily team coordination", 100L),
                    sampleChannel(
                        rkey = "ch-announcements",
                        conversationId = "convo-announcements",
                        name = "announcements",
                        topic = "Release updates",
                        order = 200L,
                        postPolicy = ChannelPostPolicy.ADMINS_ONLY,
                    ),
                ),
        )

    /**
     * Pinned UI verification (Review Focus #5, `ctl #2`):
     * Phone Option A hides the left Workspace Rail on fresh sign-in and exposes the compact
     * top-bar Workspaces opt-in button.
     */
    @Test
    fun testFreshSigninZeroWorkspaceNetworkAndHiddenRail() {
        var optInTapped = false
        composeTestRule.setContent {
            CatbirdTheme(
                dynamicColor = false,
                accessibilityPreferences = AccessibilityPreferences(reduceMotion = true),
            ) {
                val state = WorkspaceUiState(isOptedIn = false, workspaces = emptyList())
                WorkspaceAdaptiveLayoutShell(
                    workspaceState = state,
                    isExpandedWidth = false,
                    dmUnreadCount = 0,
                    onSelectDirectMessages = {},
                    onSelectWorkspace = {},
                    onAddWorkspaceClick = {},
                    listContent = {
                        ConversationInboxContent(
                            uiState = ConversationListUiState(isLoading = false),
                            onNewConversation = {},
                            onRequestsClick = {},
                            onRefresh = {},
                            onOpen = {},
                            onLongPress = {},
                            showWorkspacesOptInAction = !state.shouldShowWorkspaceRail,
                            onOpenWorkspaces = { optInTapped = true },
                        )
                    },
                    detailContent = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("workspace_rail").assertDoesNotExist()
        composeTestRule.onNodeWithTag("workspaces_opt_in_button").assertIsDisplayed().performClick()
        assertTrue("Top-bar Workspaces opt-in button must trigger 1-tap opt-in", optInTapped)
    }

    @Test
    fun phoneOptionARevealsWorkspaceRailAndThreeColumnOnTablet() {
        val workspace = sampleWorkspace()
        val state =
            WorkspaceUiState(
                isOptedIn = true,
                workspaces = listOf(workspace),
                selectedDestination = WorkspaceDestination.Workspace(workspace.groupDid),
            )

        composeTestRule.setContent {
            CatbirdTheme(
                dynamicColor = false,
                accessibilityPreferences = AccessibilityPreferences(reduceMotion = true),
            ) {
                WorkspaceAdaptiveLayoutShell(
                    workspaceState = state,
                    isExpandedWidth = true,
                    dmUnreadCount = 2,
                    onSelectDirectMessages = {},
                    onSelectWorkspace = {},
                    onAddWorkspaceClick = {},
                    listContent = {
                        WorkspaceChannelListScreen(
                            workspace = workspace,
                            unenabledGroup = null,
                            sessionState = state.sessionState,
                            collapsedCategoryRkeys = emptySet(),
                            unreadCountByConversationId = emptyMap(),
                            joinedConversationIds = setOf("convo-general", "convo-announcements"),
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
                    detailContent = {
                        Text(text = "Detail transcript")
                    },
                )
            }
        }

        composeTestRule.onNodeWithTag("workspace_three_column_layout").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_rail").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_rail_dms").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_rail_add_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_channel_row_ch-general").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_channel_row_ch-announcements").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_detail_column").assertIsDisplayed()
    }

    @Test
    fun createJoinSheetShowsAdminEnableAndMemberAskAdminNotice() {
        val adminGroup =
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
            )
        val memberGroup =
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
            )
        var enabledGroupDid: String? = null

        composeTestRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                CreateJoinWorkspaceSheetContent(
                    activeTab = CreateJoinWorkspaceTab.YOUR_GROUPS,
                    joinedGroupsWithoutChannels = listOf(adminGroup, memberGroup),
                    isCreatingWorkspace = false,
                    isDiscoveringExternalGroups = false,
                    enablingChannelsGroupDid = null,
                    isJoiningWorkspace = false,
                    errorMessage = null,
                    onSelectTab = {},
                    onCreateWorkspace = {},
                    onEnableChannelsForGroup = { enabledGroupDid = it.groupDid },
                    onRefreshExternalGroups = {},
                    onJoinWorkspace = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("enable_channels_button_${adminGroup.groupDid}").assertIsDisplayed().performClick()
        assertTrue(enabledGroupDid == adminGroup.groupDid)
        composeTestRule.onNodeWithTag("ask_admin_notice_${memberGroup.groupDid}").assertIsDisplayed()
        composeTestRule.onNodeWithText("Ask an admin to enable channels").assertIsDisplayed()
    }

    @Test
    fun createJoinSheet_asksForAccessBeforeShowingTheForms() {
        var allowed = 0
        composeTestRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                CreateJoinWorkspaceSheetContent(
                    activeTab = CreateJoinWorkspaceTab.CREATE,
                    joinedGroupsWithoutChannels = emptyList(),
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
                    needsPermissions = true,
                    onAllowAccess = { allowed++ },
                )
            }
        }

        composeTestRule.onNodeWithTag("workspace_sheet_tab_create").assertDoesNotExist()
        composeTestRule.onNodeWithTag("workspace_allow_access_button").assertIsDisplayed().performClick()
        assertTrue(allowed == 1)
    }

    private fun sampleChannelContextWithDrift(): ChannelTranscriptContext =
        ChannelTranscriptContext(
            conversationId = "convo-announcements",
            workspaceGroupDid = "did:plc:team00000000000000000001",
            workspaceHandle = "team.groups.catbird.blue",
            workspaceDisplayName = "Team",
            hostOrigin = "https://groups.catbird.blue",
            hostDid = "did:web:groups.catbird.blue",
            channelName = "announcements",
            channelTopic = "Release updates",
            channelSpaceUri = "at:space/did:plc:team00000000000000000001/blue.catbird.chat.channels/default",
            channelRkey = "ch-announcements",
            postPolicy = ChannelPostPolicy.ADMINS_ONLY,
            viewerMlsRole = MemberRole.ADMIN,
            bindingStatus = WorkspaceBindingStatus.HostUnreachable("offline"),
            driftReport =
                WorkspaceDriftReport(
                    groupDid = "did:plc:team00000000000000000001",
                    conversationId = "convo-announcements",
                    channelSpaceUri = "at:space/did:plc:team00000000000000000001/blue.catbird.chat.channels/default",
                    channelRkey = "ch-announcements",
                    bindingStatus = WorkspaceBindingStatus.Verified,
                    membersToRemove = listOf("did:plc:ejected0000000000000001"),
                    roleUpdates = emptyList(),
                    inviteLinkRotationNeeded = true,
                    affectedUnjoinedChannels = listOf("convo-eng"),
                ),
        )

    @Test
    fun driftSummarySelectsRoleAndChannelPluralsIndependently() {
        val report =
            checkNotNull(sampleChannelContextWithDrift().driftReport).copy(
                membersToRemove = emptyList(),
                roleUpdates = listOf(WorkspaceRoleUpdate("did:plc:moderator", MemberRole.MEMBER, MemberRole.ADMIN)),
                affectedUnjoinedChannels = listOf("convo-eng", "convo-design"),
            )

        composeTestRule.setContent { Text(report.driftSummary()) }

        composeTestRule.onNodeWithText("0 removed · 1 role change · 2 extra channels to rotate").assertIsDisplayed()
    }

    @Test
    fun localBlockCollapseTogglesRevealAndChannelBannersRender() {
        var reconciled = false
        val channelCtx = sampleChannelContextWithDrift()

        composeTestRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                var revealed by remember { mutableStateOf(false) }
                Column {
                    ChannelHeaderBadgesRow(context = channelCtx)
                    ChannelTranscriptBanners(
                        context = channelCtx,
                        onRetryHostSync = {},
                        onReconcileDrift = { reconciled = true },
                    )
                    CollapsedBlockedChannelMessageRow(
                        messageId = "msg-1",
                        isRevealed = revealed,
                        onToggleReveal = { revealed = !revealed },
                    ) {
                        Text(text = "Hidden message body")
                    }
                    ReadOnlyChannelComposerNotice(context = channelCtx.copy(viewerMlsRole = MemberRole.MEMBER))
                }
            }
        }

        composeTestRule.onNodeWithTag("channel_post_policy_badge").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_host_unreachable_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_roster_drift_banner").assertIsDisplayed()
        composeTestRule.onNodeWithText("1 removed · 0 role changes · 1 extra channel to rotate").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_roster_drift_sync_cta").performClick()
        assertTrue(reconciled)

        composeTestRule.onNodeWithText("Hidden message body").assertDoesNotExist()
        composeTestRule.onNodeWithText("Show hidden message").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Hidden message body").assertIsDisplayed()
        composeTestRule.onNodeWithText("Hide message").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_readonly_composer_notice").assertIsDisplayed()
    }

    @Test
    fun groupSessionWithoutSignedInMemberShowsSignInPrompt() {
        var signInMemberDid: String? = null
        val session =
            WorkspaceSessionState.ActingAsGroupMemberSignInRequired(
                groupDid = "did:plc:atgrp0000000000000000001",
                groupHandle = "@team.groups.catbird.blue",
                memberDid = "did:plc:alice0000000000000000001",
                memberHandle = "@alice.bsky.social",
            )

        composeTestRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                WorkspaceChannelListScreen(
                    workspace = null,
                    unenabledGroup = null,
                    sessionState = session,
                    collapsedCategoryRkeys = emptySet(),
                    unreadCountByConversationId = emptyMap(),
                    joinedConversationIds = emptySet(),
                    selectedConversationId = null,
                    hostErrorMessage = null,
                    isRefreshing = false,
                    isEnablingChannels = false,
                    onRefresh = {},
                    onToggleCategory = {},
                    onChannelClick = { _, _ -> },
                    onOpenSettings = {},
                    onEnableChannelsForGroup = {},
                    onSignInApprovingMember = { signInMemberDid = it },
                )
            }
        }

        composeTestRule.onNodeWithTag("approving_member_signin_prompt").assertIsDisplayed()
        composeTestRule.onNodeWithTag("approving_member_signin_cta").assertIsDisplayed().performClick()
        assertTrue(signInMemberDid == "did:plc:alice0000000000000000001")
    }
}
