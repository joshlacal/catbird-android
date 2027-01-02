package blue.catbird.feature.chat.workspaces

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.chat.ChatMessageItem
import blue.catbird.feature.chat.ConversationDetailViewModel
import blue.catbird.mls.CategoryRecordDto
import blue.catbird.mls.ChannelAuthOutageState
import blue.catbird.mls.ChannelDelegationLeaseRecord
import blue.catbird.mls.ChannelEraStateDto
import blue.catbird.mls.ChannelHistoryPolicy
import blue.catbird.mls.ChannelHistoryVisibilityDto
import blue.catbird.mls.ChannelPostPolicy
import blue.catbird.mls.ChannelRecordDto
import blue.catbird.mls.ChannelScrollbackPage
import blue.catbird.mls.ChannelScrollbackSource
import blue.catbird.mls.CreateChannelInput
import blue.catbird.mls.JoinChannelOd1cInput
import blue.catbird.mls.JoinedGroupWithoutChannels
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MemberRole
import blue.catbird.mls.MlsChannelArchiveBridge
import blue.catbird.mls.MlsException
import blue.catbird.mls.MlsFfiException
import blue.catbird.mls.MlsOd1cBridge
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.Od1cErrorKind
import blue.catbird.mls.RedeemInviteLinkOutcomeDto
import blue.catbird.mls.RedeemInviteLinkResult
import blue.catbird.mls.VerifiedChannelArchiveMessage
import blue.catbird.mls.WorkspaceBindingStatus
import blue.catbird.mls.WorkspaceConfigDto
import blue.catbird.mls.WorkspaceDiscoveryResult
import blue.catbird.mls.WorkspaceSummary
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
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
class ChannelArchiveAndOd1cViewModelTest {
    private val testDispatcher = StandardTestDispatcher()

    private val mlsClient = mockk<MLSClient>(relaxed = true)
    private val mlsSdkManager = mockk<MlsSdkManager>(relaxed = true)
    private val sessionManager = mockk<SessionManager>(relaxed = true)
    private val settingsRepository = mockk<SettingsRepository>(relaxed = true)

    private val workspacesOptedInFlow = MutableStateFlow(true)
    private val workspacesFlow = MutableStateFlow<List<WorkspaceSummary>>(emptyList())
    private val externalGroupsFlow = MutableStateFlow<List<JoinedGroupWithoutChannels>>(emptyList())
    private val conversationsFlow = MutableStateFlow<List<ConversationEntity>>(emptyList())
    private val od1cEnforcementFlow = MutableStateFlow(false)
    private val channelAuthOutageFlow = MutableStateFlow<Map<String, ChannelAuthOutageState>>(emptyMap())

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { settingsRepository.workspacesOptedIn } answers { workspacesOptedInFlow.value }
        every { settingsRepository.observeWorkspacesOptedIn() } returns workspacesOptedInFlow
        every { mlsSdkManager.workspacesFlow } returns workspacesFlow
        every { mlsSdkManager.joinedGroupsWithoutChannelsFlow } returns externalGroupsFlow
        every { mlsSdkManager.conversationsFlow } returns conversationsFlow
        every { mlsSdkManager.od1cEnforcementEnabledFlow } returns od1cEnforcementFlow
        every { mlsSdkManager.channelAuthOutageByConversationFlow } returns channelAuthOutageFlow
        every { mlsSdkManager.currentHomeDsDid() } returns "did:web:chat.catbird.blue"
        every { mlsClient.isInitialized } returns true
        coEvery { mlsClient.discoverJoinedGroupsPartitioned() } answers {
            WorkspaceDiscoveryResult(
                workspaces = workspacesFlow.value,
                withoutChannels = externalGroupsFlow.value,
            )
        }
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

    private fun createViewModel(autoStartObservers: Boolean = true): WorkspaceViewModel =
        WorkspaceViewModel(
            mlsClient = mlsClient,
            mlsSdkManager = mlsSdkManager,
            sessionManager = sessionManager,
            settingsRepository = settingsRepository,
            ioDispatcher = testDispatcher,
            autoStartObservers = autoStartObservers,
        )

