package blue.catbird.feature.circles.data

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.repository.SearchRepository
import blue.catbird.feature.circles.ui.CirclesViewModel
import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.CircleApproval
import blue.catbird.mls.CircleKeyOpenResult
import blue.catbird.mls.CircleKeyWrapRequest
import blue.catbird.mls.CircleKeyWrapResult
import blue.catbird.mls.CirclePostSealRequest
import blue.catbird.mls.CircleRecipientCheck
import blue.catbird.mls.CircleRoster
import blue.catbird.mls.CircleRosterMember
import blue.catbird.mls.CircleUnapprovedAccount
import blue.catbird.mls.MLSBlobCrypto
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.core.cbor.CidV1
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.security.MessageDigest

@OptIn(ExperimentalCoroutinesApi::class)
class CirclesSecurityHardeningTest {
    private val dispatcher = StandardTestDispatcher()
    private val ownerDid = "did:plc:owner1111111111111111111"
    private val aliceDid = "did:plc:alice2222222222222222222"
    private val bobDid = "did:plc:bob333333333333333333333"
    private val evilDid = "did:plc:evil44444444444444444444"
    private val spaceUri = "at:space/$ownerDid/blue.catbird.circle.encrypted/3l7circ2222aa"
    private val altSpaceUri = "at:space/$evilDid/blue.catbird.circle.encrypted/3l7circ9999zz"
    private val plainSpaceUri = "at:space/$ownerDid/blue.catbird.circle/3l7circ2222aa"
    private val circleId = "3kcircleid22a"

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun m18RequireSuccessRejectsNon2xxAndAccepts2xx() {
        CircleHttpResult(200, byteArrayOf()).requireSuccess()
        CircleHttpResult(204, byteArrayOf()).requireSuccess()
        for (status in listOf(400, 404, 429, 500, 503)) {
            assertTrue("Expected $status to fail", runCatching { CircleHttpResult(status, byteArrayOf()).requireSuccess() }.isFailure)
        }
    }

    @Test
    fun m18RemoveMemberPersistsRemovalBeforeNetworkAndSettlesOnlyAfter2xx() =
        runTest(dispatcher) {
            val events = mutableListOf<String>()
            var removeStatus = 500
            val repo = buildRemovalTestRepo(events) { removeStatus }
            val circle = CircleInfo(spaceUri, "Friends", true, circleId, ownerDid)

            val failed = runCatching { repo.removeMember(ownerDid, circle, aliceDid) }
            assertTrue("HTTP 500 removeMembers must fail", failed.isFailure)
            assertEquals("removeCircleMember:$aliceDid", events.first())
            assertFalse("Removal must NOT settle on non-2xx removal", events.any { it.startsWith("settle:") })

            events.clear()
            removeStatus = 200
            repo.removeMember(ownerDid, circle, aliceDid)
            val removeIdx = events.indexOf("post:com.atproto.memberspace.removeMembers")
            val settleIdx = events.indexOf("settle:$aliceDid")
            assertTrue("Removal must settle ONLY after confirmed 2xx removal", removeIdx in 0 until settleIdx)
        }

