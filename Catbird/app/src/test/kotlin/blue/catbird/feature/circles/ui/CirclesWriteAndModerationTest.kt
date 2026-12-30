package blue.catbird.feature.circles.ui

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ReportSubject
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.feature.circles.data.CircleAvailability
import blue.catbird.feature.circles.data.CircleBoundSession
import blue.catbird.feature.circles.data.CircleCapabilitiesInfo
import blue.catbird.feature.circles.data.CircleEligibilityStatus
import blue.catbird.feature.circles.data.CircleHttpResult
import blue.catbird.feature.circles.data.CircleInfo
import blue.catbird.feature.circles.data.CircleMemberProfile
import blue.catbird.feature.circles.data.CirclePage
import blue.catbird.feature.circles.data.CirclePostItem
import blue.catbird.feature.circles.data.CircleRawJson
import blue.catbird.feature.circles.data.CircleRawSplice
import blue.catbird.feature.circles.data.CircleReadRepository
import blue.catbird.feature.circles.data.CircleReadTransport
import blue.catbird.feature.circles.data.CircleReportReason
import blue.catbird.feature.circles.data.CircleWriteRepository
import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.CircleKeyOpenResult
import blue.catbird.mls.CircleKeyWrapResult
import blue.catbird.mls.CircleRecipientCheck
import blue.catbird.mls.CircleRoster
import blue.catbird.mls.CircleRosterMember
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MlsSdkManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class CirclesWriteAndModerationTest {
    private val dispatcher = StandardTestDispatcher()
    private val ownerDid = "did:plc:owner1111111111111111111"
    private val peerDid = "did:plc:peer22222222222222222222"
    private val spaceUri = "at:space/$ownerDid/blue.catbird.circle.encrypted/3l7circ2222aa"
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
    fun rawSplicePreservesFfiBytesAndRejectsUnexpectedEnvelopeCleartext() {
        val rawRecord = """{"${'$'}type":"blue.catbird.circle.key","keyVersion":1,"sender":{"epochNumber":4}}"""
        val spliced =
            CircleRawSplice.buildRawPutRecordBody(
                space = spaceUri,
                repo = ownerDid,
                collection = "blue.catbird.circle.key",
                rkey = "000001",
                rawRecordJson = rawRecord,
            )
        assertTrue("FFI JSON must remain verbatim inside record field", spliced.endsWith(",\"record\":$rawRecord}"))

        val validPost =
            """{"${'$'}type":"blue.catbird.circle.post","circleId":"$circleId","keyVersion":2,"createdAt":"2026-12-13T12:00:00Z","ciphertext":"AA==","sig":"BB==","authorEpochHead":{"${'$'}bytes":"CC=="}}"""
        CircleRawSplice.verifySealedPostEnvelope(validPost, "2026-12-13T12:00:00Z", 2uL)

        val leakedCleartextPost =
            """{"${'$'}type":"blue.catbird.circle.post","circleId":"$circleId","keyVersion":2,"createdAt":"2026-12-13T12:00:00Z","text":"leaked"}"""
        assertTrue(
            runCatching {
                CircleRawSplice.verifySealedPostEnvelope(leakedCleartextPost, "2026-12-13T12:00:00Z", 2uL)
            }.isFailure,
        )
    }

    @Test
    fun writeRepositoryRotatesKeyBeforeRemovingMemberAndSealsPosts() =
        runTest(dispatcher) {
            val procedures = mutableListOf<Pair<String, String>>()
            val writes = mutableListOf<String>()
            val session = CirclesTestFixtures.buildFakeWriteSession(ownerDid, peerDid, spaceUri, procedures, writes)
            val transport = mockk<CircleReadTransport>()
            every { transport.bind(ownerDid) } returns session
            val client = CirclesTestFixtures.buildMockCircleMlsClient(ownerDid, peerDid, spaceUri, circleId)
            val mls = mockk<MlsSdkManager>(relaxed = true)
            every { mls.activeCircleClient(ownerDid) } returns client
            val search = mockk<SearchRepository>(relaxed = true)
            val repo = CircleWriteRepository(transport, mls, search, dispatcher)
            val circle =
                CircleInfo(
                    space = spaceUri,
                    name = "Close Friends",
                    encrypted = true,
                    circleId = circleId,
                    ownerDid = ownerDid,
                )

            repo.removeMember(ownerDid, circle, peerDid)
            assertEquals(
                listOf("com.atproto.space.putRecord", "com.atproto.memberspace.removeMembers"),
                procedures.map { it.first },
            )

            val uri = repo.publishPost(ownerDid, circle, "Secret hello")
            assertEquals("at://$ownerDid/blue.catbird.circle.post/3l7post2222aa", uri)
            assertEquals(1, writes.size)
            assertFalse(
                "Sealed applyWrites body must never carry plaintext post body",
                writes.single().contains("Secret hello"),
            )
        }

    @Test
    fun circleModerationRoutesReportsToFirstPartyCatbirdLabelerAndBlocksLeaveMlsChats() =
        runTest(dispatcher) {
            val auth = CirclesTestFixtures.buildMockCirclesAuth(ownerDid)
            val samplePost = CirclesTestFixtures.sampleCirclePost(peerDid)
            val item = CirclePostItem(uri = samplePost.uri, post = samplePost, unavailableReason = null)
            val readRepo = CirclesTestFixtures.buildMockCirclesReadRepo(ownerDid, spaceUri, circleId, item)
            val moderationRepo = mockk<ModerationRepository>()
            coEvery { moderationRepo.createReport(any<String>(), any(), any(), any()) } returns Result.success(Unit)
            val blockCoord = mockk<MLSBlockCoordinator>(relaxed = true)

            val vm =
                CirclesViewModel(
                    repository = readRepo,
                    auth = auth,
                    handle = SavedStateHandle(mapOf("space" to spaceUri)),
                    writeRepository = mockk(relaxed = true),
                    moderationRepository = moderationRepo,
                    blockCoordinator = blockCoord,
                    mlsSdkManager = mockk(relaxed = true),
                )
            runCurrent()

            vm.requestEnableCircles()
            runCurrent()
            assertEquals("https://api.catbird.blue/oauth/authorize?upgrade=1", vm.state.value.pendingAuthUrl)

            vm.moderateCircleItem(
                item = item,
                authorDid = peerDid,
                action = CircleModerationAction.Report(CircleReportReason.Abuse, reportMemberOnly = false),
            )
            runCurrent()
            coVerify {
                moderationRepo.createReport(
                    reasonType = "com.atproto.moderation.defs#reasonRude",
                    subject = ReportSubject.Post(samplePost.uri, samplePost.cid),
                    reason = "Catbird Circle report. Circle: $spaceUri",
                    labelerDid = "did:web:api.catbird.blue#atproto_labeler",
                )
            }

            vm.moderateCircleItem(item, peerDid, CircleModerationAction.Block)
            runCurrent()
            coVerify(exactly = 1) { blockCoord.block(peerDid) }
            assertTrue(
                "Blocked member's posts must be immediately concealed",
                vm.state.value.posts
                    .isEmpty(),
            )
        }

    @Test
    fun searchCandidatesDebouncesRapidKeystrokesAndCancelsOnBlank() =
        runTest(dispatcher) {
            val search = mockk<SearchRepository>()
            coEvery { search.searchActorsTypeahead("abcdef", 15) } returns
                Result.success(listOf(TypeaheadProfile(peerDid, "abcdef.bsky.social", "Alice", null)))
            val transport = CirclesTestFixtures.buildEligibleTransport(peerDid)
            val mls = mockk<MlsSdkManager>(relaxed = true)
            val repo = CircleWriteRepository(transport, mls, search, dispatcher)
            val vm = CirclesTestFixtures.buildSearchViewModel(ownerDid, spaceUri, circleId, repo)
            runCurrent()

            listOf("a", "ab", "abc", "abcd", "abcde", "abcdef").forEach { prefix ->
                vm.searchCandidates(prefix)
                advanceTimeBy(50L)
            }
            coVerify(exactly = 0) { search.searchActorsTypeahead(any(), any()) }

            advanceTimeBy(300L)
            runCurrent()
            coVerify(exactly = 1) { search.searchActorsTypeahead("abcdef", 15) }
            assertEquals(1, vm.state.value.candidateResults.size)

            vm.searchCandidates("xyz")
            advanceTimeBy(100L)
            vm.searchCandidates("   ")
            advanceTimeBy(300L)
            runCurrent()
            coVerify(exactly = 0) { search.searchActorsTypeahead("xyz", any()) }
            val afterBlank = vm.state.value.candidateResults
            assertTrue(afterBlank.isEmpty())
        }

    @Test
    fun searchCandidatesPublishesRawResultsImmediatelyAndUpdatesProgressively() =
        runTest(dispatcher) {
            val gateA = CompletableDeferred<Unit>()
            val gateB = CompletableDeferred<Unit>()
            val candA = CircleMemberProfile("did:plc:candaaaaaaaaaaaaaaaa", "candA.bsky.social")
            val candB = CircleMemberProfile("did:plc:candbbbbbbbbbbbbbbbb", "candB.bsky.social")
            val writer = mockk<CircleWriteRepository>(relaxed = true)
            coEvery { writer.searchCandidates(ownerDid, "cand", emptySet()) } returns listOf(candA, candB)
            coEvery { writer.checkPeerEligibility(ownerDid, match { it.did == candA.did }, false) } coAnswers {
                gateA.await()
                candA.copy(eligibilityStatus = CircleEligibilityStatus.Preliminary)
            }
            coEvery { writer.checkPeerEligibility(ownerDid, match { it.did == candB.did }, false) } coAnswers {
                gateB.await()
                candB.copy(
                    hasChatDevice = false,
                    eligibilityNote = "No active encrypted chat device published.",
                    eligibilityStatus = CircleEligibilityStatus.Ineligible,
                )
            }
            val vm = CirclesTestFixtures.buildSearchViewModel(ownerDid, spaceUri, circleId, writer)
            runCurrent()

            vm.searchCandidates("cand", requireEncrypted = true)
            advanceTimeBy(300L)
            runCurrent()

            assertFalse(vm.state.value.searchingCandidates)
            val initial = vm.state.value.candidateResults
            assertEquals(2, initial.size)
            assertTrue(initial.all { it.eligibilityStatus == CircleEligibilityStatus.Checking })
            assertTrue(initial.none { it.isEncryptedEligible })

            gateA.complete(Unit)
            runCurrent()
            val afterFirst = vm.state.value.candidateResults
            assertEquals(CircleEligibilityStatus.Preliminary, afterFirst[0].eligibilityStatus)
            assertTrue(afterFirst[0].isEncryptedSelectable)
            assertFalse(afterFirst[0].isEncryptedEligible)
            assertEquals(CircleEligibilityStatus.Checking, afterFirst[1].eligibilityStatus)

            gateB.complete(Unit)
            runCurrent()
            val afterSecond = vm.state.value.candidateResults
            assertEquals(CircleEligibilityStatus.Ineligible, afterSecond[1].eligibilityStatus)
            assertFalse(afterSecond[1].isEncryptedEligible)
        }

    @Test
    fun searchCandidatesBoundsConcurrencyAndIgnoresSupersededResults() =
        runTest(dispatcher) {
            val active = AtomicInteger(0)
            val maxActive = AtomicInteger(0)
            val gates = List(10) { CompletableDeferred<Unit>() }
            val candidates = List(10) { idx -> CircleMemberProfile("did:plc:user$idx", "user$idx.bsky.social") }
            val writer = mockk<CircleWriteRepository>(relaxed = true)
            coEvery { writer.searchCandidates(ownerDid, "user", emptySet()) } returns candidates
            coEvery { writer.searchCandidates(ownerDid, "next", emptySet()) } returns
                listOf(CircleMemberProfile(peerDid, "peer.bsky.social"))
            coEvery { writer.checkPeerEligibility(ownerDid, any(), false) } coAnswers {
                val cand = secondArg<CircleMemberProfile>()
                val current = active.incrementAndGet()
                maxActive.accumulateAndGet(current, ::maxOf)
                val idx = cand.did.removePrefix("did:plc:user").toIntOrNull()
                try {
                    if (idx != null) gates[idx].await()
                    cand.copy(eligibilityStatus = CircleEligibilityStatus.Preliminary)
                } finally {
                    active.decrementAndGet()
                }
            }
            val vm = CirclesTestFixtures.buildSearchViewModel(ownerDid, spaceUri, circleId, writer)
            runCurrent()

            vm.searchCandidates("user")
            advanceTimeBy(300L)
            runCurrent()
            assertEquals(4, maxActive.get())
            assertEquals(4, active.get())

            gates.take(4).forEach { it.complete(Unit) }
            runCurrent()
            assertEquals(4, maxActive.get())

            vm.searchCandidates("next")
            gates.drop(4).forEach { it.complete(Unit) }
            advanceTimeBy(300L)
            runCurrent()
            val finalResults = vm.state.value.candidateResults
            assertEquals(listOf(peerDid), finalResults.map { it.did })
        }

    @Test
    fun searchCandidatesSkipsEligibilityWhenEncryptionNotRequired() =
        runTest(dispatcher) {
            val writer = mockk<CircleWriteRepository>(relaxed = true)
            coEvery { writer.searchCandidates(ownerDid, "open", emptySet()) } returns
                listOf(CircleMemberProfile(peerDid, "open.bsky.social", eligibilityStatus = CircleEligibilityStatus.Checking))
            val vm = CirclesTestFixtures.buildSearchViewModel(ownerDid, spaceUri, circleId, writer)
            runCurrent()

            vm.searchCandidates("open", requireEncrypted = false)
            advanceTimeBy(300L)
            runCurrent()

            val openResults = vm.state.value.candidateResults
            assertEquals(listOf(peerDid), openResults.map { it.did })
            coVerify(exactly = 0) { writer.checkPeerEligibility(any(), any(), any()) }
        }

    @Test
    fun checkPeerEligibilityParallelizesPdsLookupsCachesAndClearsOnAccountSwitch() =
        runTest(dispatcher) {
            val pds = "https://pds.example".toHttpUrl()
            val mailboxStarted = CompletableDeferred<Unit>()
            val deviceStarted = CompletableDeferred<Unit>()
            val transport = mockk<CircleReadTransport>(relaxed = true)
            coEvery { transport.authorPds(peerDid) } returns pds
            coEvery { transport.mailboxRecord(peerDid, pds, "self") } coAnswers {
                mailboxStarted.complete(Unit)
                deviceStarted.await()
                CircleRawJson.parse("""{"ok":true}""".encodeToByteArray())
            }
            coEvery { transport.hasPublishedCollectionRecords(peerDid, pds, "blue.catbird.chat.device") } coAnswers {
                deviceStarted.complete(Unit)
                mailboxStarted.await()
                true
            }
            val client = mockk<CatbirdMlsClient>(relaxed = true)
            val mls = mockk<MlsSdkManager>(relaxed = true)
            every { mls.activeCircleClient(any()) } returns client
            val repo = CircleWriteRepository(transport, mls, mockk(relaxed = true), dispatcher)
            val candidate = CircleMemberProfile(peerDid, "peer.bsky.social", eligibilityStatus = CircleEligibilityStatus.Checking)

            val first = async { repo.checkPeerEligibility(ownerDid, candidate) }
            val second = async { repo.checkPeerEligibility(ownerDid, candidate) }
            val resolved = first.await()
            assertEquals(CircleEligibilityStatus.Preliminary, resolved.eligibilityStatus)
            assertTrue(resolved.isEncryptedSelectable)
            assertFalse(resolved.isEncryptedEligible)
            assertEquals(resolved, second.await())
            assertTrue(repo.checkPeerEligibility(ownerDid, candidate).isEncryptedSelectable)

            coVerify(exactly = 1) { transport.authorPds(peerDid) }
            coVerify(exactly = 1) { transport.mailboxRecord(peerDid, pds, "self") }
            coVerify(exactly = 1) { transport.hasPublishedCollectionRecords(peerDid, pds, "blue.catbird.chat.device") }
            verify(exactly = 0) { client.checkCircleKeyRecipient(any()) }
            verify(exactly = 0) { client.circleKeyWrap(any(), any()) }

            repo.checkPeerEligibility("did:plc:otheraccount999999999", candidate)
            coVerify(exactly = 2) { transport.authorPds(peerDid) }
        }

    @Test
    fun onSelectKeyWrapVerificationRunsAfreshPerSelectionAndRejectsIneligibleCandidate() =
        runTest(dispatcher) {
            val transport = CirclesTestFixtures.buildEligibleTransport(peerDid)
            val client = mockk<CatbirdMlsClient>(relaxed = true)
            every { client.checkCircleKeyRecipient(peerDid) } returns
                CircleRecipientCheck(canReceiveKey = false, reason = "Missing key package")
            val mls = mockk<MlsSdkManager>(relaxed = true)
            every { mls.activeCircleClient(ownerDid) } returns client
            val search = mockk<SearchRepository>()
            coEvery { search.searchActorsTypeahead("peer", 15) } returns
                Result.success(listOf(TypeaheadProfile(peerDid, "peer.bsky.social", "Peer", null)))
            val repo = CircleWriteRepository(transport, mls, search, dispatcher)
            val vm = CirclesTestFixtures.buildSearchViewModel(ownerDid, spaceUri, circleId, repo)
            runCurrent()

            vm.searchCandidates("peer", requireEncrypted = true)
            advanceTimeBy(300L)
            runCurrent()
            val results = vm.state.value.candidateResults
            val candidate = results.single()
            assertEquals(CircleEligibilityStatus.Preliminary, candidate.eligibilityStatus)
            assertTrue(candidate.isEncryptedSelectable)
            assertFalse(candidate.isEncryptedEligible)
            verify(exactly = 0) { client.checkCircleKeyRecipient(any()) }

            var selectedCalled = false
            vm.verifyCandidate(candidate) { selectedCalled = true }
            runCurrent()
            assertFalse(selectedCalled)
            val updatedResults = vm.state.value.candidateResults
            val updated = updatedResults.single()
            assertEquals(CircleEligibilityStatus.Ineligible, updated.eligibilityStatus)
            assertEquals("Encrypted key check: Missing key package", updated.eligibilityNote)
            assertFalse(updated.isEncryptedSelectable)
            assertFalse(updated.isEncryptedEligible)

            repo.checkPeerEligibility(ownerDid, candidate, verifyKeyWrap = true)
            verify(exactly = 2) { client.checkCircleKeyRecipient(peerDid) }
            coVerify(exactly = 1) { transport.authorPds(peerDid) }
        }
}

