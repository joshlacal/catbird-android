package blue.catbird.mls

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MlsWorkspaceBridgeTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `group session non-enrollment guard hard rejects enrolling groupDid`() {
        val groupDid = "did:plc:atgrp0000000000000000001"
        val memberDid = "did:plc:alice0000000000000000001"

        val routing = MlsWorkspaceBridge.resolveSessionRouting(groupDid, memberDid)
        assertTrue(routing is MlsSessionRouting.RouteToApprovingMember)
        val routed = routing as MlsSessionRouting.RouteToApprovingMember
        assertEquals(groupDid, routed.groupDid)
        assertEquals(memberDid, routed.memberDid)

        assertThrows(GroupSessionEnrollmentForbiddenException::class.java) {
            MlsWorkspaceBridge.requirePersonalMlsActorDid(groupDid, memberDid)
        }

        val personal = MlsWorkspaceBridge.requirePersonalMlsActorDid(memberDid, null)
        assertEquals(memberDid, personal)
    }

    @Test
    fun `MlsSdkManager never opens MLS client for group DID when approvingMemberDid is present`() {
        val openedDids = mutableListOf<String>()
        val keyStore = mockk<AndroidKeyStoreBridge>(relaxed = true)
        val transport = mockk<AndroidPlatformTransport>(relaxed = true)
        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("files"),
                databasesDir = tempFolder.newFolder("dbs"),
                keyStore = keyStore,
                transport = transport,
                mlsOptInProvider = { true },
            )
        manager.openClientOverride = { config, _, _, _ ->
            openedDids += config.accountDid
            mockk(relaxed = true)
        }

        val groupDid = "did:plc:atgrp0000000000000000001"
        val memberDid = "did:plc:alice0000000000000000001"
        val evidence =
            MlsSessionEvidence(
                accountPdsEndpoint = "https://pds.example.com",
                authenticatedApiEndpoint = "https://api.catbird.blue",
                pdsSupportsSpaces = true,
                grantedOauthScopes = MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES,
                approvingMemberDid = memberDid,
            )

        manager.onAccountSessionAvailable(did = groupDid, evidence = evidence)

        assertTrue("Group DID must NEVER open an MLS client", groupDid !in openedDids)
        val routing = manager.sessionRoutingFlow.value
        assertTrue(routing is MlsSessionRouting.RouteToApprovingMember)
        assertThrows(GroupSessionEnrollmentForbiddenException::class.java) {
            manager.requestWorkspaceAdmission()
        }
    }

    private fun fakeHttpTransport(handler: (PlatformHttpRequest) -> PlatformHttpResponse): PlatformTransport =
        object : PlatformTransport {
            override fun executeHttp(request: PlatformHttpRequest): PlatformHttpResponse = handler(request)

            override fun connectRealtimeStream(
                homeDsEndpoint: String,
                cursorSeq: Long?,
            ) = Unit

            override fun disconnectRealtimeStream() = Unit
        }

    private fun sampleChannel(
        groupDid: String,
        conversationId: String,
    ): ChannelRecordDto =
        ChannelRecordDto(
            rkey = "ch-1",
            spaceUri = "at:space/$groupDid/blue.catbird.chat.channels/default",
            channelMode = "mls",
            conversationId = conversationId,
            sequencerDid = "did:web:chat.catbird.blue",
            categoryRkey = null,
            name = "general",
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

    private fun sampleWorkspaceSummary(
        groupDid: String,
        channelConvoId: String? = null,
    ): WorkspaceSummary =
        WorkspaceSummary(
            groupDid = groupDid,
            handle = "design.groups.catbird.blue",
            displayName = "Design",
            description = null,
            hostOrigin = MlsWorkspaceBridge.DEFAULT_GROUP_HOST_ORIGIN,
            hostDid = MlsWorkspaceBridge.DEFAULT_GROUP_HOST_DID,
            memberCount = 5uL,
            viewerRoles = listOf("admin"),
            viewerMlsRole = MemberRole.ADMIN,
            config =
                WorkspaceConfigDto(
                    defaultSequencerDid = "did:web:chat.catbird.blue",
                    archiveIndexerDid = null,
                    defaultChannelSpace = "at:space/$groupDid/blue.catbird.chat.channels/default",
                    defaultChannelId = channelConvoId ?: "convo-general",
                    defaultHistoryVisibility = "shared",
                    createdAt = "2026-12-28T00:00:00Z",
                ),
            categories = emptyList(),
            channels = channelConvoId?.let { listOf(sampleChannel(groupDid, it)) }.orEmpty(),
        )

    @Test
    fun `requestWorkspaceAdmission posts to Nest endpoint and injects token into createWorkspace`() {
        val capturedRequests = mutableListOf<PlatformHttpRequest>()
        val fakeTransport =
            fakeHttpTransport { request ->
                capturedRequests += request
                PlatformHttpResponse(
                    status = 200u,
                    headers = listOf(PlatformHttpHeader("Content-Type", "application/json")),
                    body =
                        """
                        {
                          "token": "eyJhbGciOiJFUzI1NiJ9.payload.sig",
                          "expiresAt": "2026-12-28T23:59:59Z",
                          "groupHostDid": "did:web:groups.catbird.blue",
                          "issuerDid": "did:web:api.catbird.blue",
                          "remainingQuota": 4
                        }
                        """.trimIndent().toByteArray(Charsets.UTF_8),
                )
            }
        val fakeWorkspaceClient = mockk<WorkspaceClientInterface>(relaxed = true)
        val expectedSummary = sampleWorkspaceSummary("did:plc:newgroup0000000000000001")
        var receivedInput: CreateWorkspaceInput? = null
        every { fakeWorkspaceClient.createWorkspace(any()) } answers {
            receivedInput = firstArg()
            expectedSummary
        }

        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("files2"),
                databasesDir = tempFolder.newFolder("dbs2"),
                keyStore = mockk(relaxed = true),
                transport = mockk(relaxed = true),
                mlsOptInProvider = { true },
            )
        manager.workspaceAdmissionTransportOverride = fakeTransport
        manager.workspaceClientFactoryOverride = { fakeWorkspaceClient }

        val input =
            CreateWorkspaceInput(
                hostOrigin = MlsWorkspaceBridge.DEFAULT_GROUP_HOST_ORIGIN,
                hostDid = MlsWorkspaceBridge.DEFAULT_GROUP_HOST_DID,
                handle = "design.groups.catbird.blue",
                displayName = "Design",
                description = null,
                joinPolicy = "open",
                metaPublicRead = false,
                stewards = emptyList(),
                admissionToken = null,
                defaultSequencerDid = "did:web:chat.catbird.blue",
                archiveIndexerDid = null,
                defaultHistoryVisibility = ChannelHistoryPolicy.SHARED,
            )

        val result = manager.createWorkspace(input, autoRequestAdmission = true)

        assertEquals(expectedSummary.groupDid, result.groupDid)
        assertEquals(1, capturedRequests.size)
        assertEquals("POST", capturedRequests.first().method)
        assertTrue(capturedRequests.first().url.endsWith("/xrpc/blue.catbird.chat.requestWorkspaceAdmission"))
        assertEquals("eyJhbGciOiJFUzI1NiJ9.payload.sig", receivedInput?.admissionToken)
        verify(exactly = 1) { fakeWorkspaceClient.createWorkspace(any()) }
    }

    @Test
    fun `requestWorkspaceAdmission maps AccountTooNew and Quota errors cleanly`() {
        val errorTransport =
            fakeHttpTransport {
                PlatformHttpResponse(
                    status = 403u,
                    headers = listOf(PlatformHttpHeader("Content-Type", "application/json")),
                    body = """{"error":"AccountTooNew","message":"too new"}""".toByteArray(Charsets.UTF_8),
                )
            }

        val ex =
            assertThrows(WorkspaceAdmissionException::class.java) {
                MlsWorkspaceBridge.requestWorkspaceAdmissionOverTransport(
                    transport = errorTransport,
                    pdsEndpoint = "https://api.catbird.blue",
                )
            }
        assertEquals("AccountTooNew", ex.errorCode)
        assertTrue(ex.userMessage.contains("too new", ignoreCase = true))
    }

    @Test
    fun `resolveGroupHostTarget validates HTTPS public hosts and rejects private hosts`() {
        val target = MlsWorkspaceBridge.resolveGroupHostTarget("groups.tidder.online")
        assertEquals("https://groups.tidder.online", target.hostOrigin)
        assertEquals("did:web:groups.tidder.online", target.hostDid)

        assertThrows(IllegalArgumentException::class.java) {
            MlsWorkspaceBridge.resolveGroupHostTarget("http://groups.example.org")
        }
        assertThrows(IllegalArgumentException::class.java) {
            MlsWorkspaceBridge.resolveGroupHostTarget("https://localhost:2600")
        }
    }

    @Test
    fun `local blocked DIDs collapse channel messages without affecting non-channels`() {
        val fakeWorkspaceClient = mockk<WorkspaceClientInterface>(relaxed = true)
        val channelConvoId = "convo-channel-1"
        val dmConvoId = "convo-dm-1"
        val blockedDid = "did:plc:blocked00000000000000001"
        val workspace = sampleWorkspaceSummary("did:plc:team00000000000000000001", channelConvoId)
        every { fakeWorkspaceClient.listWorkspaces() } returns listOf(workspace)

        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("files3"),
                databasesDir = tempFolder.newFolder("dbs3"),
                keyStore = mockk(relaxed = true),
                transport = mockk(relaxed = true),
                mlsOptInProvider = { true },
            )
        manager.workspaceClientFactoryOverride = { fakeWorkspaceClient }
        manager.listWorkspaces()
        manager.setLocalBlockedDids(listOf(blockedDid))

        assertTrue(manager.isWorkspaceChannel(channelConvoId))
        assertFalse(manager.isWorkspaceChannel(dmConvoId))
        assertTrue(manager.isSenderLocallyBlockedInChannel(channelConvoId, blockedDid))
        assertFalse(manager.isSenderLocallyBlockedInChannel(dmConvoId, blockedDid))
    }

    @Test
    fun `requestJoinWorkspace resolves handle didDoc mints atgrp serviceJwt and handles pending`() {
        val seenUrls = mutableListOf<String>()
        var joinBody = ""
        val transport =
            fakeHttpTransport { req ->
                seenUrls += "${req.method} ${req.url}"
                when {
                    req.url.contains("resolveHandle") ->
                        jsonResponse(200u, """{"did":"did:plc:joinedgrp00000000000001"}""")
                    req.url.contains("plc.directory") ->
                        jsonResponse(
                            200u,
                            """{"service":[{"id":"#atgrp","serviceEndpoint":"https://groups.example.org"}]}""",
                        )
                    req.url.contains("getServiceAuth") -> {
                        assertTrue(req.url.contains("aud=did%3Aweb%3Agroups.example.org%23atgrp"))
                        assertTrue(req.url.contains("lxm=org.atgrp.requestJoin"))
                        jsonResponse(200u, """{"token":"svc-jwt-join"}""")
                    }
                    req.url.endsWith("/xrpc/org.atgrp.requestJoin") -> {
                        joinBody = req.body?.toString(Charsets.UTF_8).orEmpty()
                        jsonResponse(200u, """{"status":"pending"}""")
                    }
                    else -> jsonResponse(404u, "{}")
                }
            }

        val outcome =
            MlsWorkspaceJoinHelper.requestJoinWorkspaceOverTransport(
                transport = transport,
                pdsEndpoint = "https://pds.example.org",
                rawTarget = "@design.groups.example.org",
            )

        assertTrue(outcome is WorkspaceJoinOutcome.ApprovalPending)
        assertEquals("did:plc:joinedgrp00000000000001", outcome.groupDid)
        assertEquals("https://groups.example.org", outcome.hostOrigin)
        assertEquals("did:web:groups.example.org", outcome.hostDid)
        assertTrue(joinBody.contains("did:plc:joinedgrp00000000000001"))
        assertEquals(4, seenUrls.size)
    }

    private fun jsonResponse(
        status: UShort,
        body: String,
    ): PlatformHttpResponse =
        PlatformHttpResponse(
            status = status,
            headers = listOf(PlatformHttpHeader("Content-Type", "application/json")),
            body = body.toByteArray(Charsets.UTF_8),
        )
}