    private fun buildRemovalTestRepo(
        events: MutableList<String>,
        removeStatus: () -> Int,
    ): CircleWriteRepository {
        val session =
            CircleBoundSession(
                did = ownerDid,
                checkActive = {},
                postProcedure = { method, _ ->
                    events += "post:$method"
                    if (method == "com.atproto.memberspace.removeMembers") {
                        CircleHttpResult(removeStatus(), byteArrayOf())
                    } else {
                        CircleHttpResult(200, """{"uri":"$spaceUri/blue.catbird.circle.key/000002"}""".encodeToByteArray())
                    }
                },
            ) { method, _ ->
                events += "get:$method"
                when (method) {
                    "com.atproto.memberspace.listMembers" ->
                        CircleHttpResult(200, """{"members":[{"did":"$aliceDid"},{"did":"$bobDid"}]}""".encodeToByteArray())
                    "blue.catbird.circle.getKeys" ->
                        CircleHttpResult(200, """{"latestKeyVersion":1,"keys":[{"keyVersion":1}]}""".encodeToByteArray())
                    "com.atproto.space.getRecord" ->
                        CircleHttpResult(200, """{"value":{"${'$'}type":"blue.catbird.circle.key","keyVersion":2}}""".encodeToByteArray())
                    else -> error("Unexpected GET $method")
                }
            }
        val transport = mockk<CircleReadTransport>()
        every { transport.bind(ownerDid) } returns session
        val client = buildMockClient()
        val removedRoster = sampleRoster(listOf(CircleRosterMember(aliceDid, false, 0uL, 2uL, false, "2026-12-20T00:00:00Z")))
        every { client.removeCircleMember(circleId, aliceDid) } answers {
            events += "removeCircleMember:$aliceDid"
            removedRoster
        }
        every { client.recordCircleKeyVersion(circleId, any()) } returns removedRoster
        every { client.settleCircleMember(circleId, aliceDid, 2uL) } answers {
            events += "settle:$aliceDid"
            removedRoster
        }
        val mls = mockk<MlsSdkManager>()
        every { mls.activeCircleClient(ownerDid) } returns client
        return CircleWriteRepository(
            transport = transport,
            mls = mls,
            searchRepository = mockk(relaxed = true),
            io = dispatcher,
            pinStore = CirclePinStore(InMemoryCirclePinBacking()),
            rosterStore = CircleApprovedRosterStore(InMemoryApprovedRosterBacking()),
            mediaPrep = null,
        )
    }

