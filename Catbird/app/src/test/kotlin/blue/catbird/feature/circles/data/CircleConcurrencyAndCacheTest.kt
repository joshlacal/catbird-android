package blue.catbird.feature.circles.data

import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.CircleKeyOpenResult
import blue.catbird.mls.MlsSdkManager
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.services.moderation.ModerationEngine
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

class CircleConcurrencyAndCacheTest {
    private val owner = "did:plc:ownerfixturecirclesaaaaa"
    private val space = "at:space/$owner/blue.catbird.circle.encrypted/3l7circ2222aa"
    private val circleId = "3kcircleid22a"
    private val summary = """{"uri":"$space","name":"Field notes","circleId":"$circleId","owner":"$owner"}"""
    private val mls = mockk<MlsSdkManager>()
    private val moderation = mockk<ModerationEngine>()

    private fun fixture(name: String): String = checkNotNull(javaClass.getResource("/circles-read/$name.json")).readText().trimEnd()

    @Test
    fun capabilitiesRunsListSpacesAndPublicCapabilitiesConcurrently() =
        runTest {
            val transport = mockk<CircleReadTransport>()
            every { transport.bind(owner) } returns
                CircleBoundSession(owner, {}) { _, _ ->
                    delay(100)
                    CircleHttpResult(200, """{"spaces":[]}""".encodeToByteArray())
                }
            coEvery { transport.publicCapabilities() } coAnswers {
                delay(100)
                CircleRawJson.parse(
                    """{"enabled":true,"protocolRevision":"$CIRCLE_PROTOCOL_REVISION","supportsImages":true}""".encodeToByteArray(),
                )
            }
            val repo = CircleReadRepository(transport, mls, moderation, StandardTestDispatcher(testScheduler))
            val start = currentTime
            val availability = repo.capabilities(owner)
            val elapsed = currentTime - start
            assertEquals(CircleAvailability.Available, availability)
            assertTrue("Expected concurrent capability probe (< 150ms), took ${elapsed}ms", elapsed < 150L)
        }

    @Test
    fun findAuthorEpochResolvesRotatedEpochsInParallelWavesAndRejectsMismatchedEpochNumbers() =
        runTest {
            val expected = ByteArray(32) { 91 }

            fun epochJson(
                number: Long,
                head: ByteArray,
            ): CircleRawJson {
                val encoded = Base64.getEncoder().withoutPadding().encodeToString(head)
                return CircleRawJson.parse(
                    """{"current":{"epochNumber":$number,"epochHead":{"${'$'}bytes":"$encoded"}}}""".encodeToByteArray(),
                )
            }
            val target = epochJson(11, expected)
            val start = currentTime
            val actual =
                findAuthorEpoch(expected) { key ->
                    delay(100)
                    when (key) {
                        "self" -> epochJson(20, ByteArray(32))
                        "000000000019" -> epochJson(99, expected)
                        "000000000011" -> target
                        else -> epochJson(key.toLong(), ByteArray(32))
                    }
                }
            val elapsed = currentTime - start
            assertEquals(target.raw(), actual)
            assertTrue("Expected <= 3 waves (self + 2 waves of 8 <= 350ms), took ${elapsed}ms", elapsed <= 350L)
        }