    private fun sampleWorkspace(
        conversationId: String = "convo-w34",
        inviteLinkId: String? = null,
        inviteSecret: String? = null,
        inviteMode: String? = null,
    ): WorkspaceSummary {
        val groupDid = "did:plc:teamw3400000000000000001"
        val spaceUri = "at:space/$groupDid/blue.catbird.chat.channels/default"
        return WorkspaceSummary(
            groupDid = groupDid,
            handle = "eng.groups.catbird.blue",
            displayName = "Catbird Engineering",
            description = null,
            hostOrigin = "https://groups.catbird.blue",
            hostDid = "did:web:groups.catbird.blue",
            memberCount = 80uL,
            viewerRoles = listOf("admin"),
            viewerMlsRole = MemberRole.ADMIN,
            config =
                WorkspaceConfigDto(
                    defaultSequencerDid = "did:web:chat.catbird.blue",
                    archiveIndexerDid = MlsChannelArchiveBridge.DEFAULT_ARCHIVE_INDEXER_DID,
                    defaultChannelSpace = spaceUri,
                    defaultChannelId = conversationId,
                    defaultHistoryVisibility = "shared",
                    createdAt = "2026-12-28T00:00:00Z",
                ),
            categories = listOf(CategoryRecordDto("cat-1", "Core", 100L, false, "2026-12-28T00:00:00Z")),
            channels =
                listOf(
                    ChannelRecordDto(
                        rkey = "ch-1",
                        spaceUri = spaceUri,
                        channelMode = "mls",
                        conversationId = conversationId,
                        sequencerDid = "did:web:chat.catbird.blue",
                        categoryRkey = "cat-1",
                        name = "engineering",
                        topic = "Wave 3 + 4",
                        order = 100L,
                        historyPolicy = ChannelHistoryPolicy.SHARED,
                        rollingDays = null,
                        postPolicy = ChannelPostPolicy.ALL_MEMBERS,
                        inviteLinkId = inviteLinkId,
                        inviteSecret = inviteSecret,
                        inviteMode = inviteMode,
                        archived = false,
                        createdAt = "2026-12-28T00:00:00Z",
                        bindingStatus = WorkspaceBindingStatus.Verified,
                    ),
                ),
        )
    }

    private fun sampleVerifiedMessage(
        id: String,
        seq: ULong,
        tsMs: ULong,
        text: String = "Archived message $seq",
    ): VerifiedChannelArchiveMessage =
        VerifiedChannelArchiveMessage(
            messageId = id,
            conversationId = "convo-w34",
            generation = 1uL,
            eraId = 0uL,
            epoch = 2uL,
            seq = seq,
            timestampMs = tsMs,
            senderDid = "did:plc:bob00000000000000000002",
            senderDeviceId = "dev-bob-1",
            writerDid = "did:plc:bob00000000000000000002",
            isWitness = false,
            plaintextJson = """{"version":1,"messageType":"text","text":"$text"}""",
        )

    private fun sampleScrollPage(
        convoId: String,
        messages: List<VerifiedChannelArchiveMessage>,
        source: ChannelScrollbackSource,
        nextBeforeSeq: ULong?,
        hasMore: Boolean,
        witnessCount: UInt = 0u,
    ): ChannelScrollbackPage =
        ChannelScrollbackPage(
            conversationId = convoId,
            generation = 1uL,
            messages = messages,
            source = source,
            nextBeforeSeq = nextBeforeSeq,
            nextAfterSeq = messages.lastOrNull()?.seq,
            hasMore = hasMore,
            rejectedItemCount = if (witnessCount > 0u) 1u else 0u,
            fallbackReason = if (source == ChannelScrollbackSource.ARCHIVE_INDEXER) null else "missing_seq",
            recoveredEraLinks = witnessCount,
            witnessRecoveredCount = witnessCount,
        )