private object CirclesTestFixtures {
    fun buildSearchViewModel(
        ownerDid: String,
        spaceUri: String,
        circleId: String,
        writeRepository: CircleWriteRepository,
    ): CirclesViewModel {
        val auth = buildMockCirclesAuth(ownerDid)
        val item = CirclePostItem(uri = "at://$ownerDid/blue.catbird.circle.post/3l7post2222aa", post = null, unavailableReason = null)
        val readRepo = buildMockCirclesReadRepo(ownerDid, spaceUri, circleId, item)
        return CirclesViewModel(
            repository = readRepo,
            auth = auth,
            handle = SavedStateHandle(mapOf("space" to spaceUri)),
            writeRepository = writeRepository,
            moderationRepository = mockk(relaxed = true),
            blockCoordinator = mockk(relaxed = true),
            mlsSdkManager = mockk(relaxed = true),
        )
    }

    fun buildEligibleTransport(peerDid: String): CircleReadTransport {
        val pds = "https://pds.example".toHttpUrl()
        val transport = mockk<CircleReadTransport>(relaxed = true)
        coEvery { transport.authorPds(peerDid) } returns pds
        coEvery { transport.mailboxRecord(peerDid, pds, "self") } returns CircleRawJson.parse("""{"ok":true}""".encodeToByteArray())
        coEvery { transport.hasPublishedCollectionRecords(peerDid, pds, "blue.catbird.chat.device") } returns true
        return transport
    }

