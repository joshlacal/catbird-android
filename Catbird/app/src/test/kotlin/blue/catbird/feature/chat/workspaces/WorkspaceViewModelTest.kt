package blue.catbird.feature.chat.workspaces

import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.mls.CategoryRecordDto
import blue.catbird.mls.ChannelHistoryPolicy
import blue.catbird.mls.ChannelPostPolicy
import blue.catbird.mls.ChannelReconciliationOutcome
import blue.catbird.mls.ChannelRecordDto
import blue.catbird.mls.CreateWorkspaceInput
import blue.catbird.mls.EnableChannelsInput
import blue.catbird.mls.JoinedGroupWithoutChannels
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MemberRole
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.MlsWorkspaceBridge
import blue.catbird.mls.WorkspaceBindingStatus
import blue.catbird.mls.WorkspaceConfigDto
import blue.catbird.mls.WorkspaceDiscoveryResult
import blue.catbird.mls.WorkspaceDriftReport
import blue.catbird.mls.WorkspaceSummary
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WorkspaceViewModelTest {
    private val testDispatcher = StandardTestDispatcher()

    private val mlsClient = mockk<MLSClient>(relaxed = true)
    private val mlsSdkManager = mockk<MlsSdkManager>(relaxed = true)
    private val sessionManager = mockk<SessionManager>(relaxed = true)
    private val settingsRepository = mockk<SettingsRepository>(relaxed = true)

    private val workspacesOptedInFlow = MutableStateFlow(false)
    private val workspacesFlow = MutableStateFlow<List<WorkspaceSummary>>(emptyList())
    private val externalGroupsFlow = MutableStateFlow<List<JoinedGroupWithoutChannels>>(emptyList())
    private val conversationsFlow = MutableStateFlow<List<ConversationEntity>>(emptyList())
    private val od1cEnforcementFlow = MutableStateFlow(false)
    private val channelAuthOutageFlow = MutableStateFlow<Map<String, blue.catbird.mls.ChannelAuthOutageState>>(emptyMap())

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        workspacesOptedInFlow.value = false
        workspacesFlow.value = emptyList()
        externalGroupsFlow.value = emptyList()
        conversationsFlow.value = emptyList()
        od1cEnforcementFlow.value = false
        channelAuthOutageFlow.value = emptyMap()

        every { settingsRepository.workspacesOptedIn } answers { workspacesOptedInFlow.value }
        every { settingsRepository.workspacesOptedIn = any() } answers {
            workspacesOptedInFlow.value = firstArg()
        }
        every { settingsRepository.observeWorkspacesOptedIn() } returns workspacesOptedInFlow

        every { mlsSdkManager.workspacesFlow } returns workspacesFlow
        every { mlsSdkManager.joinedGroupsWithoutChannelsFlow } returns externalGroupsFlow
        every { mlsSdkManager.conversationsFlow } returns conversationsFlow
        every { mlsSdkManager.od1cEnforcementEnabledFlow } returns od1cEnforcementFlow
        every { mlsSdkManager.channelAuthOutageByConversationFlow } returns channelAuthOutageFlow
        every { mlsSdkManager.currentHomeDsDid() } returns "did:web:chat.catbird.blue"

        every { mlsClient.isInitialized } returns true
        every { sessionManager.getSession() } returns
            SessionData(
                did = "did:plc:alice0000000000000000001",
                email = null,
                handle = "alice.bsky.social",
                gatewaySessionId = "sess-1",
                approvingMemberDid = null,
            )
        every { sessionManager.getAccountsMetadata() } returns emptyMap()
        every { sessionManager.hasStoredAccount(any()) } returns false
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val scopeUpgradeVersion = MutableStateFlow(0L)
    private val authRepository =
        mockk<AuthRepository>(relaxed = true) {
            every { scopeUpgradeVersion } returns this@WorkspaceViewModelTest.scopeUpgradeVersion
            every { lastScopeUpgradeError } returns MutableStateFlow(null)
            coEvery { beginGatewayScopeUpgrade(any()) } returns Result.success("https://api.catbird.blue/auth/upgrade?state=abc")
        }

    private fun createViewModel(authRepository: AuthRepository? = null): WorkspaceViewModel =
        WorkspaceViewModel(
            mlsClient = mlsClient,
            mlsSdkManager = mlsSdkManager,
            sessionManager = sessionManager,
            settingsRepository = settingsRepository,
            ioDispatcher = testDispatcher,
            autoStartObservers = true,
            authRepository = authRepository,
        )

    @Test
    fun `missing permissions wait for a tap and workspaces load once they are granted`() =
        runTest(testDispatcher) {
            workspacesOptedInFlow.value = true
            coEvery { authRepository.fetchGrantedGatewayScopes() } returns MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.toSet()
            val viewModel = createViewModel(authRepository)
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value.needsPermissions)
            assertFalse(viewModel.uiState.value.isLoadingWorkspaces)
            coVerify(exactly = 0) { mlsClient.discoverJoinedGroupsPartitioned() }
            coVerify(exactly = 0) { authRepository.beginGatewayScopeUpgrade(any()) }

            viewModel.requestPermissions()
            advanceUntilIdle()
            coVerify(exactly = 1) { authRepository.beginGatewayScopeUpgrade(WorkspacePermissions.required.toList()) }
            assertEquals("https://api.catbird.blue/auth/upgrade?state=abc", viewModel.uiState.value.permissionPageUrl)
            viewModel.onPermissionPageOpened()
            assertNull(viewModel.uiState.value.permissionPageUrl)

            coEvery { authRepository.fetchGrantedGatewayScopes() } returns WorkspacePermissions.required
            scopeUpgradeVersion.value = 1L
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.needsPermissions)
            coVerify(exactly = 1) { mlsClient.discoverJoinedGroupsPartitioned() }
        }

    @Test
    fun `an unreadable permission answer does not block workspaces`() =
        runTest(testDispatcher) {
            workspacesOptedInFlow.value = true
            coEvery { authRepository.fetchGrantedGatewayScopes() } returns null
            val viewModel = createViewModel(authRepository)
            advanceUntilIdle()

            assertFalse(viewModel.uiState.value.needsPermissions)
            coVerify(exactly = 1) { mlsClient.discoverJoinedGroupsPartitioned() }
        }

    private fun sampleWorkspace(
        groupDid: String = "did:plc:team00000000000000000001",
        handle: String = "team.groups.catbird.blue",
        displayName: String = "Catbird Team",
        viewerRole: MemberRole = MemberRole.ADMIN,
        postPolicy: ChannelPostPolicy = ChannelPostPolicy.ALL_MEMBERS,
        bindingStatus: WorkspaceBindingStatus = WorkspaceBindingStatus.Verified,
    ): WorkspaceSummary =
        WorkspaceSummary(
            groupDid = groupDid,
            handle = handle,
            displayName = displayName,
            description = "Workspace description",
            hostOrigin = "https://groups.catbird.blue",
            hostDid = "did:web:groups.catbird.blue",
            memberCount = 12uL,
            viewerRoles = listOf(if (viewerRole == MemberRole.ADMIN) "admin" else "member"),
            viewerMlsRole = viewerRole,
            config =
                WorkspaceConfigDto(
                    defaultSequencerDid = "did:web:chat.catbird.blue",
                    archiveIndexerDid = null,
                    defaultChannelSpace = "at:space/$groupDid/blue.catbird.chat.channels/default",
                    defaultChannelId = "convo-general",
                    defaultHistoryVisibility = "shared",
                    createdAt = "2026-12-28T00:00:00Z",
                ),
            categories = listOf(CategoryRecordDto("cat-core", "Core", 100L, false, "2026-12-28T00:00:00Z")),
            channels =
                listOf(
                    ChannelRecordDto(
                        rkey = "ch-general",
                        spaceUri = "at:space/$groupDid/blue.catbird.chat.channels/default",
                        channelMode = "mls",
                        conversationId = "convo-general",
                        sequencerDid = "did:web:chat.catbird.blue",
                        categoryRkey = "cat-core",
                        name = "general",
                        topic = "Team chat",
                        order = 100L,
                        historyPolicy = ChannelHistoryPolicy.SHARED,
                        rollingDays = null,
                        postPolicy = postPolicy,
                        inviteLinkId = null,
                        inviteSecret = null,
                        inviteMode = null,
                        archived = false,
                        createdAt = "2026-12-28T00:00:00Z",
                        bindingStatus = bindingStatus,
                    ),
                ),
        )

    /**
     * Pinned Test (Review Focus #5, `ctl #2`):
     * Fresh Bluesky sign-in with 0 workspaces and not opted in keeps the Workspace Rail hidden
     * and makes ZERO `group-host` / Spaces / `mls-ds` workspace calls.
     */
    @Test
    fun testFreshSigninZeroWorkspaceNetworkAndHiddenRail() =
        runTest {
            every { mlsClient.isInitialized } returns false

            val viewModel = createViewModel()
            advanceUntilIdle()

            // Even calling refreshWorkspaces() without opt-in must remain a strict no-op.
            viewModel.refreshWorkspaces(force = false)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse("Rail must stay hidden on fresh sign-in", state.shouldShowWorkspaceRail)
            assertFalse("Workspaces opt-in must default off", state.isOptedIn)
            assertTrue("Workspaces list must remain empty", state.workspaces.isEmpty())
            assertEquals(WorkspaceDestination.DirectMessages, state.selectedDestination)

            coVerify(exactly = 0) { mlsClient.discoverJoinedGroupsPartitioned() }
            coVerify(exactly = 0) { mlsClient.listWorkspaces() }
            coVerify(exactly = 0) { mlsClient.listJoinedGroupsWithoutChannels() }
            coVerify(exactly = 0) { mlsClient.requestWorkspaceAdmission(any()) }
            coVerify(exactly = 0) { mlsClient.createWorkspace(any(), any()) }
        }

    @Test
    fun `optInAndOpenSheet reveals rail persists preference and discovers external groups`() =
        runTest {
            val externalGroup =
                JoinedGroupWithoutChannels(
                    groupDid = "did:plc:tidder000000000000000001",
                    handle = "photos.groups.tidder.online",
                    displayName = "Tidder Photos",
                    description = null,
                    hostOrigin = "https://groups.tidder.online",
                    hostDid = "did:web:groups.tidder.online",
                    memberCount = 50uL,
                    viewerRoles = listOf("admin"),
                    viewerIsAdmin = true,
                )
            coEvery { mlsClient.discoverJoinedGroupsPartitioned() } returns
                WorkspaceDiscoveryResult(
                    workspaces = emptyList(),
                    withoutChannels = listOf(externalGroup),
                )

            val viewModel = createViewModel()
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.shouldShowWorkspaceRail)

            viewModel.optInAndOpenSheet()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertTrue("Rail must reveal immediately after 1-tap opt-in", state.shouldShowWorkspaceRail)
            assertTrue("Create/Join sheet must open on opt-in", state.showCreateJoinSheet)
            assertEquals(1, state.joinedGroupsWithoutChannels.size)
            assertEquals("did:plc:tidder000000000000000001", state.joinedGroupsWithoutChannels.first().groupDid)
            verify { settingsRepository.workspacesOptedIn = true }
            coVerify(exactly = 1) { mlsClient.discoverJoinedGroupsPartitioned() }
        }

    @Test
    fun `enableChannelsForGroup succeeds for admin and refuses non-admin with notice`() =
        runTest {
            val adminGroup =
                JoinedGroupWithoutChannels(
                    groupDid = "did:plc:tidderadmin0000000000001",
                    handle = "mods.groups.tidder.online",
                    displayName = "Tidder Mods",
                    description = null,
                    hostOrigin = "https://groups.tidder.online",
                    hostDid = "did:web:groups.tidder.online",
                    memberCount = 14uL,
                    viewerRoles = listOf("admin"),
                    viewerIsAdmin = true,
                )
            val memberGroup =
                JoinedGroupWithoutChannels(
                    groupDid = "did:plc:drivegroup00000000000002",
                    handle = "docs.groups.atprotodrive.app",
                    displayName = "Team Drive",
                    description = null,
                    hostOrigin = "https://groups.atprotodrive.app",
                    hostDid = "did:web:groups.atprotodrive.app",
                    memberCount = 22uL,
                    viewerRoles = listOf("member"),
                    viewerIsAdmin = false,
                )
            val enabledWorkspace =
                sampleWorkspace(
                    groupDid = adminGroup.groupDid,
                    handle = adminGroup.handle,
                    displayName = adminGroup.displayName,
                )
            coEvery { mlsClient.enableChannelsForGroup(any<EnableChannelsInput>()) } returns enabledWorkspace

            val viewModel = createViewModel()
            advanceUntilIdle()

            // Non-admin must NOT invoke backend and gets an actionable notice.
            viewModel.enableChannelsForGroup(memberGroup)
            advanceUntilIdle()
            coVerify(exactly = 0) { mlsClient.enableChannelsForGroup(any()) }
            val notice = viewModel.uiState.value.snackbarMessage
            assertTrue(notice?.contains("Ask an admin") == true)

            // Admin 1-tap enable transitions group into active workspaces and selects it.
            viewModel.enableChannelsForGroup(adminGroup)
            advanceUntilIdle()
            coVerify(exactly = 1) { mlsClient.enableChannelsForGroup(any()) }
            assertEquals(1, viewModel.uiState.value.workspaces.size)
            assertEquals(WorkspaceDestination.Workspace(adminGroup.groupDid), viewModel.uiState.value.selectedDestination)
        }

    @Test
    fun `createWorkspace uses automatic admission on Catbird host and skips admission on BYO host`() =
        runTest {
            val inputSlot = slot<CreateWorkspaceInput>()
            val admissionSlot = slot<Boolean>()
            val createdCatbird = sampleWorkspace()
            coEvery { mlsClient.createWorkspace(capture(inputSlot), capture(admissionSlot)) } returns createdCatbird

            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.createWorkspace(
                CreateWorkspaceForm(
                    displayName = "Catbird Team",
                    handle = "team.groups.catbird.blue",
                    useCatbirdHost = true,
                ),
            )
            advanceUntilIdle()

            assertEquals(MlsWorkspaceBridge.DEFAULT_GROUP_HOST_ORIGIN, inputSlot.captured.hostOrigin)
            assertEquals(MlsWorkspaceBridge.DEFAULT_GROUP_HOST_DID, inputSlot.captured.hostDid)
            assertTrue("Catbird host must request Option 5A admission JWT", admissionSlot.captured)

            viewModel.createWorkspace(
                CreateWorkspaceForm(
                    displayName = "Self Hosted",
                    handle = "team.groups.example.org",
                    useCatbirdHost = false,
                    customHostOrigin = "https://groups.example.org",
                ),
            )
            advanceUntilIdle()

            assertEquals("https://groups.example.org", inputSlot.captured.hostOrigin)
            assertEquals("did:web:groups.example.org", inputSlot.captured.hostDid)
            assertFalse("BYO host must not request Catbird admission JWT", admissionSlot.captured)
        }

    private fun sampleDriftReport(
        workspace: WorkspaceSummary,
        channel: ChannelRecordDto,
    ): WorkspaceDriftReport =
        WorkspaceDriftReport(
            groupDid = workspace.groupDid,
            conversationId = channel.conversationId,
            channelSpaceUri = channel.spaceUri,
            channelRkey = channel.rkey,
            bindingStatus = WorkspaceBindingStatus.Verified,
            membersToRemove = listOf("did:plc:ejected0000000000000001"),
            roleUpdates = emptyList(),
            inviteLinkRotationNeeded = true,
            affectedUnjoinedChannels = listOf("convo-engineering"),
        )

    private fun sampleReconciliationOutcome(channel: ChannelRecordDto): ChannelReconciliationOutcome =
        ChannelReconciliationOutcome(
            conversationId = channel.conversationId,
            channelSpaceUri = channel.spaceUri,
            channelRkey = channel.rkey,
            removedDids = listOf("did:plc:ejected0000000000000001"),
            updatedRoles = emptyList(),
            rotatedInviteLinkId = "link-rotated",
            updatedChannelSpaceRecord = true,
        )

    @Test
    fun `drift inspection and reconciliation surfaces admin banner and clears on reconcile`() =
        runTest {
            val workspace = sampleWorkspace(viewerRole = MemberRole.ADMIN)
            val channel = workspace.channels.first()
            coEvery {
                mlsClient.inspectWorkspaceChannelDrift(any(), any(), any(), any(), any(), any())
            } returns sampleDriftReport(workspace, channel)
            coEvery {
                mlsClient.reconcileWorkspaceChannel(any(), any(), any(), any(), any(), any())
            } returns sampleReconciliationOutcome(channel)

            workspacesFlow.value = listOf(workspace)
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.inspectChannelDrift(workspace, channel)
            advanceUntilIdle()

            val ctxBefore = viewModel.channelContextFor(channel.conversationId)
            assertNotNull(ctxBefore)
            assertTrue("Admin should see actionable drift banner", ctxBefore!!.hasActionableDrift)
            assertEquals(1, ctxBefore.driftReport?.membersToRemove?.size)
            assertEquals(1, ctxBefore.driftReport?.affectedUnjoinedChannels?.size)

            viewModel.reconcileChannel(workspace, channel)
            advanceUntilIdle()

            val ctxAfter = viewModel.channelContextFor(channel.conversationId)
            assertNotNull(ctxAfter)
            assertFalse("Drift banner should clear after reconciliation", ctxAfter!!.hasActionableDrift)
            assertNull(viewModel.uiState.value.driftReportsByConversationId[channel.conversationId])
        }

    @Test
    fun `group session reveals rail routes to signed-in member or prompts sign-in when member missing`() =
        runTest {
            val groupDid = "did:plc:atgrp0000000000000000001"
            val memberDid = "did:plc:alice0000000000000000001"

            // Case 1: Approving @member NOT signed in on device -> prompt sign-in, zero workspace network calls.
            every { sessionManager.getSession() } returns
                SessionData(
                    did = groupDid,
                    email = null,
                    handle = "team.groups.catbird.blue",
                    gatewaySessionId = "sess-group",
                    approvingMemberDid = memberDid,
                )
            every { sessionManager.hasStoredAccount(memberDid) } returns false

            val unauthVm = createViewModel()
            advanceUntilIdle()

            assertTrue("Rail must reveal for active @group session", unauthVm.uiState.value.shouldShowWorkspaceRail)
            assertTrue(
                unauthVm.uiState.value.sessionState is WorkspaceSessionState.ActingAsGroupMemberSignInRequired,
            )
            assertEquals(WorkspaceDestination.Workspace(groupDid), unauthVm.uiState.value.selectedDestination)
            coVerify(exactly = 0) { mlsClient.discoverJoinedGroupsPartitioned() }

            // Case 2: Approving @member IS signed in -> route to @member and auto-select @group.
            every { sessionManager.hasStoredAccount(memberDid) } returns true
            every { sessionManager.getAccountsMetadata() } returns mapOf(memberDid to ("alice.bsky.social" to null))
            coEvery { mlsClient.discoverJoinedGroupsPartitioned() } returns WorkspaceDiscoveryResult(emptyList(), emptyList())

            val routedVm = createViewModel()
            advanceUntilIdle()

            val routedState = routedVm.uiState.value.sessionState
            assertTrue(routedState is WorkspaceSessionState.ActingAsGroupRouted)
            assertEquals(memberDid, (routedState as WorkspaceSessionState.ActingAsGroupRouted).memberDid)
            assertEquals(WorkspaceDestination.Workspace(groupDid), routedVm.uiState.value.selectedDestination)
        }

    @Test
    fun `channel postPolicy and unverified binding enforce composer gating`() {
        val base =
            ChannelTranscriptContext(
                conversationId = "convo-1",
                workspaceGroupDid = "did:plc:team00000000000000000001",
                workspaceHandle = "team.groups.catbird.blue",
                workspaceDisplayName = "Team",
                hostOrigin = "https://groups.catbird.blue",
                hostDid = "did:web:groups.catbird.blue",
                channelName = "announcements",
                channelTopic = null,
                channelSpaceUri = "at:space/did:plc:team00000000000000000001/blue.catbird.chat.channels/default",
                channelRkey = "rkey-1",
                postPolicy = ChannelPostPolicy.ADMINS_ONLY,
                viewerMlsRole = MemberRole.MEMBER,
                bindingStatus = WorkspaceBindingStatus.Verified,
            )
        assertFalse(base.canViewerPost)
        assertFalse(base.copy(viewerMlsRole = MemberRole.MODERATOR).canViewerPost)
        assertTrue(base.copy(viewerMlsRole = MemberRole.ADMIN).canViewerPost)

        val modsPolicy = base.copy(postPolicy = ChannelPostPolicy.MODERATORS_AND_ADMINS)
        assertFalse(modsPolicy.copy(viewerMlsRole = MemberRole.MEMBER).canViewerPost)
        assertTrue(modsPolicy.copy(viewerMlsRole = MemberRole.MODERATOR).canViewerPost)
        assertTrue(modsPolicy.copy(viewerMlsRole = MemberRole.ADMIN).canViewerPost)

        // UnverifiedWorkspaceBinding fails closed even for admins; HostUnreachable stays non-blocking.
        val adminAll = base.copy(postPolicy = ChannelPostPolicy.ALL_MEMBERS, viewerMlsRole = MemberRole.ADMIN)
        assertTrue(adminAll.copy(bindingStatus = WorkspaceBindingStatus.HostUnreachable("timeout")).canViewerPost)
        assertTrue(adminAll.copy(bindingStatus = WorkspaceBindingStatus.ChannelUnlinked).canViewerPost)
        assertFalse(
            adminAll.copy(bindingStatus = WorkspaceBindingStatus.UnverifiedWorkspaceBinding("groupDid mismatch")).canViewerPost,
        )
    }

    @Test
    fun `openOrJoinChannel auto-inspects drift for admin and moderator verified channels only`() =
        runTest {
            val adminWs = sampleWorkspace(viewerRole = MemberRole.ADMIN)
            val verifiedChannel = adminWs.channels.first()
            val unverifiedChannel =
                verifiedChannel.copy(
                    rkey = "ch-unverified",
                    conversationId = "convo-unverified",
                    bindingStatus = WorkspaceBindingStatus.UnverifiedWorkspaceBinding("mismatch"),
                )
            val modWs = adminWs.copy(groupDid = "did:plc:modws00000000000000001", viewerMlsRole = MemberRole.MODERATOR)
            val memberWs = adminWs.copy(groupDid = "did:plc:memws00000000000000001", viewerMlsRole = MemberRole.MEMBER)
            coEvery {
                mlsClient.inspectWorkspaceChannelDrift(any(), any(), any(), any(), any(), any())
            } returns sampleDriftReport(adminWs, verifiedChannel)

            workspacesFlow.value = listOf(adminWs, modWs, memberWs)
            val viewModel = createViewModel()
            advanceUntilIdle()

            // Member opening a verified channel must NOT auto-run drift inspection.
            viewModel.openOrJoinChannel(memberWs, verifiedChannel) {}
            advanceUntilIdle()
            coVerify(exactly = 0) { mlsClient.inspectWorkspaceChannelDrift(any(), any(), any(), any(), any(), any()) }

            // Admin opening an unverified channel must NOT auto-run drift inspection.
            viewModel.openOrJoinChannel(adminWs, unverifiedChannel) {}
            advanceUntilIdle()
            coVerify(exactly = 0) { mlsClient.inspectWorkspaceChannelDrift(any(), any(), any(), any(), any(), any()) }

            // Admin opening a verified channel auto-triggers drift inspection.
            viewModel.openOrJoinChannel(adminWs, verifiedChannel) {}
            advanceUntilIdle()
            coVerify(exactly = 1) {
                mlsClient.inspectWorkspaceChannelDrift(
                    adminWs.groupDid,
                    any(),
                    any(),
                    any(),
                    any(),
                    verifiedChannel.conversationId,
                )
            }

            // Moderator opening a verified channel also auto-triggers drift inspection.
            viewModel.openOrJoinChannel(modWs, verifiedChannel) {}
            advanceUntilIdle()
            coVerify(exactly = 1) {
                mlsClient.inspectWorkspaceChannelDrift(
                    modWs.groupDid,
                    any(),
                    any(),
                    any(),
                    any(),
                    verifiedChannel.conversationId,
                )
            }
        }
}