    @Test
    fun `loadChannelScrollback serves 1-request Archive Indexer page and transitions cleanly to shard fallback`() =
        runTest {
            val convoId = "convo-w34"
            workspacesFlow.value = listOf(sampleWorkspace(conversationId = convoId))
            val page1 =
                sampleScrollPage(
                    convoId = convoId,
                    messages =
                        listOf(
                            sampleVerifiedMessage("msg-10", 10uL, 1_700_000_010_000uL),
                            sampleVerifiedMessage("msg-11", 11uL, 1_700_000_011_000uL),
                        ),
                    source = ChannelScrollbackSource.ARCHIVE_INDEXER,
                    nextBeforeSeq = 10uL,
                    hasMore = true,
                )
            val page2 =
                sampleScrollPage(
                    convoId = convoId,
                    messages =
                        listOf(
                            sampleVerifiedMessage("msg-08", 8uL, 1_700_000_008_000uL),
                            sampleVerifiedMessage("msg-09", 9uL, 1_700_000_009_000uL),
                        ),
                    source = ChannelScrollbackSource.INDEXER_WITH_SHARD_FALLBACK,
                    nextBeforeSeq = null,
                    hasMore = false,
                    witnessCount = 1u,
                )
            coEvery { mlsClient.fetchChannelScrollbackPage(convoId, null, null, null, any()) } returns page1
            coEvery { mlsClient.fetchChannelScrollbackPage(convoId, 10uL, null, null, any()) } returns page2

            val vm = createViewModel()
            advanceUntilIdle()
            vm.loadChannelScrollback(convoId)
            advanceUntilIdle()

            val afterFirst = vm.channelContextFor(convoId)?.scrollbackState
            assertEquals(ChannelScrollbackSource.ARCHIVE_INDEXER, afterFirst?.lastSource)
            assertEquals(listOf("msg-10", "msg-11"), afterFirst?.archivedMessages?.map { it.messageId })

            vm.loadChannelScrollback(convoId)
            advanceUntilIdle()

            val afterSecond = vm.channelContextFor(convoId)?.scrollbackState
            assertEquals(ChannelScrollbackSource.INDEXER_WITH_SHARD_FALLBACK, afterSecond?.lastSource)
            assertEquals(listOf("msg-08", "msg-09", "msg-10", "msg-11"), afterSecond?.archivedMessages?.map { it.messageId })
            assertFalse(afterSecond?.hasMore == true)
            assertEquals(1, afterSecond?.witnessRecoveredCount)
            coVerify(exactly = 1) { mlsClient.fetchChannelScrollbackPage(convoId, 10uL, null, null, any()) }
        }

    @Test
    fun `mergeLiveAndArchivedChannelMessages deduplicates by messageId and orders chronologically`() {
        val live =
            listOf(
                ChatMessageItem(
                    id = "msg-10",
                    senderDid = "did:plc:bob00000000000000000002",
                    text = "Live copy of 10",
                    timestamp = 1_700_000_010_000L,
                    isOwn = false,
                    isDelivered = true,
                ),
            )
        val archived =
            listOf(
                sampleVerifiedMessage("msg-09", 9uL, 1_700_000_009_000uL, text = "Older archived 9"),
                sampleVerifiedMessage("msg-10", 10uL, 1_700_000_010_000uL, text = "Archived duplicate 10"),
            )
        val merged =
            mergeLiveAndArchivedChannelMessages(
                liveItems = live,
                archivedMessages = archived,
                currentUserDid = "did:plc:alice0000000000000000001",
                senderNames = mapOf("did:plc:bob00000000000000000002" to "Bob"),
            )
        assertEquals(listOf("msg-09", "msg-10"), merged.map { it.id })
        assertEquals("Older archived 9", merged[0].text)
        assertEquals("Bob", merged[0].senderName)
        assertEquals("Live copy of 10", merged[1].text)
    }

    @Test
    fun `createChannel propagates RollingDays historyVisibility and settings update calls setChannelHistoryVisibility`() =
        runTest {
            val convoId = "convo-w34"
            val ws = sampleWorkspace(conversationId = convoId)
            workspacesFlow.value = listOf(ws)

            val createInputSlot = slot<CreateChannelInput>()
            coEvery { mlsClient.createChannel(capture(createInputSlot)) } returns ws.channels.first()
            val rolledEra =
                ChannelEraStateDto(
                    conversationId = convoId,
                    generation = 1uL,
                    eraId = 2uL,
                    openingEpoch = 7uL,
                    historyVisibility = ChannelHistoryVisibilityDto.RollingDays(14u),
                    knownEraCount = 3u,
                    knownModeAEpochCount = 0u,
                    eraArchiveUnavailable = false,
                )
            coEvery {
                mlsClient.setChannelHistoryVisibility(convoId, ChannelHistoryVisibilityDto.RollingDays(14u))
            } returns rolledEra
            coEvery { mlsClient.requestChannelEraRoll(convoId) } returns rolledEra.copy(eraId = 3uL, openingEpoch = 8uL)

            val vm = createViewModel()
            advanceUntilIdle()

            vm.createChannel(
                workspace = ws,
                form =
                    CreateChannelForm(
                        name = "release-notes",
                        historyVisibility = ChannelHistoryVisibilityDto.RollingDays(14u),
                    ),
            )
            advanceUntilIdle()
            assertEquals(ChannelHistoryPolicy.SHARED, createInputSlot.captured.historyPolicy)
            assertEquals(14u, createInputSlot.captured.rollingDays)

            vm.setChannelHistoryVisibility(convoId, ChannelHistoryVisibilityDto.RollingDays(14u))
            advanceUntilIdle()
            assertEquals(ChannelHistoryVisibilityDto.RollingDays(14u), vm.channelContextFor(convoId)?.effectiveHistoryVisibility)
            assertEquals(
                14u,
                vm.uiState.value.workspaces
                    .first()
                    .channels
                    .first()
                    .rollingDays,
            )

            vm.requestChannelEraRoll(convoId)
            advanceUntilIdle()
            assertEquals(3uL, vm.channelContextFor(convoId)?.eraState?.eraId)
        }