    @Test
    fun threadDecryptsConcurrentlyPreservingOrderAndZeroingKeys() =
        runTest {
            val transport = mockk<CircleReadTransport>()
            val native = mockk<CatbirdMlsClient>()
            every { mls.activeCircleClient(owner) } returns native
            every { moderation.moderatePost(any()) } returns ModerationDecision(emptyList(), false)
            val envelope = fixture("rust_circle_post_record")
            val wrapped = fixture("rust_circle_key_record")
            val payload = fixture("swift_circle_post_payload")
            val epoch = fixture("rust_author_mailbox_keys")
            val pds = "https://author.example.com".toHttpUrl()
            val pdsCalls = AtomicInteger(0)
            coEvery { transport.authorPds(owner) } coAnswers {
                pdsCalls.incrementAndGet()
                delay(50)
                pds
            }
            coEvery { transport.mailboxRecord(owner, pds, "self") } coAnswers {
                delay(50)
                CircleRawJson.parse(epoch.encodeToByteArray())
            }
            val openedKey = ByteArray(32) { 17 }
            every { native.circleKeyOpen(wrapped, space, owner) } returns CircleKeyOpenResult(openedKey, circleId, 3uL)
            every { native.circlePostOpen(any()) } returns payload
            val uris =
                listOf(
                    "at://$owner/blue.catbird.circle.post/3l7post2222aa",
                    "at://$owner/blue.catbird.circle.post/3l7post2222ab",
                    "at://$owner/blue.catbird.circle.post/3l7post2222ac",
                )
            val postJson: (String) -> String = { uri ->
                """{"uri":"$uri","cid":"bafyreicirclepostcid","author":{"did":"$owner","handle":"a.example"},""" +
                    """"record":$envelope,"indexedAt":"2026-11-07T12:00:00.000Z"}"""
            }
            val threadBody =
                """{"circle":$summary,"thread":{"${'$'}type":"app.bsky.feed.defs#threadViewPost","post":${postJson(uris[0])},""" +
                    """"replies":[{"${'$'}type":"app.bsky.feed.defs#threadViewPost","post":${postJson(uris[1])}},""" +
                    """{"${'$'}type":"app.bsky.feed.defs#threadViewPost","post":${postJson(uris[2])}}]}}"""
            every { transport.bind(owner) } returns
                CircleBoundSession(owner, {}) { endpoint, _ ->
                    when (endpoint) {
                        "blue.catbird.circle.getPostThread" -> CircleHttpResult(200, threadBody.encodeToByteArray())
                        "blue.catbird.circle.getKeys" -> {
                            delay(50)
                            CircleHttpResult(200, """{"keys":[{"keyVersion":3,"record":$wrapped}]}""".encodeToByteArray())
                        }
                        else -> error("Unexpected $endpoint")
                    }
                }
            val repo = CircleReadRepository(transport, mls, moderation, StandardTestDispatcher(testScheduler))
            val items = repo.thread(owner, space, uris[0])
            assertEquals(uris, items.map { it.uri })
            assertEquals(listOf(0, 1, 1), items.map { it.depth })
            assertEquals(1, pdsCalls.get())
            assertArrayEquals(ByteArray(32), openedKey)
        }

    @Test
    fun transportCachesPublicMetadataWithTtlCoalescingAndRefreshInvalidation() =
        runTest {
            var nowMs = 1_000L
            val hits = Array(4) { AtomicInteger(0) }
            val transport = CircleReadTransport(mockk(relaxed = true), mockk(relaxed = true), buildFakePublicHttpClient(hits)) { nowMs }
            val pds = "https://author.example.com".toHttpUrl()

            val (c1, c2) = listOf(async { transport.publicCapabilities() }, async { transport.publicCapabilities() }).awaitAll()
            assertEquals(c1.raw(), c2.raw())
            assertEquals(1, hits[0].get())
            assertEquals(pds, transport.authorPds(owner))
            assertEquals(pds, transport.authorPds(owner))
            assertEquals(1, hits[1].get())
            transport.mailboxRecord(owner, pds, "self")
            transport.mailboxRecord(owner, pds, "self")
            assertEquals(1, hits[2].get())
            transport.mailboxRecord(owner, pds, "000000000002")
            transport.mailboxRecord(owner, pds, "000000000002")
            assertEquals(1, hits[3].get())

            transport.clearVolatileCaches()
            transport.publicCapabilities()
            transport.mailboxRecord(owner, pds, "self")
            transport.authorPds(owner)
            transport.mailboxRecord(owner, pds, "000000000002")
            assertEquals(listOf(2, 1, 2, 1), hits.map { it.get() })

            nowMs += 31_000L
            transport.mailboxRecord(owner, pds, "self")
            transport.publicCapabilities()
            assertEquals(listOf(2, 1, 3, 1), hits.map { it.get() })

            nowMs += 11L * 60 * 1000
            transport.publicCapabilities()
            transport.authorPds(owner)
            transport.mailboxRecord(owner, pds, "000000000002")
            assertEquals(listOf(3, 2, 3, 1), hits.map { it.get() })

            nowMs += 61L * 60 * 1000
            transport.mailboxRecord(owner, pds, "000000000002")
            assertEquals(2, hits[3].get())
        }

