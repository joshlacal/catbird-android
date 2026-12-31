package blue.catbird.feature.chat.workspaces

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.mls.AndroidKeyStoreBridge
import blue.catbird.mls.AndroidPlatformTransport
import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.CategoryRecordDto
import blue.catbird.mls.ChannelD1QuarantineRecord
import blue.catbird.mls.ChannelHistoryPolicy
import blue.catbird.mls.ChannelNotificationMode
import blue.catbird.mls.ChannelPostPolicy
import blue.catbird.mls.ChannelRecordDto
import blue.catbird.mls.ChannelRosterLeaf
import blue.catbird.mls.ChannelRosterParticipant
import blue.catbird.mls.ChannelVerificationProgress
import blue.catbird.mls.InviteLinkInfo
import blue.catbird.mls.JoinedGroupWithoutChannels
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MemberRole
import blue.catbird.mls.MlsChannelScalingBridge
import blue.catbird.mls.MlsFfiException
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.PaginatedRosterPage
import blue.catbird.mls.WorkspaceBindingStatus
import blue.catbird.mls.WorkspaceConfigDto
import blue.catbird.mls.WorkspaceSummary
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

@OptIn(ExperimentalCoroutinesApi::class)
class ChannelScalingViewModelTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    private val mlsClient = mockk<MLSClient>(relaxed = true)
    private val mlsSdkManager = mockk<MlsSdkManager>(relaxed = true)
    private val sessionManager = mockk<SessionManager>(relaxed = true)
    private val settingsRepository = mockk<SettingsRepository>(relaxed = true)

    private val workspacesOptedInFlow = MutableStateFlow(true)
    private val workspacesFlow = MutableStateFlow<List<WorkspaceSummary>>(emptyList())
    private val externalGroupsFlow = MutableStateFlow<List<JoinedGroupWithoutChannels>>(emptyList())
    private val conversationsFlow = MutableStateFlow<List<ConversationEntity>>(emptyList())

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { settingsRepository.workspacesOptedIn } answers { workspacesOptedInFlow.value }
        every { settingsRepository.observeWorkspacesOptedIn() } returns workspacesOptedInFlow
        every { mlsSdkManager.workspacesFlow } returns workspacesFlow
        every { mlsSdkManager.joinedGroupsWithoutChannelsFlow } returns externalGroupsFlow
        every { mlsSdkManager.conversationsFlow } returns conversationsFlow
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

    private fun createViewModel(): WorkspaceViewModel =
        WorkspaceViewModel(
            mlsClient = mlsClient,
            mlsSdkManager = mlsSdkManager,
            sessionManager = sessionManager,
            settingsRepository = settingsRepository,
            ioDispatcher = testDispatcher,
            autoStartObservers = false,
        )

    private fun sampleWorkspace(
        conversationId: String = "convo-scale-1",
        memberCount: ULong = 120uL,
    ): WorkspaceSummary {
        val groupDid = "did:plc:team00000000000000000001"
        return WorkspaceSummary(
            groupDid = groupDid,
            handle = "eng.groups.catbird.blue",
            displayName = "Catbird Engineering",
            description = null,
            hostOrigin = "https://groups.catbird.blue",
            hostDid = "did:web:groups.catbird.blue",
            memberCount = memberCount,
            viewerRoles = listOf("admin"),
            viewerMlsRole = MemberRole.ADMIN,
            config =
                WorkspaceConfigDto(
                    defaultSequencerDid = "did:web:chat.catbird.blue",
                    archiveIndexerDid = null,
                    defaultChannelSpace = "at:space/$groupDid/blue.catbird.chat.channels/default",
                    defaultChannelId = conversationId,
                    defaultHistoryVisibility = "shared",
                    createdAt = "2026-12-28T00:00:00Z",
                ),
            categories = listOf(CategoryRecordDto("cat-core", "Core", 100L, false, "2026-12-28T00:00:00Z")),
            channels =
                listOf(
                    ChannelRecordDto(
                        rkey = "ch-eng",
                        spaceUri = "at:space/$groupDid/blue.catbird.chat.channels/default",
                        channelMode = "mls",
                        conversationId = conversationId,
                        sequencerDid = "did:web:chat.catbird.blue",
                        categoryRkey = "cat-core",
                        name = "engineering",
                        topic = "Scaling",
                        order = 100L,
                        historyPolicy = ChannelHistoryPolicy.SHARED,
                        rollingDays = null,
                        postPolicy = ChannelPostPolicy.ALL_MEMBERS,
                        inviteLinkId = null,
                        inviteSecret = null,
                        inviteMode = null,
                        archived = false,
                        createdAt = "2026-12-28T00:00:00Z",
                        bindingStatus = WorkspaceBindingStatus.Verified,
                    ),
                ),
        )
    }

    private fun page(
        conversationId: String = "convo-scale-1",
        rosterVersion: Long = 7L,
        memberCount: UInt = 120u,
        leafCount: UInt = 185u,
        participants: List<ChannelRosterParticipant>,
        leaves: List<ChannelRosterLeaf> = emptyList(),
        nextCursor: String? = null,
    ): PaginatedRosterPage =
        PaginatedRosterPage(
            conversationId = conversationId,
            rosterVersion = rosterVersion,
            rosterHash = ByteArray(32) { 0x11 },
            memberCount = memberCount,
            leafCount = leafCount,
            participants = participants,
            leaves = leaves,
            nextCursor = nextCursor,
        )

    @Test
    fun `paginated roster cursor pagination appends pages and exposes 60d dormant leaf badges`() =
        runTest {
            val cid = "convo-scale-1"
            val p1 =
                page(
                    rosterVersion = 7L,
                    memberCount = 120u,
                    leafCount = 185u,
                    participants =
                        listOf(
                            ChannelRosterParticipant("did:plc:alice", "admin", "active", 2u, null, null, null),
                            ChannelRosterParticipant("did:plc:bob", "moderator", "active", 2u, null, null, null),
                        ),
                    leaves =
                        listOf(
                            ChannelRosterLeaf("did:plc:alice", "dev-a1", "member", "k1", "active", false),
                            ChannelRosterLeaf("did:plc:bob", "dev-b1", "member", "k2", "active", false),
                            ChannelRosterLeaf("did:plc:bob", "dev-b-old", "member", "k3", "dormant", true),
                        ),
                    nextCursor = "cursor-page-2",
                )
            val p2 =
                page(
                    rosterVersion = 7L,
                    memberCount = 120u,
                    leafCount = 185u,
                    participants =
                        listOf(
                            ChannelRosterParticipant("did:plc:carol", "member", "active", 1u, null, null, null),
                        ),
                    leaves =
                        listOf(
                            ChannelRosterLeaf("did:plc:carol", "dev-c1", "member", "k4", "dormant", false),
                        ),
                    nextCursor = null,
                )

            coEvery { mlsClient.getConversationRosterPage(cid, null, any(), null) } returns p1
            coEvery { mlsClient.getConversationRosterPage(cid, "cursor-page-2", any(), 7L) } returns p2

            val vm = createViewModel()
            vm.refreshChannelRoster(cid)
            advanceUntilIdle()

            val afterP1 = vm.uiState.value.scaling.rosterByConversationId[cid]
            assertNotNull(afterP1)
            assertEquals(120, afterP1!!.memberCount)
            assertEquals(185, afterP1.leafCount)
            assertEquals(2, afterP1.memberRows.size)
            assertTrue(afterP1.hasMore)
            assertEquals(1, afterP1.dormantLeafCount)
            assertFalse(afterP1.restartedFromSnapshotChange)

            val bobRow = afterP1.memberRows.first { it.userDid == "did:plc:bob" }
            assertTrue("Bob's 60d dormant leaf must show badge", bobRow.hasDormantLeaves)
            assertEquals(1, bobRow.dormantLeafCount)

            vm.loadMoreChannelRoster(cid)
            advanceUntilIdle()

            val afterP2 = vm.uiState.value.scaling.rosterByConversationId[cid]!!
            assertEquals(listOf("did:plc:alice", "did:plc:bob", "did:plc:carol"), afterP2.memberRows.map { it.userDid })
            assertFalse(afterP2.hasMore)
            assertEquals(2, afterP2.dormantLeafCount)
            assertTrue(afterP2.memberRows.first { it.userDid == "did:plc:carol" }.hasDormantLeaves)
        }

    @Test
    fun `loadMoreChannelRoster automatically restarts from page 1 on 409 SnapshotChanged`() =
        runTest {
            val cid = "convo-scale-snap"
            val stalePage1 =
                page(
                    conversationId = cid,
                    rosterVersion = 10L,
                    memberCount = 80u,
                    leafCount = 110u,
                    participants = listOf(ChannelRosterParticipant("did:plc:old", "member", "active", 1u, null, null, null)),
                    nextCursor = "cursor-stale",
                )
            val freshPage1 =
                page(
                    conversationId = cid,
                    rosterVersion = 11L,
                    memberCount = 81u,
                    leafCount = 112u,
                    participants = listOf(ChannelRosterParticipant("did:plc:fresh", "admin", "active", 2u, null, null, null)),
                    nextCursor = "cursor-fresh-2",
                )

            coEvery { mlsClient.getConversationRosterPage(cid, null, any(), null) } returnsMany listOf(stalePage1, freshPage1)
            coEvery {
                mlsClient.getConversationRosterPage(cid, "cursor-stale", any(), 10L)
            } throws MlsFfiException.Internal("SnapshotChanged")

            assertTrue(MlsChannelScalingBridge.isSnapshotChangedError(MlsFfiException.Internal("SnapshotChanged")))
            assertTrue(MlsChannelScalingBridge.isSnapshotChangedError(MlsFfiException.Transport(409u.toUShort(), true, "conflict")))
            assertFalse(MlsChannelScalingBridge.isSnapshotChangedError(MlsFfiException.Transport(500u.toUShort(), true, "server error")))

            val vm = createViewModel()
            vm.refreshChannelRoster(cid)
            advanceUntilIdle()
            assertEquals(
                10L,
                vm.uiState.value.scaling.rosterByConversationId[cid]
                    ?.rosterVersion,
            )

            vm.loadMoreChannelRoster(cid)
            advanceUntilIdle()

            val restarted = vm.uiState.value.scaling.rosterByConversationId[cid]!!
            assertTrue("Must flag SnapshotChanged restart", restarted.restartedFromSnapshotChange)
            assertEquals(11L, restarted.rosterVersion)
            assertEquals(listOf("did:plc:fresh"), restarted.memberRows.map { it.userDid })
            assertEquals("cursor-fresh-2", restarted.nextCursor)
            assertNull(restarted.errorMessage)
        }

    @Test
    fun `cleanupDormantChannelLeaves removes dormant batch and reloads roster`() =
        runTest {
            val cid = "convo-dormant"
            val refreshed =
                page(
                    conversationId = cid,
                    rosterVersion = 12L,
                    memberCount = 10u,
                    leafCount = 12u,
                    participants = listOf(ChannelRosterParticipant("did:plc:alice", "admin", "active", 1u, null, null, null)),
                    leaves = listOf(ChannelRosterLeaf("did:plc:alice", "dev-1", "member", "k1", "active", false)),
                )
            coEvery { mlsClient.cleanupDormantChannelLeaves(cid, 64u) } returns 3u
            coEvery { mlsClient.getConversationRosterPage(cid, null, any(), null) } returns refreshed

            val vm = createViewModel()
            vm.cleanupDormantChannelLeaves(cid)
            advanceUntilIdle()

            coVerify(exactly = 1) { mlsClient.cleanupDormantChannelLeaves(cid, 64u) }
            coVerify(exactly = 1) { mlsClient.getConversationRosterPage(cid, null, any(), null) }
            assertEquals(
                3,
                vm.uiState.value.scaling.rosterByConversationId[cid]
                    ?.lastCleanedDormantCount,
            )
            assertTrue(
                vm.uiState.value.snackbarMessage
                    ?.contains("3") == true,
            )
        }

    @Test
    fun `D-1 background verification advances backlog and surfaces quarantined entries`() =
        runTest {
            val cid = "convo-d1"
            val pending =
                ChannelVerificationProgress(
                    conversationId = cid,
                    totalLeaves = 50u,
                    verifiedLeaves = 20u,
                    pendingLeaves = 30u,
                    failedLeaves = 0u,
                    fullyVerified = false,
                    quarantinedLeafIdentities = emptyList(),
                )
            val afterAdvance =
                ChannelVerificationProgress(
                    conversationId = cid,
                    totalLeaves = 50u,
                    verifiedLeaves = 24u,
                    pendingLeaves = 25u,
                    failedLeaves = 1u,
                    fullyVerified = false,
                    quarantinedLeafIdentities = listOf("did:plc:mallory#dev-bad"),
                )
            val quarantineRec =
                ChannelD1QuarantineRecord(
                    conversationId = cid,
                    seq = 42L,
                    entryId = "entry-42",
                    claimedSenderDid = "did:plc:mallory",
                    claimedDeviceId = "dev-bad",
                    reason = "O12 device key conflict",
                    recordedAtMs = 1_700_000_000_000L,
                )

            coEvery { mlsClient.getChannelVerificationProgress(cid) } returns pending
            coEvery { mlsClient.advanceChannelD1VerificationBacklog(cid, 5u) } returns afterAdvance
            coEvery {
                mlsClient.listChannelD1QuarantinedEntries(cid)
            } returnsMany listOf(emptyList(), listOf(quarantineRec))

            val vm = createViewModel()
            vm.refreshChannelD1Verification(cid, autoAdvanceBacklog = true)
            advanceUntilIdle()

            coVerify(exactly = 1) { mlsClient.advanceChannelD1VerificationBacklog(cid, 5u) }
            val progress = vm.uiState.value.scaling.d1ProgressByConversationId[cid]
            assertNotNull(progress)
            assertEquals(24u, progress!!.verifiedLeaves)
            assertEquals(1u, progress.failedLeaves)
            assertFalse(progress.fullyVerified)
            assertEquals(
                1,
                vm.uiState.value.scaling.d1QuarantinedByConversationId[cid]
                    ?.size,
            )
        }

    @Test
    fun `channel notification mode defaults to Mentions above 50 members and All at or below 50`() {
        assertEquals(ChannelNotificationMode.ALL, MlsChannelScalingBridge.defaultChannelNotificationMode(1))
        assertEquals(ChannelNotificationMode.ALL, MlsChannelScalingBridge.defaultChannelNotificationMode(50))
        assertEquals(ChannelNotificationMode.MENTIONS, MlsChannelScalingBridge.defaultChannelNotificationMode(51))
        assertEquals(ChannelNotificationMode.MENTIONS, MlsChannelScalingBridge.defaultChannelNotificationMode(1_000))

        assertTrue(MlsChannelScalingBridge.allowsBackgroundApplicationWake(ChannelNotificationMode.ALL))
        assertFalse(MlsChannelScalingBridge.allowsBackgroundApplicationWake(ChannelNotificationMode.MENTIONS))
        assertFalse(MlsChannelScalingBridge.allowsBackgroundApplicationWake(ChannelNotificationMode.MUTED))

        assertEquals(ChannelNotificationMode.MENTIONS, effectiveChannelNotificationMode(null, 51))
        assertEquals(ChannelNotificationMode.ALL, effectiveChannelNotificationMode(null, 50))
        assertEquals(ChannelNotificationMode.MUTED, effectiveChannelNotificationMode(ChannelNotificationMode.MUTED, 10))
    }

    @Test
    fun `loadChannelNotificationMode and setChannelNotificationMode persist updates and revert on failure`() =
        runTest {
            val cid = "convo-notif"
            coEvery { mlsClient.getChannelNotificationMode(cid) } returns ChannelNotificationMode.MENTIONS
            coEvery { mlsClient.fetchChannelNotificationMode(cid) } returns ChannelNotificationMode.MENTIONS
            coEvery { mlsClient.setChannelNotificationMode(cid, ChannelNotificationMode.ALL) } returns ChannelNotificationMode.ALL
            coEvery {
                mlsClient.setChannelNotificationMode(cid, ChannelNotificationMode.MUTED)
            } throws IllegalStateException("network offline")

            val vm = createViewModel()
            vm.loadChannelNotificationMode(cid)
            advanceUntilIdle()
            assertEquals(ChannelNotificationMode.MENTIONS, vm.uiState.value.scaling.notificationModeByConversationId[cid])

            vm.setChannelNotificationMode(cid, ChannelNotificationMode.ALL)
            advanceUntilIdle()
            assertEquals(ChannelNotificationMode.ALL, vm.uiState.value.scaling.notificationModeByConversationId[cid])
            assertNull(vm.uiState.value.errorMessage)

            // Failed update reverts cleanly to previous mode (ALL) and records error message.
            vm.setChannelNotificationMode(cid, ChannelNotificationMode.MUTED)
            advanceUntilIdle()
            assertEquals(ChannelNotificationMode.ALL, vm.uiState.value.scaling.notificationModeByConversationId[cid])
            assertNotNull(vm.uiState.value.errorMessage)
        }

    @Test
    fun `MlsSdkManager and MLSClient expose all 11 Wave 2 CatbirdMlsClient scaling methods`() =
        runTest {
            val keyGen = KeyGenerator.getInstance("AES").apply { init(256) }
            val manager =
                MlsSdkManager.forTesting(
                    filesDir = tempFolder.newFolder("w2-files"),
                    databasesDir = tempFolder.newFolder("w2-dbs"),
                    keyStore = AndroidKeyStoreBridge.inMemoryForTesting(keyGen.generateKey()),
                    transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { null }),
                    mlsOptInProvider = { true },
                )
            val mockNative = mockk<CatbirdMlsClient>(relaxed = true)
            manager.setActiveClientForTesting(mockNative, "did:plc:alice0000000000000000001")
            val client = MLSClient(manager)
            val cid = "11111111-1111-4111-8111-111111111111"

            val samplePage = page(conversationId = cid, participants = emptyList())
            val sampleProgress = ChannelVerificationProgress(cid, 10u, 10u, 0u, 0u, true, emptyList())
            val sampleLeaf = ChannelRosterLeaf("did:plc:bob", "dev-1", "member", "k1", "dormant", true)
            val sampleLinks = emptyList<InviteLinkInfo>()

            every { mockNative.getConversationRosterPage(cid, "c1", 25u, 3L) } returns samplePage
            every { mockNative.fetchCompleteConversationRoster(cid) } returns samplePage
            every { mockNative.getChannelVerificationProgress(cid) } returns sampleProgress
            every { mockNative.advanceChannelD1VerificationBacklog(cid, 5u) } returns sampleProgress
            every { mockNative.listChannelD1QuarantinedEntries(cid) } returns emptyList()
            every { mockNative.getChannelNotificationMode(cid) } returns ChannelNotificationMode.MENTIONS
            every { mockNative.setChannelNotificationMode(cid, ChannelNotificationMode.MUTED) } returns ChannelNotificationMode.MUTED
            every { mockNative.fetchChannelNotificationMode(cid) } returns ChannelNotificationMode.ALL
            every { mockNative.listDormantChannelLeaves(cid) } returns listOf(sampleLeaf)
            every { mockNative.cleanupDormantChannelLeaves(cid, 16u) } returns 2u
            every { mockNative.autoRotateChannelInviteLinksIfNeeded(cid) } returns sampleLinks

            assertEquals(samplePage, client.getConversationRosterPage(cid, "c1", 25u, 3L))
            assertEquals(samplePage, client.fetchCompleteConversationRoster(cid))
            assertEquals(sampleProgress, client.getChannelVerificationProgress(cid))
            assertEquals(sampleProgress, client.advanceChannelD1VerificationBacklog(cid, 5u))
            assertEquals(emptyList<ChannelD1QuarantineRecord>(), client.listChannelD1QuarantinedEntries(cid))
            assertEquals(ChannelNotificationMode.MENTIONS, client.getChannelNotificationMode(cid))
            assertEquals(ChannelNotificationMode.MUTED, client.setChannelNotificationMode(cid, ChannelNotificationMode.MUTED))
            assertEquals(ChannelNotificationMode.ALL, client.fetchChannelNotificationMode(cid))
            assertEquals(listOf(sampleLeaf), client.listDormantChannelLeaves(cid))
            assertEquals(2u, client.cleanupDormantChannelLeaves(cid, 16u))
            assertEquals(sampleLinks, client.autoRotateChannelInviteLinksIfNeeded(cid))

            verify(exactly = 1) { mockNative.getConversationRosterPage(cid, "c1", 25u, 3L) }
            verify(exactly = 1) { mockNative.fetchCompleteConversationRoster(cid) }
            verify(exactly = 1) { mockNative.getChannelVerificationProgress(cid) }
            verify(exactly = 1) { mockNative.advanceChannelD1VerificationBacklog(cid, 5u) }
            verify(exactly = 1) { mockNative.listChannelD1QuarantinedEntries(cid) }
            verify(exactly = 1) { mockNative.getChannelNotificationMode(cid) }
            verify(exactly = 1) { mockNative.setChannelNotificationMode(cid, ChannelNotificationMode.MUTED) }
            verify(exactly = 1) { mockNative.fetchChannelNotificationMode(cid) }
            verify(exactly = 1) { mockNative.listDormantChannelLeaves(cid) }
            verify(exactly = 1) { mockNative.cleanupDormantChannelLeaves(cid, 16u) }
            verify(exactly = 1) { mockNative.autoRotateChannelInviteLinksIfNeeded(cid) }
        }
}