    fun buildFakeWriteSession(
        ownerDid: String,
        peerDid: String,
        spaceUri: String,
        procedures: MutableList<Pair<String, String>>,
        writes: MutableList<String>,
    ): CircleBoundSession =
        CircleBoundSession(
            did = ownerDid,
            checkActive = {},
            apply = { body ->
                writes += body
                val okJson =
                    """{"results":[{"${'$'}type":"com.atproto.space.applyWrites#createResult",""" +
                        """"uri":"at://$ownerDid/blue.catbird.circle.post/3l7post2222aa"}]}"""
                CircleHttpResult(200, okJson.encodeToByteArray())
            },
            postProcedure = { method, body ->
                procedures += method to body
                CircleHttpResult(200, """{"uri":"$spaceUri/blue.catbird.circle.key/000002"}""".encodeToByteArray())
            },
        ) { method, _ ->
            when (method) {
                "com.atproto.memberspace.listMembers" -> {
                    val body = """{"members":[{"did":"$peerDid","read":true,"write":true}]}"""
                    CircleHttpResult(200, body.encodeToByteArray())
                }
                "blue.catbird.circle.getKeys" -> {
                    val body = """{"latestKeyVersion":2,"keys":[{"keyVersion":2,"record":{"${'$'}type":"blue.catbird.circle.key"}}]}"""
                    CircleHttpResult(200, body.encodeToByteArray())
                }
                "com.atproto.space.getRecord" -> {
                    val body =
                        """{"uri":"$spaceUri/blue.catbird.circle.key/000002",""" +
                            """"value":{"${'$'}type":"blue.catbird.circle.key","keyVersion":2}}"""
                    CircleHttpResult(200, body.encodeToByteArray())
                }
                else -> error("Unexpected GET $method")
            }
        }