    @Test
    fun `setOd1cEnforcementEnabled strips static inviteSecret and linkless approvalRequired knock records pending state`() =
        runTest {
            val convoId = "convo-od1c-knock"
            val ws =
                sampleWorkspace(
                    conversationId = convoId,
                    inviteLinkId = "legacy-link-1",
                    inviteSecret = "static-secret-must-be-stripped",
                    inviteMode = "approvalRequired",
                )
            workspacesFlow.value = listOf(ws)

            val od1cJoinSlot = slot<JoinChannelOd1cInput>()
            coEvery { mlsClient.setOd1cEnforcementEnabled(true) } just runs
            coEvery { mlsClient.joinChannelWithDelegation(capture(od1cJoinSlot)) } returns
                RedeemInviteLinkResult(
                    outcome = RedeemInviteLinkOutcomeDto.JOIN_REQUESTED,
                    conversationId = convoId,
                    sequencerDid = "did:web:chat.catbird.blue",
                    inviteLinkId = "",
                    recoveryRequestId = null,
                    joinRequest = null,
                )

            val vm = createViewModel()
            advanceUntilIdle()
            vm.setOd1cEnforcementEnabled(true)
            advanceUntilIdle()

            val strippedChannel =
                vm.uiState.value.workspaces
                    .first()
                    .channels
                    .first()
            assertNull("Static inviteSecret must be stripped globally when OD-1C is active", strippedChannel.inviteSecret)
            assertNull(strippedChannel.inviteLinkId)

            var openedConversation: String? = null
            vm.openOrJoinChannel(
                vm.uiState.value.workspaces
                    .first(),
                strippedChannel,
            ) { openedConversation = it }
            advanceUntilIdle()

            assertNull("approvalRequired knock must wait for approval", openedConversation)
            assertTrue(od1cJoinSlot.captured.approvalRequired)
            assertTrue(convoId in vm.uiState.value.archiveAndOd1c.pendingJoinRequestConversationIds)
            assertFalse(convoId in vm.uiState.value.joinedConversationIds)
        }