    private fun buildFakePublicHttpClient(hits: Array<AtomicInteger>): OkHttpClient =
        OkHttpClient
            .Builder()
            .addInterceptor { chain ->
                val url = chain.request().url
                val body =
                    when {
                        url.encodedPath.endsWith("blue.catbird.circle.getCapabilities") -> {
                            hits[0].incrementAndGet()
                            """{"enabled":true,"protocolRevision":"$CIRCLE_PROTOCOL_REVISION"}"""
                        }
                        url.host == "plc.directory" -> {
                            hits[1].incrementAndGet()
                            """{"id":"$owner","service":[{"id":"#atproto_pds","type":"AtprotoPersonalDataServer",""" +
                                """"serviceEndpoint":"https://author.example.com"}]}"""
                        }
                        url.queryParameter("rkey") == "self" -> {
                            hits[2].incrementAndGet()
                            """{"uri":"at://$owner/blue.catbird.partridge.mailboxKeys/self","value":{"epochNumber":5}}"""
                        }
                        else -> {
                            hits[3].incrementAndGet()
                            val rkey = url.queryParameter("rkey")
                            """{"uri":"at://$owner/blue.catbird.partridge.mailboxKeys/$rkey","value":{"epochNumber":2}}"""
                        }
                    }
                Response
                    .Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }.build()

    @Test
    fun accessRequiredDuringConcurrentDecryptionCancelsSiblingsAndZeroesOpenedKeys() =
        runTest {
            val transport = mockk<CircleReadTransport>()
            val native = mockk<CatbirdMlsClient>()
            every { mls.activeCircleClient(owner) } returns native
            every { moderation.moderatePost(any()) } returns ModerationDecision(emptyList(), false)
            val envelopeV3 = fixture("rust_circle_post_record")
            val envelopeV4 = envelopeV3.replace("\"keyVersion\": 3", "\"keyVersion\": 4")
            val wrapped = fixture("rust_circle_key_record")
            val epoch = fixture("rust_author_mailbox_keys")
            val pds = "https://author.example.com".toHttpUrl()
            val siblingStarted = CompletableDeferred<Unit>()
            val siblingCancelled = CompletableDeferred<Boolean>()
            coEvery { transport.authorPds(owner) } returns pds
            coEvery { transport.mailboxRecord(owner, pds, "self") } returns CircleRawJson.parse(epoch.encodeToByteArray())
            val openedKey = ByteArray(32) { 55 }
            every { native.circleKeyOpen(wrapped, space, owner) } returns CircleKeyOpenResult(openedKey, circleId, 3uL)
            every { native.circlePostOpen(any()) } returns fixture("swift_circle_post_payload")

            val post1 =
                """{"${'$'}type":"blue.catbird.circle.defs#encryptedPostView","uri":"at://$owner/blue.catbird.circle.post/3l7post2222aa","author":{"did":"$owner"},"record":$envelopeV3}"""
            val post2 =
                """{"${'$'}type":"blue.catbird.circle.defs#encryptedPostView","uri":"at://$owner/blue.catbird.circle.post/3l7post2222ab","author":{"did":"$owner"},"record":$envelopeV4}"""
            val feedBody = """{"feed":[{"circle":$summary,"post":$post1},{"circle":$summary,"post":$post2}]}"""

            every { transport.bind(owner) } returns
                CircleBoundSession(owner, {}) { endpoint, params ->
                    when {
                        endpoint == "blue.catbird.circle.getFeed" -> CircleHttpResult(200, feedBody.encodeToByteArray())
                        endpoint == "blue.catbird.circle.getKeys" && params["sinceVersion"] == "2" -> {
                            CircleHttpResult(200, """{"keys":[{"keyVersion":3,"record":$wrapped}]}""".encodeToByteArray())
                        }
                        endpoint == "blue.catbird.circle.getKeys" && params["sinceVersion"] == "3" -> {
                            delay(50)
                            CircleHttpResult(403, """{"error":"SpaceAccessDenied"}""".encodeToByteArray())
                        }
                        else -> error("Unexpected $endpoint")
                    }
                }
            coEvery { transport.mailboxRecord(owner, pds, "self") } coAnswers {
                siblingStarted.complete(Unit)
                try {
                    delay(10_000)
                    CircleRawJson.parse(epoch.encodeToByteArray())
                } finally {
                    siblingCancelled.complete(true)
                }
            }
            val repo = CircleReadRepository(transport, mls, moderation, StandardTestDispatcher(testScheduler))
            val outcome = runCatching { repo.feed(owner, space) }
            assertTrue(outcome.exceptionOrNull() is CircleAccessRequiredException)
            assertTrue(siblingStarted.isCompleted)
            assertTrue(siblingCancelled.await())
            assertArrayEquals(ByteArray(32), openedKey)
        }

