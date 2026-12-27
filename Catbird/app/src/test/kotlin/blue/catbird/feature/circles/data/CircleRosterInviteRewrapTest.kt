package blue.catbird.feature.circles.data

import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.CircleApproval
import blue.catbird.mls.CircleKeyOpenResult
import blue.catbird.mls.CircleKeyWrapRequest
import blue.catbird.mls.CircleKeyWrapResult
import blue.catbird.mls.CircleRecipientCheck
import blue.catbird.mls.CircleRoster
import blue.catbird.mls.CircleRosterMember
import blue.catbird.mls.MlsSdkManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CircleRosterInviteRewrapTest {
    private val dispatcher = StandardTestDispatcher()
    private val ownerDid = "did:plc:owner111"
    private val aliceDid = "did:plc:alice222"
    private val bobDid = "did:plc:bob333"
    private val circleId = "3kcircleid111a"
    private val spaceUri = "at:space/$ownerDid/$ENCRYPTED_SPACE/$circleId"

    @Test
    fun inviteWithHistoryRewrapsExistingKeyVersionsWithoutCreatingNewVersion() =
        runTest(dispatcher) {
            val events = mutableListOf<String>()
            val openedKeys = mutableListOf<ByteArray>()
            val wrapRequests = mutableListOf<CircleKeyWrapRequest>()
            val (client, repo) = buildHistoryRewrapTestRepo(events, openedKeys, wrapRequests)
            val circle = CircleInfo(spaceUri, "Friends", true, circleId, ownerDid)

            // Also verifies fragment stripping on invite DIDs before calling Rust FFI.
            repo.inviteMembers(ownerDid, circle, listOf("$bobDid#device1"))

            assertEquals(listOf(1uL, 2uL), wrapRequests.map { it.keyVersion })
            assertTrue(wrapRequests.all { it.serverMemberDids == listOf(aliceDid, bobDid) })
            assertEquals(2, openedKeys.size)
            assertTrue("Opened key buffers must be zeroed in finally", openedKeys.all { buf -> buf.all { it == 0.toByte() } })
            val grantIdx = events.indexOf("post:com.atproto.memberspace.putMembers")
            val settleIdx = events.indexOf("settle:$bobDid")
            val rewrap1Idx = events.indexOf("rewrap:1")
            val rewrap2Idx = events.indexOf("rewrap:2")
            assertTrue("Re-wraps run in order before ACL grant ($events)", rewrap1Idx in 0 until rewrap2Idx)
            assertTrue("History re-wrap must precede ACL grant ($events)", rewrap2Idx < grantIdx)
            assertTrue("ACL grant must precede settle ($events)", grantIdx < settleIdx)
            verify(exactly = 0) { client.circleKeyGenerate() }
            verify(exactly = 0) { client.recordCircleKeyVersion(any(), any()) }
        }

    @Test
    fun invitePreflightsAllRecipientsBeforeMutatingOwnerRoster() =
        runTest(dispatcher) {
            val client = mockk<CatbirdMlsClient>()
            val verifiedRoster = sampleRoster(emptyList(), currentVersion = 1uL)
            every { client.circleRoster(circleId, emptyList(), 1uL) } returns verifiedRoster
            every { client.checkCircleKeyRecipient(aliceDid) } returns CircleRecipientCheck(canReceiveKey = true, reason = null)
            every { client.checkCircleKeyRecipient(bobDid) } returns
                CircleRecipientCheck(canReceiveKey = false, reason = "No verified device")
            val session =
                CircleBoundSession(
                    did = ownerDid,
                    checkActive = {},
                    postProcedure = { _, _ -> error("Network write must not run when recipient check fails") },
                ) { method, _ ->
                    when (method) {
                        "com.atproto.memberspace.listMembers" ->
                            CircleHttpResult(200, """{"members":[]}""".encodeToByteArray())
                        "blue.catbird.circle.getKeys" ->
                            CircleHttpResult(200, """{"latestKeyVersion":1,"keys":[{"keyVersion":1}]}""".encodeToByteArray())
                        else -> error("Unexpected GET $method")
                    }
                }
            val transport = mockk<CircleReadTransport>()
            every { transport.bind(ownerDid) } returns session
            val mls = mockk<MlsSdkManager>()
            every { mls.activeCircleClient(ownerDid) } returns client
            val repo =
                CircleWriteRepository(
                    transport = transport,
                    mls = mls,
                    searchRepository = mockk(relaxed = true),
                    io = dispatcher,
                    pinStore = CirclePinStore(InMemoryCirclePinBacking()),
                    rosterStore = CircleApprovedRosterStore(InMemoryApprovedRosterBacking()),
                    mediaPrep = null,
                )
            val circle = CircleInfo(spaceUri, "Friends", true, circleId, ownerDid)

            val failure = runCatching { repo.inviteMembers(ownerDid, circle, listOf("$aliceDid#key", "$bobDid#key")) }
            assertTrue("Should fail when second recipient cannot receive keys", failure.isFailure)
            verify(exactly = 0) { client.approveCircleMember(any(), any(), any()) }
        }

    private fun buildHistoryRewrapTestRepo(
        events: MutableList<String>,
        openedKeys: MutableList<ByteArray>,
        wrapRequests: MutableList<CircleKeyWrapRequest>,
    ): Pair<CatbirdMlsClient, CircleWriteRepository> {
        val client = mockk<CatbirdMlsClient>()
        val verifiedRoster =
            sampleRoster(
                members = listOf(CircleRosterMember(aliceDid, true, 1uL, 1uL, true, "2026-12-20T00:00:00Z")),
                currentVersion = 2uL,
            )
        every { client.circleRoster(circleId, listOf(aliceDid), 2uL) } returns verifiedRoster
        every { client.checkCircleKeyRecipient(bobDid) } returns CircleRecipientCheck(canReceiveKey = true, reason = null)
        every { client.approveCircleMember(circleId, bobDid, false) } answers {
            events += "approve:$bobDid"
            CircleApproval(historyFrom = 1uL, needsNewKeyVersion = false, keyVersion = 2uL, seq = 2uL, previouslyRemoved = false)
        }
        every { client.settleCircleMember(circleId, bobDid, 2uL) } answers {
            events += "settle:$bobDid"
            verifiedRoster
        }
        every { client.circleKeyOpen(any(), spaceUri, ownerDid) } answers {
            val ver = if ("\"keyVersion\":1" in firstArg<String>()) 1uL else 2uL
            val keyBytes = ByteArray(32) { ver.toByte() }
            openedKeys += keyBytes
            CircleKeyOpenResult(circleKey = keyBytes, circleId = circleId, keyVersion = ver)
        }
        every { client.circleKeyWrap(any(), any()) } answers {
            val req = firstArg<CircleKeyWrapRequest>()
            val ver = requireNotNull(req.keyVersion)
            wrapRequests += req
            events += "rewrap:$ver"
            CircleKeyWrapResult(
                recordJson = """{"${'$'}type":"blue.catbird.circle.key","keyVersion":$ver}""",
                rkey = ver.toString().padStart(6, '0'),
                keyVersion = ver,
                createsVersion = false,
                recipientDids = listOf(aliceDid, bobDid),
                unapproved = emptyList(),
                missing = emptyList(),
                excludedDids = emptyList(),
                excludedReasons = emptyList(),
            )
        }
        val session = buildHistoryRewrapSession(events)
        val transport = mockk<CircleReadTransport>()
        every { transport.bind(ownerDid) } returns session
        val mls = mockk<MlsSdkManager>()
        every { mls.activeCircleClient(ownerDid) } returns client
        val repo =
            CircleWriteRepository(
                transport = transport,
                mls = mls,
                searchRepository = mockk(relaxed = true),
                io = dispatcher,
                pinStore = CirclePinStore(InMemoryCirclePinBacking()),
                rosterStore = CircleApprovedRosterStore(InMemoryApprovedRosterBacking()),
                mediaPrep = null,
            )
        return client to repo
    }

    private fun buildHistoryRewrapSession(events: MutableList<String>): CircleBoundSession =
        CircleBoundSession(
            did = ownerDid,
            checkActive = {},
            postProcedure = { method, body ->
                events += "post:$method"
                if (method == "com.atproto.space.putRecord") {
                    val parsed = Json.parseToJsonElement(body).jsonObject
                    val rkey = parsed["rkey"]!!.jsonPrimitive.content
                    CircleHttpResult(200, """{"uri":"$spaceUri/blue.catbird.circle.key/$rkey"}""".encodeToByteArray())
                } else {
                    CircleHttpResult(200, "{}".encodeToByteArray())
                }
            },
        ) { method, params ->
            when (method) {
                "com.atproto.memberspace.listMembers" ->
                    CircleHttpResult(200, """{"members":[{"did":"$aliceDid"}]}""".encodeToByteArray())
                "blue.catbird.circle.getKeys" -> {
                    val body = """{"latestKeyVersion":2,"keys":[{"keyVersion":1},{"keyVersion":2}]}"""
                    CircleHttpResult(200, body.encodeToByteArray())
                }
                "com.atproto.space.getRecord" -> {
                    val ver = if (params["rkey"] == "000001") 1 else 2
                    val body = """{"value":{"${'$'}type":"blue.catbird.circle.key","keyVersion":$ver}}"""
                    CircleHttpResult(200, body.encodeToByteArray())
                }
                else -> error("Unexpected GET $method")
            }
        }

    private fun sampleRoster(
        members: List<CircleRosterMember>,
        currentVersion: ULong,
    ): CircleRoster =
        CircleRoster(
            circleId = circleId,
            needsConfirmation = null,
            members = members,
            newMembersSeeHistory = true,
            currentKeyVersion = currentVersion,
            needsNewKeyVersion = false,
            uncommittedKeyVersion = null,
            unrecordedKeyVersion = null,
            askOwnerToReplaceKey = false,
            confirmedAt = "2026-12-20T00:00:00Z",
            unapproved = emptyList(),
            missing = emptyList(),
        )
}