    @Test
    fun `setChannelWorkspaceBinding surfaces PublicReadSpaceForbidden and SpacesUnsupportedByPds cleanly`() =
        runTest {
            val convoId = "convo-w34"
            val ws = sampleWorkspace(conversationId = convoId)
            val channel = ws.channels.first()
            workspacesFlow.value = listOf(ws)

            coEvery { mlsClient.setWorkspaceBinding(convoId, any()) } throws
                MlsFfiException.PublicReadSpaceForbidden(channelSpaceUri = channel.spaceUri, reason = "publicRead=true")

            val vm = createViewModel()
            advanceUntilIdle()
            vm.setChannelWorkspaceBinding(ws, channel)
            advanceUntilIdle()
            assertTrue(
                vm.uiState.value.errorMessage
                    ?.contains("publicly readable", ignoreCase = true) == true,
            )
            assertNull(vm.uiState.value.archiveAndOd1c.spacesUnsupportedError)

            coEvery { mlsClient.setWorkspaceBinding(convoId, any()) } throws
                MlsFfiException.SpacesUnsupportedByPds(pdsEndpoint = "https://legacy-pds.example", reason = "MethodNotFound")

            vm.setChannelWorkspaceBinding(ws, channel)
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.archiveAndOd1c.spacesUnsupportedError)
            assertEquals(MlsOd1cBridge.SPACES_UNSUPPORTED_BY_PDS_MESSAGE, vm.uiState.value.errorMessage)
        }

    @Test
    fun `Policy B stale-allow outage banner is non-blocking and auto-clears on host recovery`() =
        runTest {
            val convoId = "convo-w34"
            val ws = sampleWorkspace(conversationId = convoId)
            workspacesFlow.value = listOf(ws)

            val activeOutage =
                ChannelAuthOutageState(
                    active = true,
                    groupDid = ws.groupDid,
                    channelSpaceUri = ws.channels.first().spaceUri,
                    staleGraceExpiresAt = System.currentTimeMillis() + 600_000L,
                    retryAfterSeconds = null,
                    message = MlsOd1cBridge.CHANNEL_AUTH_OUTAGE_BANNER_DEFAULT_MESSAGE,
                )
            val recovered =
                ChannelAuthOutageState(
                    active = false,
                    groupDid = ws.groupDid,
                    channelSpaceUri = ws.channels.first().spaceUri,
                    staleGraceExpiresAt = null,
                    retryAfterSeconds = null,
                    message = null,
                )
            coEvery { mlsClient.getChannelAuthOutageState(convoId) } returnsMany listOf(activeOutage, recovered)

            val vm = createViewModel()
            advanceUntilIdle()
            vm.refreshChannelAuthOutage(convoId)
            advanceUntilIdle()

            val duringOutage = vm.channelContextFor(convoId)
            assertTrue("Policy B stale-allow outage must surface banner", duringOutage!!.hasActiveAuthOutage)
            assertTrue("Policy B stale-allow MUST NOT block sending", duringOutage.canViewerPost)

            vm.refreshChannelAuthOutage(convoId)
            advanceUntilIdle()
            assertFalse("Outage banner must auto-clear after host recovers", vm.channelContextFor(convoId)!!.hasActiveAuthOutage)
        }

    @Test
    fun `isLegacyPdsSpacesUnsupportedPure rejects generic 400 InvalidRequest and accepts only 404 or MethodNotFound`() {
        val groupDid = "did:plc:GroupW4000000000000000001"
        val spaceUri = "at:space/$groupDid/blue.catbird.chat.channels/default"
        assertEquals("$groupDid#atproto_pds", MlsOd1cBridge.delegationTokenAudiencePure(groupDid))
        assertEquals(groupDid, MlsOd1cBridge.channelSpaceGroupDidPure(spaceUri))

        assertTrue(MlsOd1cBridge.isLegacyPdsSpacesUnsupportedPure(404u, ByteArray(0)))
        assertTrue(MlsOd1cBridge.isLegacyPdsSpacesUnsupportedPure(400u, """{"error":"MethodNotFound"}""".toByteArray()))
        assertTrue(MlsOd1cBridge.isLegacyPdsSpacesUnsupportedPure(501u, """{"error":"XRPCNotSupported"}""".toByteArray()))
        assertFalse(MlsOd1cBridge.isLegacyPdsSpacesUnsupportedPure(400u, """{"error":"InvalidRequest"}""".toByteArray()))
        assertFalse(MlsOd1cBridge.isLegacyPdsSpacesUnsupportedPure(401u, """{"error":"AuthRequired"}""".toByteArray()))
        assertFalse(MlsOd1cBridge.isLegacyPdsSpacesUnsupportedPure(429u, """{"error":"RateLimitExceeded"}""".toByteArray()))
        assertFalse(MlsOd1cBridge.isLegacyPdsSpacesUnsupportedPure(503u, ByteArray(0)))
    }

    @Test
    fun `OD-1C lease outage and refresh slot pure helpers preserve 429 backoff and multi-process contention`() {
        val nowMs = 1_700_000_000_000L
        val groupDid = "did:plc:GroupW4000000000000000001"
        val spaceUri = "at:space/$groupDid/blue.catbird.chat.channels/default"
        val rateLimitedLease =
            ChannelDelegationLeaseRecord(
                memberDid = "did:plc:alice0000000000000000001",
                channelSpaceUri = spaceUri,
                groupDid = groupDid,
                lastVerifiedAtMs = nowMs - 10_000L,
                leaseExpiresAtMs = nowMs - 1_000L,
                staleAllowActive = false,
                staleGraceExpiresAtMs = null,
                retryAfterUntilMs = nowMs + 45_000L,
                retryAfterSeconds = 45uL,
                outageMessage = null,
                refreshHolderId = null,
                refreshSlotExpiresAtMs = null,
                updatedAtMs = nowMs,
            )

        val outage = MlsOd1cBridge.computeChannelAuthOutageStatePure(rateLimitedLease, nowMs)
        assertFalse(outage.active)
        assertEquals(45uL, outage.retryAfterSeconds)

        val blocked = MlsOd1cBridge.evaluateDelegationRefreshSlotPure(rateLimitedLease, "holder-a", nowMs, 15_000L)
        assertFalse(blocked.acquired)
        assertEquals(45_000L, blocked.retryAfterMs)

        val warmLease = rateLimitedLease.copy(leaseExpiresAtMs = nowMs + 120_000L, retryAfterUntilMs = null)
        assertTrue(MlsOd1cBridge.evaluateDelegationRefreshSlotPure(warmLease, "holder-b", nowMs, 15_000L).existingLeaseValid)

        val contended =
            rateLimitedLease.copy(retryAfterUntilMs = null, refreshHolderId = "holder-other", refreshSlotExpiresAtMs = nowMs + 10_000L)
        val contendedRes = MlsOd1cBridge.evaluateDelegationRefreshSlotPure(contended, "holder-b", nowMs, 15_000L)
        assertFalse(contendedRes.acquired)
        assertEquals("holder-other", contendedRes.holderId)

        val acquired = MlsOd1cBridge.evaluateDelegationRefreshSlotPure(null, "holder-b", nowMs, 15_000L)
        assertTrue(acquired.acquired)
        assertEquals(nowMs + 15_000L, acquired.slotExpiresAtMs)
    }

    @Test
    fun `classifyOd1cError and ConversationDetailViewModel map all six OD-1C exceptions accurately`() {
        val cases =
            listOf(
                MlsFfiException.SpacesUnsupportedByPds("https://old.pds", "404") to Od1cErrorKind.SPACES_UNSUPPORTED_BY_PDS,
                MlsException.SpacesUnsupportedByPds("MethodNotFound") to Od1cErrorKind.SPACES_UNSUPPORTED_BY_PDS,
                MlsFfiException.ChannelAuthorizationRequired("at:space/g/t/s", "needed") to
                    Od1cErrorKind.CHANNEL_AUTHORIZATION_REQUIRED,
                MlsException.ChannelAuthorizationRequired("needed") to Od1cErrorKind.CHANNEL_AUTHORIZATION_REQUIRED,
                MlsFfiException.DelegationTokenRejected("at:space/g/t/s", "expired") to
                    Od1cErrorKind.DELEGATION_TOKEN_REJECTED,
                MlsException.DelegationTokenRejected("expired") to Od1cErrorKind.DELEGATION_TOKEN_REJECTED,
                MlsFfiException.ChannelAccessDenied("at:space/g/t/s", "revoked") to Od1cErrorKind.CHANNEL_ACCESS_DENIED,
                MlsException.ChannelAccessDenied("revoked") to Od1cErrorKind.CHANNEL_ACCESS_DENIED,
                MlsFfiException.PublicReadSpaceForbidden("at:space/g/t/s", "publicRead") to
                    Od1cErrorKind.PUBLIC_READ_SPACE_FORBIDDEN,
                MlsException.PublicReadSpaceForbidden("publicRead") to Od1cErrorKind.PUBLIC_READ_SPACE_FORBIDDEN,
                MlsFfiException.ChannelAuthRateLimited("at:space/g/t/s", 30uL, "429") to
                    Od1cErrorKind.CHANNEL_AUTH_RATE_LIMITED,
                MlsException.ChannelAuthRateLimited("retry_after=30") to Od1cErrorKind.CHANNEL_AUTH_RATE_LIMITED,
            )
        for ((err, expectedKind) in cases) {
            val classified = MlsOd1cBridge.classifyOd1cError(err)
            assertEquals(expectedKind, classified?.kind)
            assertEquals(classified?.userMessage, ConversationDetailViewModel.cleanErrorMessage(err))
        }
        val generic400 =
            MlsFfiException.Transport(
                status = 400u,
                retryable = false,
                errorMessage = """{"error":"InvalidRequest"}""",
            )
        assertNull(MlsOd1cBridge.classifyOd1cError(generic400))
    }
}