    @Test
    fun m18RemoveMemberDoesNotSwallowRosterPersistFailure() =
        runTest(dispatcher) {
            val session =
                CircleBoundSession(
                    did = ownerDid,
                    checkActive = {},
                    postProcedure = { _, _ -> error("Network must not run when roster removal write fails") },
                ) { _, _ -> error("Network must not run when roster removal write fails") }
            val transport = mockk<CircleReadTransport>()
            every { transport.bind(ownerDid) } returns session
            val client = buildMockClient()
            every { client.removeCircleMember(circleId, aliceDid) } throws IllegalStateException("CAS write failed")
            val mls = mockk<MlsSdkManager>()
            every { mls.activeCircleClient(ownerDid) } returns client
            val repo = CircleWriteRepository(transport, mls, mockk(relaxed = true), dispatcher)
            val circle = CircleInfo(spaceUri, "Friends", true, circleId, ownerDid)

            val result = runCatching { repo.removeMember(ownerDid, circle, aliceDid) }
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message?.contains("CAS write failed") == true)
        }

    @Test
    fun m18KeyWrapAndGrantAndDeleteRejectFailuresAndExcludeTombstones() =
        runTest(dispatcher) {
            val filtered =
                filterCircleWrapRecipients(
                    rosterDids = listOf(aliceDid, bobDid, evilDid),
                    pendingRemovalDids = setOf(aliceDid),
                    approvedDids = setOf(aliceDid, bobDid),
                )
            assertEquals(listOf(bobDid), filtered)

            val failSession =
                CircleBoundSession(
                    did = ownerDid,
                    checkActive = {},
                    apply = { CircleHttpResult(500, byteArrayOf()) },
                    postProcedure = { _, _ -> CircleHttpResult(502, byteArrayOf()) },
                ) { _, _ -> CircleHttpResult(500, byteArrayOf()) }
            assertTrue(runCatching { CircleKeyOperations.grantMembersOnAcl(failSession, spaceUri, listOf(bobDid)) }.isFailure)

            val transport = mockk<CircleReadTransport>()
            every { transport.bind(ownerDid) } returns failSession
            val repo = CircleWriteRepository(transport, mockk(relaxed = true), mockk(relaxed = true), dispatcher)
            val circle = CircleInfo(spaceUri, "Friends", true, circleId, ownerDid)
            assertTrue(
                runCatching {
                    repo.deletePost(ownerDid, circle, "at://$ownerDid/blue.catbird.circle.post/3l7post2222aa")
                }.isFailure,
            )
        }

    @Test
    fun m19CreateCircleAbortsIfMlsStopsBeforeSubmit() =
        runTest(dispatcher) {
            val auth = mockk<AuthRepository>(relaxed = true)
            every { auth.authState } returns MutableStateFlow<AuthState>(AuthState.Authenticated(ownerDid))
            every { auth.scopeUpgradeVersion } returns MutableStateFlow(0L)
            val readRepo = mockk<CircleReadRepository>()
            coEvery { readRepo.capabilitiesDetail(ownerDid) } returns
                CircleCapabilitiesInfo(CircleAvailability.Available, supportsImages = false, supportsEncryptedPosts = true)
            coEvery { readRepo.list(ownerDid, null) } returns CirclePage(emptyList(), null)
            val writeRepo = mockk<CircleWriteRepository>(relaxed = true)
            val mls = mockk<MlsSdkManager>()
            every { mls.activeCircleClient(ownerDid) } returnsMany listOf(buildMockClient(), buildMockClient(), null)
            val vm =
                CirclesViewModel(
                    repository = readRepo,
                    auth = auth,
                    handle = SavedStateHandle(),
                    writeRepository = writeRepo,
                    mlsSdkManager = mls,
                )
            runCurrent()
            assertTrue(vm.state.value.mlsEncryptionReady)

            var createdSpace: String? = null
            vm.createCircle("Secret", null, emptyList(), expectedEncrypted = true) { createdSpace = it }
            runCurrent()

            assertNull(createdSpace)
            assertNotNull(vm.state.value.actionError)
            assertTrue(
                vm.state.value.actionError
                    .orEmpty()
                    .contains("Encryption status changed"),
            )
            coVerify(exactly = 0) { writeRepo.createCircle(any(), any(), any(), any(), any()) }
        }

    @Test
    fun m11PinStoreRejectsDowngradeAndSpaceSwapButAllowsUpgrade() =
        runTest(dispatcher) {
            val pinStore = CirclePinStore(InMemoryCirclePinBacking())
            val encrypted = CircleInfo(spaceUri, "Friends", true, circleId, ownerDid)
            pinStore.checkAndPin(ownerDid, encrypted)

            val downgraded = CircleInfo(plainSpaceUri, "Friends", false, circleId, ownerDid)
            assertTrue(runCatching { pinStore.checkAndPin(ownerDid, downgraded) }.exceptionOrNull() is CirclePinMismatchException)

            val swapped = CircleInfo(altSpaceUri, "Friends", true, circleId, ownerDid)
            assertTrue(runCatching { pinStore.checkAndPin(ownerDid, swapped) }.exceptionOrNull() is CirclePinMismatchException)

            val sameSpaceDowngraded = CircleInfo(spaceUri, "Friends", false, circleId, ownerDid)
            assertTrue(runCatching { pinStore.checkAndPin(ownerDid, sameSpaceDowngraded) }.exceptionOrNull() is CirclePinMismatchException)

            pinStore.checkAndPin(aliceDid, downgraded)
            val upgraded = pinStore.checkAndPin(aliceDid, encrypted)
            assertNotNull(upgraded)
            assertTrue(upgraded!!.encrypted)
            assertEquals(spaceUri, upgraded.spaceUri)

            var applyCalled = false
            val session =
                CircleBoundSession(
                    did = ownerDid,
                    checkActive = {},
                    apply = {
                        applyCalled = true
                        CircleHttpResult(200, byteArrayOf())
                    },
                ) { _, _ -> CircleHttpResult(200, byteArrayOf()) }
            val transport = mockk<CircleReadTransport>()
            every { transport.bind(ownerDid) } returns session
            val writeRepo =
                CircleWriteRepository(
                    transport = transport,
                    mls = mockk(relaxed = true),
                    searchRepository = mockk(relaxed = true),
                    io = dispatcher,
                    pinStore = pinStore,
                    rosterStore = CircleApprovedRosterStore(InMemoryApprovedRosterBacking()),
                    mediaPrep = null,
                )
            val publishResult = runCatching { writeRepo.publishPost(ownerDid, downgraded, "Oops plaintext") }
            assertTrue(publishResult.exceptionOrNull() is CirclePinMismatchException)
            assertFalse(applyCalled)
        }

    @Test
    fun h2RosterIntersectionExcludesUnexpectedPdsMembersAndWarnsOwner() =
        runTest(dispatcher) {
            val rosterStore = CircleApprovedRosterStore(InMemoryApprovedRosterBacking())
            val unconfirmed = rosterStore.compareWithPds(ownerDid, ownerDid, circleId, listOf(aliceDid, evilDid), emptySet())
            assertTrue(unconfirmed.needsConfirmation)
            assertTrue(unconfirmed.wrapDids.isEmpty())

            rosterStore.recordConfirmed(ownerDid, ownerDid, circleId, listOf(aliceDid))
            val compared = rosterStore.compareWithPds(ownerDid, ownerDid, circleId, listOf(aliceDid, evilDid), emptySet())
            assertFalse(compared.needsConfirmation)
            assertEquals(listOf(aliceDid), compared.wrapDids)
            assertEquals(listOf(evilDid), compared.unexpectedPdsDids)

            val wrapSlot = slot<CircleKeyWrapRequest>()
            val repo = buildH2RosterTestRepo(rosterStore, wrapSlot)
            val circle = CircleInfo(spaceUri, "Friends", true, circleId, ownerDid)

            val members = repo.listMembers(ownerDid, circle)
            assertTrue(members.first { it.did == evilDid }.isUnapprovedOnDevice)
            assertFalse(members.first { it.did == aliceDid }.isUnapprovedOnDevice)

            repo.inviteMembers(ownerDid, circle, listOf(bobDid))
            assertEquals(circleId, wrapSlot.captured.circleId)
            assertTrue(bobDid in wrapSlot.captured.serverMemberDids)
        }

    private fun buildH2RosterTestRepo(
        rosterStore: CircleApprovedRosterStore,
        wrapSlot: io.mockk.CapturingSlot<CircleKeyWrapRequest>,
    ): CircleWriteRepository {
        val client = buildMockClient(wrapSlot)
        val verifiedRoster =
            sampleRoster(
                members = listOf(CircleRosterMember(aliceDid, true, 1uL, 1uL, true, "2026-12-20T00:00:00Z")),
                unapproved = listOf(CircleUnapprovedAccount(evilDid, previouslyRemoved = false, removedAt = null)),
            )
        every { client.circleRoster(circleId, listOf(aliceDid, evilDid), 1uL) } returns verifiedRoster
        every { client.checkCircleKeyRecipient(bobDid) } returns CircleRecipientCheck(canReceiveKey = true, reason = null)
        every { client.approveCircleMember(circleId, bobDid, false) } returns
            CircleApproval(historyFrom = 2uL, needsNewKeyVersion = true, keyVersion = 2uL, seq = 2uL, previouslyRemoved = false)
        every { client.recordCircleKeyVersion(circleId, any()) } returns verifiedRoster
        every { client.settleCircleMember(circleId, bobDid, 2uL) } returns verifiedRoster

        val session =
            CircleBoundSession(
                did = ownerDid,
                checkActive = {},
                postProcedure = { _, _ ->
                    CircleHttpResult(200, """{"uri":"$spaceUri/blue.catbird.circle.key/000002"}""".encodeToByteArray())
                },
            ) { method, _ ->
                when (method) {
                    "com.atproto.memberspace.listMembers" ->
                        CircleHttpResult(200, """{"members":[{"did":"$aliceDid"},{"did":"$evilDid"}]}""".encodeToByteArray())
                    "blue.catbird.circle.getKeys" ->
                        CircleHttpResult(200, """{"latestKeyVersion":1,"keys":[{"keyVersion":1}]}""".encodeToByteArray())
                    "com.atproto.space.getRecord" ->
                        CircleHttpResult(
                            200,
                            """{"value":{"${'$'}type":"blue.catbird.circle.key","keyVersion":2}}""".encodeToByteArray(),
                        )
                    else -> error("Unexpected GET $method")
                }
            }
        val transport = mockk<CircleReadTransport>()
        every { transport.bind(ownerDid) } returns session
        val mls = mockk<MlsSdkManager>()
        every { mls.activeCircleClient(ownerDid) } returns client
        val searchRepo = mockk<SearchRepository>()
        coEvery { searchRepo.getProfiles(any()) } returns Result.success(emptyList())
        return CircleWriteRepository(
            transport = transport,
            mls = mls,
            searchRepository = searchRepo,
            io = dispatcher,
            pinStore = CirclePinStore(InMemoryCirclePinBacking()),
            rosterStore = rosterStore,
            mediaPrep = null,
        )
    }

    @Test
    fun encryptedAndPlaintextPhotoUploadsMatchWireFormatAndZeroBuffers() =
        runTest(dispatcher) {
            val uploadedMimeTypes = mutableListOf<String>()
            val sealSlot = slot<CirclePostSealRequest>()
            val applyWritesBodies = mutableListOf<String>()
            val repo = buildMediaUploadTestRepo(uploadedMimeTypes, applyWritesBodies, sealSlot)

            val jpegCopy = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
            val encCircle = CircleInfo(spaceUri, "Photos", true, circleId, ownerDid)
            repo.publishPost(ownerDid, encCircle, "", attachments = listOf(PreparedCircleImage(jpegCopy, 800, 600, "Sunset over bay")))

            assertEquals(listOf("application/octet-stream"), uploadedMimeTypes)
            assertTrue("Plaintext JPEG buffer must be zeroed after upload", jpegCopy.all { it == 0.toByte() })
            assertEquals(1, sealSlot.captured.attachmentsJson.size)
            val mediaEntry =
                Json
                    .parseToJsonElement(sealSlot.captured.payloadJson)
                    .jsonObject["media"]!!
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals("image/jpeg", mediaEntry["mime_type"]!!.jsonPrimitive.content)
            assertEquals("Sunset over bay", mediaEntry["alt"]!!.jsonPrimitive.content)
            assertEquals(800, mediaEntry["width"]!!.jsonPrimitive.int)
            assertEquals(600, mediaEntry["height"]!!.jsonPrimitive.int)
            assertEquals(32, mediaEntry["key"]!!.jsonArray.size)
            assertEquals(12, mediaEntry["iv"]!!.jsonArray.size)
            assertEquals(64, mediaEntry["sha256"]!!.jsonPrimitive.content.length)

            uploadedMimeTypes.clear()
            applyWritesBodies.clear()
            val plainCircle = CircleInfo(plainSpaceUri, "Public-ish", false, "3kplainid222a", ownerDid)
            val plainImg = PreparedCircleImage(byteArrayOf(1, 2, 3, 4), 400, 300, "River")
            repo.publishPost(ownerDid, plainCircle, "Hi", attachments = listOf(plainImg))
            assertEquals(listOf("image/jpeg"), uploadedMimeTypes)
            val embed =
                Json
                    .parseToJsonElement(applyWritesBodies.single())
                    .jsonObject["writes"]!!
                    .jsonArray
                    .single()
                    .jsonObject["value"]!!
                    .jsonObject["embed"]!!
                    .jsonObject
            assertEquals("app.bsky.embed.images", embed["\$type"]!!.jsonPrimitive.content)
            val imageAlt =
                embed["images"]!!
                    .jsonArray
                    .single()
                    .jsonObject["alt"]!!
                    .jsonPrimitive
                    .content
            assertEquals("River", imageAlt)
            assertEquals(64, MLSBlobCrypto.bytesToHex(MessageDigest.getInstance("SHA-256").digest(byteArrayOf(1))).length)

            val badEnvelope =
                """{"${'$'}type":"blue.catbird.circle.post","circleId":"$circleId","keyVersion":1,""" +
                    """"createdAt":"2026-12-20T00:00:00Z","ciphertext":"AA==","sig":"BB==","attachments":[]}"""
            assertTrue(
                runCatching {
                    CircleRawSplice.verifySealedPostEnvelope(badEnvelope, "2026-12-20T00:00:00Z", 1uL, expectedAttachmentCount = 1)
                }.isFailure,
            )
        }

    private fun buildMediaUploadTestRepo(
        uploadedMimeTypes: MutableList<String>,
        applyWritesBodies: MutableList<String>,
        sealSlot: io.mockk.CapturingSlot<CirclePostSealRequest>,
    ): CircleWriteRepository {
        val session =
            CircleBoundSession(
                did = ownerDid,
                checkActive = {},
                apply = { body ->
                    applyWritesBodies += body
                    val okJson =
                        """{"results":[{"${'$'}type":"com.atproto.space.applyWrites#createResult",""" +
                            """"uri":"at://$ownerDid/blue.catbird.circle.post/3l7post2222aa"}]}"""
                    CircleHttpResult(200, okJson.encodeToByteArray())
                },
                upload = { bytes, mimeType ->
                    uploadedMimeTypes += mimeType
                    val cid = CidV1.forRaw(bytes).toString()
                    val blob =
                        """{"blob":{"${'$'}type":"blob","ref":{"${'$'}link":"$cid"},"mimeType":"$mimeType","size":${bytes.size}}}"""
                    CircleHttpResult(200, blob.encodeToByteArray())
                },
            ) { method, _ ->
                when (method) {
                    "blue.catbird.circle.getKeys" ->
                        CircleHttpResult(
                            200,
                            """{"latestKeyVersion":1,"keys":[{"keyVersion":1,"record":{"${'$'}type":"blue.catbird.circle.key"}}]}"""
                                .encodeToByteArray(),
                        )
                    else -> error("Unexpected GET $method")
                }
            }
        val transport = mockk<CircleReadTransport>()
        every { transport.bind(ownerDid) } returns session
        val mls = mockk<MlsSdkManager>()
        every { mls.activeCircleClient(ownerDid) } returns buildMockClient(sealSlot = sealSlot)
        return CircleWriteRepository(transport, mls, mockk(relaxed = true), dispatcher)
    }

    private fun sampleRoster(
        members: List<CircleRosterMember>,
        unapproved: List<CircleUnapprovedAccount> = emptyList(),
    ): CircleRoster =
        CircleRoster(
            circleId = circleId,
            needsConfirmation = null,
            members = members,
            newMembersSeeHistory = true,
            currentKeyVersion = 1uL,
            needsNewKeyVersion = false,
            uncommittedKeyVersion = null,
            unrecordedKeyVersion = null,
            askOwnerToReplaceKey = false,
            confirmedAt = "2026-12-20T00:00:00Z",
            unapproved = unapproved,
            missing = emptyList(),
        )

    private fun buildMockClient(
        wrapSlot: io.mockk.CapturingSlot<CircleKeyWrapRequest>? = null,
        sealSlot: io.mockk.CapturingSlot<CirclePostSealRequest>? = null,
    ): CatbirdMlsClient {
        val client = mockk<CatbirdMlsClient>()
        every { client.circleKeyGenerate() } returns ByteArray(32) { 5 }
        every { client.circleKeyWrap(if (wrapSlot != null) capture(wrapSlot) else any(), any()) } answers {
            CircleKeyWrapResult(
                recordJson = """{"${'$'}type":"blue.catbird.circle.key","keyVersion":2}""",
                rkey = "000002",
                keyVersion = 2uL,
                createsVersion = true,
                recipientDids = listOf(aliceDid, bobDid),
                unapproved = emptyList(),
                missing = emptyList(),
                excludedDids = emptyList(),
                excludedReasons = emptyList(),
            )
        }
        every { client.circleKeyOpen(any(), spaceUri, ownerDid) } returns
            CircleKeyOpenResult(circleKey = ByteArray(32) { 7 }, circleId = circleId, keyVersion = 1uL)
        every { client.circlePostSeal(if (sealSlot != null) capture(sealSlot) else any()) } answers {
            val req = firstArg<CirclePostSealRequest>()
            val attJson = req.attachmentsJson.joinToString(prefix = "[", postfix = "]", separator = ",")
            """{"${'$'}type":"blue.catbird.circle.post","circleId":"$circleId","keyVersion":${req.keyVersion},""" +
                """"createdAt":"${req.createdAt}","ciphertext":"AA==","sig":"BB==","authorEpochHead":{"${'$'}bytes":"CC=="},""" +
                """"attachments":$attJson}"""
        }
        return client
    }
}