    fun buildMockCircleMlsClient(
        ownerDid: String,
        peerDid: String,
        spaceUri: String,
        circleId: String,
    ): CatbirdMlsClient {
        val client = mockk<CatbirdMlsClient>()
        every { client.circleKeyGenerate() } returns ByteArray(32) { 9 }
        val removedRoster =
            CircleRoster(
                circleId = circleId,
                needsConfirmation = null,
                members =
                    listOf(
                        CircleRosterMember(
                            peerDid,
                            approved = false,
                            historyFrom = 0uL,
                            seq = 2uL,
                            settled = false,
                            decidedAt = "2026-12-13T12:00:00Z",
                        ),
                    ),
                newMembersSeeHistory = true,
                currentKeyVersion = 2uL,
                needsNewKeyVersion = true,
                uncommittedKeyVersion = null,
                unrecordedKeyVersion = null,
                askOwnerToReplaceKey = false,
                confirmedAt = "2026-12-13T10:00:00Z",
                unapproved = emptyList(),
                missing = emptyList(),
            )
        every { client.removeCircleMember(circleId, peerDid) } returns removedRoster
        every { client.recordCircleKeyVersion(circleId, any()) } returns removedRoster
        every { client.settleCircleMember(circleId, peerDid, 2uL) } returns removedRoster
        every { client.circleKeyWrap(any(), any()) } answers {
            val req = firstArg<blue.catbird.mls.CircleKeyWrapRequest>()
            assertFalse("Removed member must be excluded from rotated key wrap", peerDid in req.serverMemberDids)
            CircleKeyWrapResult(
                recordJson = """{"${'$'}type":"blue.catbird.circle.key","keyVersion":2}""",
                rkey = "000002",
                keyVersion = 2uL,
                createsVersion = true,
                recipientDids = emptyList(),
                unapproved = emptyList(),
                missing = emptyList(),
                excludedDids = emptyList(),
                excludedReasons = emptyList(),
            )
        }
        every { client.circleKeyOpen(any(), spaceUri, ownerDid) } returns
            CircleKeyOpenResult(circleKey = ByteArray(32) { 7 }, circleId = circleId, keyVersion = 2uL)
        every { client.circlePostSeal(any()) } answers {
            val req = firstArg<blue.catbird.mls.CirclePostSealRequest>()
            """{"${'$'}type":"blue.catbird.circle.post","circleId":"$circleId","keyVersion":${req.keyVersion},""" +
                """"createdAt":"${req.createdAt}","ciphertext":"AA==","sig":"BB==","authorEpochHead":{"${'$'}bytes":"CC=="}}"""
        }
        return client
    }

