package blue.catbird.feature.circles.ui

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ReportSubject
import blue.catbird.feature.circles.data.CircleAvailability
import blue.catbird.feature.circles.data.CircleBoundSession
import blue.catbird.feature.circles.data.CircleCapabilitiesInfo
import blue.catbird.feature.circles.data.CircleHttpResult
import blue.catbird.feature.circles.data.CircleInfo
import blue.catbird.feature.circles.data.CirclePage
import blue.catbird.feature.circles.data.CirclePostItem
import blue.catbird.feature.circles.data.CircleRawSplice
import blue.catbird.feature.circles.data.CircleReadRepository
import blue.catbird.feature.circles.data.CircleReadTransport
import blue.catbird.feature.circles.data.CircleReportReason
import blue.catbird.feature.circles.data.CircleWriteRepository
import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.CircleKeyOpenResult
import blue.catbird.mls.CircleKeyWrapResult
import blue.catbird.mls.CircleRoster
import blue.catbird.mls.CircleRosterMember
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MlsSdkManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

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
            val session = buildFakeWriteSession(procedures, writes)
            val transport = mockk<CircleReadTransport>()
            every { transport.bind(ownerDid) } returns session
            val client = buildMockCircleMlsClient()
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

    private fun buildFakeWriteSession(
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

    private fun buildMockCircleMlsClient(): CatbirdMlsClient {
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

    @Test
    fun circleModerationRoutesReportsToFirstPartyCatbirdLabelerAndBlocksLeaveMlsChats() =
        runTest(dispatcher) {
            val auth = buildMockCirclesAuth()
            val samplePost = sampleCirclePost()
            val item = CirclePostItem(uri = samplePost.uri, post = samplePost, unavailableReason = null)
            val readRepo = buildMockCirclesReadRepo(item)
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

    private fun sampleCirclePost(): FeedPost =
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

    private fun buildMockCirclesAuth(): AuthRepository {
        val auth = mockk<AuthRepository>(relaxed = true)
        every { auth.authState } returns MutableStateFlow<AuthState>(AuthState.Authenticated(ownerDid))
        every { auth.scopeUpgradeVersion } returns MutableStateFlow(0L)
        coEvery { auth.hasGatewayScopes(any(), ownerDid) } returns false
        coEvery { auth.beginGatewayScopeUpgrade(any()) } returns
            Result.success("https://api.catbird.blue/oauth/authorize?upgrade=1")
        return auth
    }

    private fun buildMockCirclesReadRepo(item: CirclePostItem): CircleReadRepository {
        val readRepo = mockk<CircleReadRepository>()
        coEvery { readRepo.capabilitiesDetail(ownerDid) } returns
            CircleCapabilitiesInfo(CircleAvailability.Available, supportsImages = false)
        coEvery { readRepo.list(ownerDid, null) } returns
            CirclePage(listOf(CircleInfo(spaceUri, "Close Friends", true, circleId, ownerDid)), null)
        coEvery { readRepo.feed(ownerDid, spaceUri, null) } returns CirclePage(listOf(item), null)
        return readRepo
    }
}
