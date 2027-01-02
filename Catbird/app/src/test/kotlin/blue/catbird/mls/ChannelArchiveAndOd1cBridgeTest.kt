package blue.catbird.mls

import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

@OptIn(ExperimentalCoroutinesApi::class)
class ChannelArchiveAndOd1cBridgeTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val convoId = "convo-bridge-w34"
    private val groupDid = "did:plc:teamw3400000000000000001"
    private val spaceUri = "at:space/$groupDid/blue.catbird.chat.channels/default"

    @After
    fun tearDown() {
        MlsWave34UniFfiHelpers.resetTestOverrides()
    }

    private fun buildBridgeHarness(
        mockRustClient: CatbirdMlsClient,
        mockWorkspaceClient: WorkspaceClientInterface = mockk(relaxed = true),
    ): Pair<MlsSdkManager, MLSClient> {
        val keyGen = KeyGenerator.getInstance("AES").apply { init(256) }
        val sdkManager =
            MlsSdkManager
                .forTesting(
                    filesDir = tempFolder.newFolder("files-${System.nanoTime()}"),
                    databasesDir = tempFolder.newFolder("dbs-${System.nanoTime()}"),
                    keyStore = AndroidKeyStoreBridge.inMemoryForTesting(keyGen.generateKey()),
                    transport =
                        AndroidPlatformTransport(
                            okHttpClient = OkHttpClient(),
                            authHeaderProvider = { null },
                            defaultHomeDsEndpoint = "https://chat.catbird.blue",
                        ),
                    mlsOptInProvider = { true },
                ).apply {
                    workspaceClientFactoryOverride = { mockWorkspaceClient }
                }
        sdkManager.setActiveClientForTesting(mockRustClient, "did:plc:alice0000000000000000001")
        return sdkManager to MLSClient(sdkManager)
    }

    private fun sampleChannelRecord(): ChannelRecordDto =
        ChannelRecordDto(
            rkey = "ch-1",
            spaceUri = spaceUri,
            channelMode = "mls",
            conversationId = convoId,
            sequencerDid = "did:web:chat.catbird.blue",
            categoryRkey = "cat-1",
            name = "engineering",
            topic = null,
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
        )

    private fun sampleLeaseRecord(): ChannelDelegationLeaseRecord =
        ChannelDelegationLeaseRecord(
            memberDid = "did:plc:alice0000000000000000001",
            channelSpaceUri = spaceUri,
            groupDid = groupDid,
            lastVerifiedAtMs = 1_700_000_000_000L,
            leaseExpiresAtMs = 1_700_000_270_000L,
            staleAllowActive = true,
            staleGraceExpiresAtMs = 1_700_000_900_000L,
            retryAfterUntilMs = null,
            retryAfterSeconds = null,
            outageMessage = MlsOd1cBridge.CHANNEL_AUTH_OUTAGE_BANNER_DEFAULT_MESSAGE,
            refreshHolderId = "android-main",
            refreshSlotExpiresAtMs = 1_700_000_015_000L,
            updatedAtMs = 1_700_000_000_000L,
        )

    @Test
    fun `AndroidPlatformTransport enforces no-dedup and no-store headers on getDelegationToken`() {
        val captured = mutableListOf<Request>()
        val okHttp =
            OkHttpClient
                .Builder()
                .addInterceptor(
                    Interceptor { chain ->
                        captured += chain.request()
                        Response
                            .Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("""{"token":"jwt-delegation"}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    },
                ).build()
        val transport =
            AndroidPlatformTransport(
                okHttpClient = okHttp,
                authHeaderProvider = { "Bearer session-token" },
                defaultHomeDsEndpoint = "https://chat.catbird.blue",
                accountPdsEndpoint = "https://pds.catbird.blue",
            )
        val url =
            "https://pds.catbird.blue/xrpc/com.atproto.space.getDelegationToken" +
                "?aud=did:plc:team%23atproto_pds&space=$spaceUri"

        transport.executeHttp(
            PlatformHttpRequest(
                method = "GET",
                url = url,
                headers =
                    listOf(
                        PlatformHttpHeader("Cache-Control", "no-store, no-cache, max-age=0"),
                        PlatformHttpHeader("Pragma", "no-cache"),
                    ),
                body = null,
            ),
        )
        transport.executeHttp(PlatformHttpRequest(method = "GET", url = url, headers = emptyList(), body = null))

        assertEquals(2, captured.size)
        assertEquals("no-store, no-cache, max-age=0", captured[0].header("Cache-Control"))
        assertEquals("no-cache", captured[0].header("Pragma"))
        assertEquals("no-store, no-cache, max-age=0", captured[1].header("Cache-Control"))
        assertEquals("no-cache", captured[1].header("Pragma"))
        val nonce1 = captured[0].header(MlsOd1cBridge.OD1C_NO_DEDUP_HEADER)
        val nonce2 = captured[1].header(MlsOd1cBridge.OD1C_NO_DEDUP_HEADER)
        assertNotNull(nonce1)
        assertNotEquals(nonce1, nonce2)
    }

    private fun sampleEraState(): ChannelEraStateDto =
        ChannelEraStateDto(
            conversationId = convoId,
            generation = 2uL,
            eraId = 1uL,
            openingEpoch = 4uL,
            historyVisibility = ChannelHistoryVisibilityDto.Shared,
            knownEraCount = 2u,
            knownModeAEpochCount = 0u,
            eraArchiveUnavailable = false,
        )

    private fun sampleScrollPage(): ChannelScrollbackPage =
        ChannelScrollbackPage(
            conversationId = convoId,
            generation = 2uL,
            messages = emptyList(),
            source = ChannelScrollbackSource.PER_ERA_OWNER_SHARDS,
            nextBeforeSeq = null,
            nextAfterSeq = null,
            hasMore = false,
            rejectedItemCount = 0u,
            fallbackReason = "indexer_offline",
            recoveredEraLinks = 0u,
            witnessRecoveredCount = 0u,
        )

    @Test
    fun `MLSClient exposes all eleven Wave 3 Partridge v2 archive UniFFI methods`() =
        runTest {
            val mockRust = mockk<CatbirdMlsClient>(relaxed = true)
            val eraState = sampleEraState()
            val indexerCfg =
                ChannelArchiveIndexerConfig(
                    archiveIndexerDid = MlsChannelArchiveBridge.DEFAULT_ARCHIVE_INDEXER_DID,
                    archiveIndexerEndpoint = MlsChannelArchiveBridge.DEFAULT_ARCHIVE_INDEXER_ENDPOINT,
                )
            val archiveToken =
                CachedChannelArchiveToken("arc-tok", "did:web:chat.catbird.blue", "k1", "did:web:archive.catbird.blue", 1_800_000_000_000L)
            val flushReport = ChannelArchiveFlushReport(convoId, 2uL, 1uL, 1u, 1u, 4u, 1u, true, true, 2u, 0u)

            every { mockRust.getChannelEraState(convoId) } returns eraState
            every { mockRust.setChannelHistoryVisibility(convoId, ChannelHistoryVisibilityDto.FromJoin) } returns
                eraState.copy(historyVisibility = ChannelHistoryVisibilityDto.FromJoin)
            every { mockRust.getChannelHistoryVisibility(convoId) } returns ChannelHistoryVisibilityDto.FromJoin
            every { mockRust.setChannelArchiveIndexerConfig(convoId, any(), any()) } just runs
            every { mockRust.getChannelArchiveIndexerConfig(convoId) } returns indexerCfg
            every { mockRust.requestChannelEraRoll(convoId) } returns eraState.copy(eraId = 2uL)
            every { mockRust.getChannelArchiveToken(convoId, 2uL, null) } returns archiveToken
            every { mockRust.flushChannelArchiveV2(convoId) } returns flushReport
            every { mockRust.flushChannelKeyringToMailbox(convoId, true) } returns 3u
            every { mockRust.restoreChannelKeyringFromMailbox(convoId) } returns 3u
            every { mockRust.fetchChannelScrollbackPage(convoId, null, null, null, 50u) } returns sampleScrollPage()

            val (_, client) = buildBridgeHarness(mockRust)

            assertEquals(eraState, client.getChannelEraState(convoId))
            assertEquals(
                ChannelHistoryVisibilityDto.FromJoin,
                client.setChannelHistoryVisibility(convoId, ChannelHistoryVisibilityDto.FromJoin).historyVisibility,
            )
            assertEquals(ChannelHistoryVisibilityDto.FromJoin, client.getChannelHistoryVisibility(convoId))
            client.setChannelArchiveIndexerConfig(convoId, indexerCfg.archiveIndexerDid, indexerCfg.archiveIndexerEndpoint)
            assertEquals(indexerCfg, client.getChannelArchiveIndexerConfig(convoId))
            assertEquals(2uL, client.requestChannelEraRoll(convoId).eraId)
            assertEquals(archiveToken, client.getChannelArchiveToken(convoId, 2uL, null))
            assertEquals(0u, client.flushChannelArchiveV2(convoId).mekRecordsWritten)
            assertEquals(3u, client.flushChannelKeyringToMailbox(convoId, force = true))
            assertEquals(3u, client.restoreChannelKeyringFromMailbox(convoId))
            assertEquals(ChannelScrollbackSource.PER_ERA_OWNER_SHARDS, client.fetchChannelScrollbackPage(convoId).source)
        }

    private fun sampleBinding(): WorkspaceBinding =
        WorkspaceBinding(
            groupDid,
            spaceUri,
            "ch-1",
            "mls",
            ChannelHistoryPolicy.SHARED,
            ChannelPostPolicy.ALL_MEMBERS,
            null,
        )

    private fun sampleMessageRow(): MessageRow =
        MessageRow(
            messageId = "m1",
            conversationId = convoId,
            groupId = ByteArray(16),
            epoch = 4L,
            seq = 12L,
            senderDid = "did:plc:alice0000000000000000001",
            senderDeviceId = "d1",
            plaintextJson = """{"version":1,"messageType":"text","text":"hi"}""",
            createdAtMs = 1_700_000_001_000L,
            isOwn = true,
        )

    private fun sampleOutageState(): ChannelAuthOutageState =
        ChannelAuthOutageState(
            active = true,
            groupDid = groupDid,
            channelSpaceUri = spaceUri,
            staleGraceExpiresAt = 1_700_000_900_000L,
            retryAfterSeconds = null,
            message = MlsOd1cBridge.CHANNEL_AUTH_OUTAGE_BANNER_DEFAULT_MESSAGE,
        )

    private fun sampleJoinResult(): RedeemInviteLinkResult =
        RedeemInviteLinkResult(
            RedeemInviteLinkOutcomeDto.JOINED_AWAITING_LEAF,
            convoId,
            "did:web:chat.catbird.blue",
            "",
            "r1",
            null,
        )

    private fun sampleOd1cJoinInput(): JoinChannelOd1cInput =
        JoinChannelOd1cInput(
            groupDid,
            "https://groups.catbird.blue",
            "did:web:groups.catbird.blue",
            spaceUri,
            "ch-1",
            convoId,
            "did:web:chat.catbird.blue",
            false,
        )

    @Test
    fun `MLSClient exposes Wave 4 OD-1C binding, join, secret strip, and refreshes outage on send`() =
        runTest {
            val mockRust = mockk<CatbirdMlsClient>(relaxed = true)
            val mockWs = mockk<WorkspaceClientInterface>(relaxed = true)
            val binding = sampleBinding()
            val bindingRes = SetWorkspaceBindingResult(convoId, 9L, 3L, binding)
            val joinRes = sampleJoinResult()
            val stripped = sampleChannelRecord()

            every { mockRust.setOd1cEnforcementEnabled(true) } just runs
            every { mockRust.isOd1cEnforcementEnabled() } returns true
            every { mockRust.setChannelOd1cEnabled(convoId, true) } just runs
            every { mockRust.isChannelOd1cEnabled(convoId) } returns true
            every { mockRust.setWorkspaceBinding(convoId, binding) } returns bindingRes
            every { mockRust.joinChannelWithDelegation(any()) } returns joinRes
            every { mockRust.getChannelAuthOutageState(convoId) } returns sampleOutageState()
            every { mockRust.sendMessage(convoId, any(), any()) } returns sampleMessageRow()
            every { mockWs.setOd1cEnforcement(true) } just runs
            every {
                mockWs.stripChannelInviteSecret(groupDid, "https://groups.catbird.blue", "did:web:groups.catbird.blue", spaceUri, "ch-1")
            } returns stripped
            // Sending to a channel needs a member list that shows nobody has left.
            val workspace = mockk<WorkspaceSummary>(relaxed = true)
            every { workspace.groupDid } returns groupDid
            every { workspace.channels } returns listOf(stripped)
            every { mockWs.discoverJoinedGroupsPartitioned() } returns WorkspaceDiscoveryResult(listOf(workspace), emptyList())
            val cleanReport = mockk<WorkspaceDriftReport>(relaxed = true)
            every { cleanReport.bindingStatus } returns WorkspaceBindingStatus.Verified
            every { cleanReport.membersToRemove } returns emptyList()
            every { mockWs.inspectWorkspaceChannelDrift(groupDid, any(), any(), spaceUri, "ch-1", convoId) } returns cleanReport

            val (sdkManager, client) = buildBridgeHarness(mockRust, mockWs)
            client.setOd1cEnforcementEnabled(true)
            assertTrue(client.isOd1cEnforcementEnabled())
            client.setChannelOd1cEnabled(convoId, true)
            assertTrue(client.isChannelOd1cEnabled(convoId))
            assertEquals(bindingRes, client.setWorkspaceBinding(convoId, binding))
            assertEquals(joinRes, client.joinChannelWithDelegation(sampleOd1cJoinInput()))
            assertEquals(
                stripped,
                client.stripChannelInviteSecret(groupDid, "https://groups.catbird.blue", "did:web:groups.catbird.blue", spaceUri, "ch-1"),
            )
            client.sendMessage(convoId, "Hello during Policy B stale-allow")
            assertTrue(sdkManager.channelAuthOutageByConversationFlow.value[convoId]?.active == true)
            verify { mockWs.setOd1cEnforcement(true) }
        }

    @Test
    fun `MlsSdkManager and MLSClient expose OD-1C leases, refresh slots, outage queries, and top-level helpers`() =
        runTest {
            val mockRust = mockk<CatbirdMlsClient>(relaxed = true)
            val leaseRow = sampleLeaseRecord()
            val slotAcq = DelegationRefreshSlotAcquisition(true, "android-main", 1_700_000_015_000L, false, null, null)
            val outage =
                ChannelAuthOutageState(
                    active = true,
                    groupDid = groupDid,
                    channelSpaceUri = spaceUri,
                    staleGraceExpiresAt = 1_700_000_900_000L,
                    retryAfterSeconds = null,
                    message = MlsOd1cBridge.CHANNEL_AUTH_OUTAGE_BANNER_DEFAULT_MESSAGE,
                )

            every { mockRust.mintChannelDelegationToken(spaceUri, groupDid) } returns "jwt-delegation-1"
            every { mockRust.tryAcquireDelegationRefreshSlot(spaceUri, groupDid, "android-main", 15_000L) } returns slotAcq
            every { mockRust.releaseDelegationRefreshSlot(spaceUri, "android-main") } just runs
            every { mockRust.recordDelegationLease(spaceUri, groupDid, 270_000L) } returns leaseRow
            every { mockRust.getChannelDelegationLease(spaceUri) } returns leaseRow
            every { mockRust.getSpaceAuthOutageState(spaceUri) } returns outage
            every { mockRust.getChannelAuthOutageState(convoId) } returns outage
            every { mockRust.listActiveChannelAuthOutages() } returns listOf(outage)

            MlsWave34UniFfiHelpers.delegationTokenAudienceOverride = MlsOd1cBridge::delegationTokenAudiencePure
            MlsWave34UniFfiHelpers.channelSpaceGroupDidOverride = MlsOd1cBridge::channelSpaceGroupDidPure
            MlsWave34UniFfiHelpers.isLegacyPdsSpacesUnsupportedOverride = MlsOd1cBridge::isLegacyPdsSpacesUnsupportedPure
            MlsWave34UniFfiHelpers.computeChannelAuthOutageStateOverride = MlsOd1cBridge::computeChannelAuthOutageStatePure
            MlsWave34UniFfiHelpers.evaluateDelegationRefreshSlotOverride = MlsOd1cBridge::evaluateDelegationRefreshSlotPure

            val (sdkManager, client) = buildBridgeHarness(mockRust)

            assertEquals("jwt-delegation-1", client.mintChannelDelegationToken(spaceUri, groupDid))
            assertEquals(slotAcq, client.tryAcquireDelegationRefreshSlot(spaceUri, groupDid, "android-main", 15_000L))
            client.releaseDelegationRefreshSlot(spaceUri, "android-main")
            assertEquals(leaseRow, client.recordDelegationLease(spaceUri, groupDid, 270_000L))
            assertEquals(leaseRow, client.getChannelDelegationLease(spaceUri))
            assertEquals(outage, client.getSpaceAuthOutageState(spaceUri))
            assertEquals(outage, client.getChannelAuthOutageState(convoId))
            assertEquals(listOf(outage), client.listActiveChannelAuthOutages())

            assertEquals("$groupDid#atproto_pds", sdkManager.delegationTokenAudience(groupDid))
            assertEquals(groupDid, sdkManager.channelSpaceGroupDid(spaceUri))
            assertTrue(sdkManager.isLegacyPdsSpacesUnsupported(404u, ByteArray(0)))
            assertTrue(sdkManager.computeChannelAuthOutageState(leaseRow, 1_700_000_100_000L).active)
            assertFalse(sdkManager.evaluateDelegationRefreshSlot(leaseRow, "other", 1_700_000_001_000L, 15_000L).acquired)
            verify { mockRust.releaseDelegationRefreshSlot(spaceUri, "android-main") }
        }
}