    fun sampleCirclePost(peerDid: String): FeedPost =
        FeedPost(
            uri = "at://$peerDid/blue.catbird.circle.post/3l7post2222aa",
            cid = "bafyreicirclepostcid",
            author = FeedAuthor(peerDid, "peer.bsky.social", "Peer", null),
            text = "Encrypted note",
            indexedAt = "2026-12-13T12:00:00Z",
            replyCount = 0,
            repostCount = 0,
            likeCount = 0,
            quoteCount = 0,
            isLiked = false,
            isReposted = false,
            isBookmarked = false,
            likeUri = null,
            repostUri = null,
            embed = null,
            reason = null,
            reply = null,
        )

    fun buildMockCirclesAuth(ownerDid: String): AuthRepository {
        val auth = mockk<AuthRepository>(relaxed = true)
        every { auth.authState } returns MutableStateFlow<AuthState>(AuthState.Authenticated(ownerDid))
        every { auth.scopeUpgradeVersion } returns MutableStateFlow(0L)
        coEvery { auth.hasGatewayScopes(any(), ownerDid) } returns false
        coEvery { auth.beginGatewayScopeUpgrade(any()) } returns
            Result.success("https://api.catbird.blue/oauth/authorize?upgrade=1")
        return auth
    }

    fun buildMockCirclesReadRepo(
        ownerDid: String,
        spaceUri: String,
        circleId: String,
        item: CirclePostItem,
    ): CircleReadRepository {
        val readRepo = mockk<CircleReadRepository>()
        coEvery { readRepo.capabilitiesDetail(ownerDid) } returns
            CircleCapabilitiesInfo(CircleAvailability.Available, supportsImages = false)
        coEvery { readRepo.list(ownerDid, null) } returns
            CirclePage(listOf(CircleInfo(spaceUri, "Close Friends", true, circleId, ownerDid)), null)
        coEvery { readRepo.feed(ownerDid, spaceUri, null) } returns CirclePage(listOf(item), null)
        return readRepo
    }
}