    @Test
    fun accountSwitchDuringConcurrentDecryptionCancelsSiblingsAndZeroesOpenedKeys() =
        runTest {
            val transport = mockk<CircleReadTransport>()
            val native = mockk<CatbirdMlsClient>()
            every { mls.activeCircleClient(owner) } returns native
            every { moderation.moderatePost(any()) } returns ModerationDecision(emptyList(), false)
            val envelopeV3 = fixture("rust_circle_post_record")
            val envelopeV4 = envelopeV3.replace("\"keyVersion\": 3", "\"keyVersion\": 4")
            val wrapped = fixture("rust_circle_key_record")
            val epoch = fixture("rust_author_mailbox_keys")
            val pds = "https://author.example.com".toHttpUrl()
            var active = true
            val openedKey = ByteArray(32) { 66 }
            val siblingCancelled = CompletableDeferred<Boolean>()
            coEvery { transport.authorPds(owner) } returns pds
            coEvery { transport.mailboxRecord(owner, pds, "self") } coAnswers {
                try {
                    delay(10_000)
                    CircleRawJson.parse(epoch.encodeToByteArray())
                } finally {
                    siblingCancelled.complete(true)
                }
            }
            every { native.circleKeyOpen(wrapped, space, owner) } returns CircleKeyOpenResult(openedKey, circleId, 3uL)
            every { native.circlePostOpen(any()) } returns fixture("swift_circle_post_payload")

            val post1 =
                """{"${'$'}type":"blue.catbird.circle.defs#encryptedPostView","uri":"at://$owner/blue.catbird.circle.post/3l7post2222aa","author":{"did":"$owner"},"record":$envelopeV3}"""
            val post2 =
                """{"${'$'}type":"blue.catbird.circle.defs#encryptedPostView","uri":"at://$owner/blue.catbird.circle.post/3l7post2222ab","author":{"did":"$owner"},"record":$envelopeV4}"""
            val feedBody = """{"feed":[{"circle":$summary,"post":$post1},{"circle":$summary,"post":$post2}]}"""

            every { transport.bind(owner) } returns
                CircleBoundSession(owner, { check(active) { "The active account changed." } }) { endpoint, params ->
                    when {
                        endpoint == "blue.catbird.circle.getFeed" -> CircleHttpResult(200, feedBody.encodeToByteArray())
                        endpoint == "blue.catbird.circle.getKeys" && params["sinceVersion"] == "2" -> {
                            CircleHttpResult(200, """{"keys":[{"keyVersion":3,"record":$wrapped}]}""".encodeToByteArray())
                        }
                        endpoint == "blue.catbird.circle.getKeys" && params["sinceVersion"] == "3" -> {
                            delay(50)
                            active = false
                            CircleHttpResult(200, """{"keys":[]}""".encodeToByteArray())
                        }
                        else -> error("Unexpected $endpoint")
                    }
                }
            val repo = CircleReadRepository(transport, mls, moderation, StandardTestDispatcher(testScheduler))
            val outcome = runCatching { repo.feed(owner, space) }
            assertTrue(outcome.isFailure)
            assertTrue(siblingCancelled.await())
            assertArrayEquals(ByteArray(32), openedKey)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun cancellingOneWaiterRetainsDeduplicationForActiveAndLaterCallers() =
        runTest {
            val transport = mockk<CircleReadTransport>()
            val native = mockk<CatbirdMlsClient>()
            every { mls.activeCircleClient(owner) } returns native
            val envelope = fixture("rust_circle_post_record")
            val wrapped = fixture("rust_circle_key_record")
            val payload = fixture("swift_circle_post_payload")
            val epoch = CircleRawJson.parse(fixture("rust_author_mailbox_keys").encodeToByteArray())
            val pds = "https://author.example.com".toHttpUrl()
            val (getKeysCalls, pdsCalls, mailboxCalls) = listOf(AtomicInteger(0), AtomicInteger(0), AtomicInteger(0))
            val (keysStarted, releaseKeys) = CompletableDeferred<Unit>() to CompletableDeferred<Unit>()
            val (epochStarted, releaseEpoch) = CompletableDeferred<Unit>() to CompletableDeferred<Unit>()
            coEvery { transport.authorPds(owner) } coAnswers {
                pdsCalls.incrementAndGet()
                pds
            }
            coEvery { transport.mailboxRecord(owner, pds, "self") } coAnswers {
                mailboxCalls.incrementAndGet()
                epochStarted.complete(Unit)
                releaseEpoch.await()
                epoch
            }
            val openedKey = ByteArray(32) { 29 }
            every { native.circleKeyOpen(wrapped, space, owner) } returns CircleKeyOpenResult(openedKey, circleId, 3uL)
            every { native.circlePostOpen(any()) } returns payload
            val session =
                CircleBoundSession(owner, {}) { _, _ ->
                    getKeysCalls.incrementAndGet()
                    keysStarted.complete(Unit)
                    releaseKeys.await()
                    CircleHttpResult(200, """{"keys":[{"keyVersion":3,"record":$wrapped}]}""".encodeToByteArray())
                }
            val circle = CircleSummary(CircleRawJson.parse(summary.encodeToByteArray()))
            val postView: (String) -> CircleRawJson = { tid ->
                CircleRawJson.parse(
                    """{"uri":"at://$owner/blue.catbird.circle.post/$tid","author":{"did":"$owner"},"record":$envelope}"""
                        .encodeToByteArray(),
                )
            }
            CirclePostReader(session, transport, mls).use { reader ->
                val waiter1 = async { reader.open(postView("3l7post2222aa"), circle) }
                val waiter2 = async { reader.open(postView("3l7post2222ab"), circle) }
                keysStarted.await()
                epochStarted.await()
                waiter1.cancelAndJoin()
                val waiter3 = async { reader.open(postView("3l7post2222ac"), circle) }
                runCurrent()
                assertEquals(listOf(1, 1, 1), listOf(getKeysCalls.get(), pdsCalls.get(), mailboxCalls.get()))
                releaseKeys.complete(Unit)
                releaseEpoch.complete(Unit)
                assertEquals(payload, waiter2.await().raw())
                assertEquals(payload, waiter3.await().raw())
                assertEquals(listOf(1, 1, 1), listOf(getKeysCalls.get(), pdsCalls.get(), mailboxCalls.get()))
            }
            assertArrayEquals(ByteArray(32), openedKey)
        }

    @Test
    fun sharedLookupFailureEvictsForRetryAndCloseCancelsInFlightWork() =
        runTest {
            val transport = mockk<CircleReadTransport>()
            val native = mockk<CatbirdMlsClient>()
            every { mls.activeCircleClient(owner) } returns native
            val wrapped = fixture("rust_circle_key_record")
            val payload = fixture("swift_circle_post_payload")
            val epoch = CircleRawJson.parse(fixture("rust_author_mailbox_keys").encodeToByteArray())
            val pds = "https://author.example.com".toHttpUrl()
            val (getKeysCalls, mailboxCalls, closeKeysCalls) = listOf(AtomicInteger(0), AtomicInteger(0), AtomicInteger(0))
            val openedKey = ByteArray(32) { 31 }
            every { native.circleKeyOpen(wrapped, space, owner) } returns CircleKeyOpenResult(openedKey, circleId, 3uL)
            every { native.circlePostOpen(any()) } returns payload
            coEvery { transport.authorPds(owner) } returns pds
            coEvery { transport.mailboxRecord(owner, pds, "self") } coAnswers {
                if (mailboxCalls.incrementAndGet() == 1) error("transient epoch failure") else epoch
            }
            val retrySession =
                CircleBoundSession(owner, {}) { _, _ ->
                    if (getKeysCalls.incrementAndGet() == 1) error("transient key failure")
                    CircleHttpResult(200, """{"keys":[{"keyVersion":3,"record":$wrapped}]}""".encodeToByteArray())
                }
            val circle = CircleSummary(CircleRawJson.parse(summary.encodeToByteArray()))
            val rawView =
                """{"uri":"at://$owner/blue.catbird.circle.post/3l7post2222aa","author":{"did":"$owner"},""" +
                    """"record":${fixture("rust_circle_post_record")}}"""
            val view = CircleRawJson.parse(rawView.encodeToByteArray())
            CirclePostReader(retrySession, transport, mls).use { reader ->
                assertTrue(runCatching { reader.open(view, circle) }.isFailure)
                assertEquals(payload, reader.open(view, circle).raw())
                assertEquals(listOf(2, 2), listOf(getKeysCalls.get(), mailboxCalls.get()))
            }
            assertArrayEquals(ByteArray(32), openedKey)

            val (keysStarted, epochStarted) = CompletableDeferred<Unit>() to CompletableDeferred<Unit>()
            val (keyCancelled, epochCancelled) = CompletableDeferred<Boolean>() to CompletableDeferred<Boolean>()
            coEvery { transport.mailboxRecord(owner, pds, "self") } coAnswers {
                epochStarted.complete(Unit)
                runCatching { delay(10_000) }.onFailure { epochCancelled.complete(true) }.getOrThrow()
                epoch
            }
            val blockingSession =
                CircleBoundSession(owner, {}) { _, _ ->
                    closeKeysCalls.incrementAndGet()
                    keysStarted.complete(Unit)
                    runCatching { delay(10_000) }.onFailure { keyCancelled.complete(true) }.getOrThrow()
                    CircleHttpResult(200, """{"keys":[]}""".encodeToByteArray())
                }
            val reader = CirclePostReader(blockingSession, transport, mls)
            val waiter = async { reader.open(view, circle) }
            keysStarted.await()
            epochStarted.await()
            reader.close()
            assertTrue(keyCancelled.await() && epochCancelled.await())
            assertTrue(runCatching { waiter.await() }.isFailure && runCatching { reader.open(view, circle) }.isFailure)
            assertEquals(1, closeKeysCalls.get())
        }

    @Test
    fun authorPdsCacheSharesCanonicalDidsAndInvalidatesOnAccountChange() =
        runTest {
            val hits = Array(4) { AtomicInteger(0) }
            val transport = CircleReadTransport(mockk(relaxed = true), mockk(relaxed = true), buildFakePublicHttpClient(hits)) { 1_000L }
            val pds = "https://author.example.com".toHttpUrl()

            val (first, second) =
                listOf(
                    async { transport.authorPds(owner) },
                    async { transport.authorPds("$owner#atproto") },
                ).awaitAll()
            assertEquals(pds, first)
            assertEquals(pds, second)
            assertEquals(1, hits[1].get())

            transport.clearVolatileCaches()
            assertEquals(pds, transport.authorPds(owner))
            assertEquals(1, hits[1].get())

            runCatching { transport.bind(owner) }
            runCatching { transport.bind("$owner#atproto") }
            assertEquals(pds, transport.authorPds(owner))
            assertEquals(1, hits[1].get())

            runCatching { transport.bind("did:plc:otheraccount999999999") }
            assertEquals(pds, transport.authorPds(owner))
            assertEquals(2, hits[1].get())

            transport.clearPdsCache()
            assertEquals(pds, transport.authorPds(owner))
            assertEquals(3, hits[1].get())
        }
}
