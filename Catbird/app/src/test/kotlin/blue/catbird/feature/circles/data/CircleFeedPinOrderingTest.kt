package blue.catbird.feature.circles.data

import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.CircleKeyOpenResult
import blue.catbird.mls.MlsSdkManager
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.services.moderation.ModerationEngine
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class CircleFeedPinOrderingTest {
    private val owner = "did:plc:ownerfixturecirclesaaaaa"
    private val space = "at:space/$owner/blue.catbird.circle.encrypted/3l7circ2222aa"
    private val otherSpace = "at:space/$owner/blue.catbird.circle.encrypted/3l7circ2222zz"
    private val circleId = "3kcircleid22a"
    private val altCircleId = "3kcircleid22z"
    private val mls = mockk<MlsSdkManager>()
    private val moderation = mockk<ModerationEngine>()

    @Test
    fun feedValidatesAndPinsMultiplePostsInDeterministicOrderBeforeParallelReads() =
        runBlocking {
            val envelope = readCirclesFixture("rust_circle_post_record")
            val wrapped = readCirclesFixture("rust_circle_key_record")
            val payload = readCirclesFixture("swift_circle_post_payload")
            val epoch = CircleRawJson.parse(readCirclesFixture("rust_author_mailbox_keys").encodeToByteArray())
            val uris = (0 until 4).map { idx -> "at://$owner/blue.catbird.circle.post/3l7post2222a${'a' + idx}" }
            val feedBody =
                uris
                    .mapIndexed { idx, uri -> buildFeedRowJson(owner, space, circleId, uri, "Row $idx", envelope) }
                    .joinToString(prefix = """{"feed":[""", postfix = """]}""", separator = ",")

            repeat(5) {
                val events = Collections.synchronizedList(mutableListOf<String>())
                val recordedPinNames = Collections.synchronizedList(mutableListOf<String>())
                val backing = RecordingPinBacking(events)
                val pinStore = spyPinStore(backing, recordedPinNames, events)
                val openedKey = ByteArray(32) { 41 }
                val transport =
                    buildHappyFeedTransport(owner, space, circleId, feedBody, wrapped, payload, epoch, openedKey, events, mls, moderation)
                val repo = CircleReadRepository(transport, mls, moderation, Dispatchers.Default, pinStore)
                val page = repo.feed(owner, space)

                assertEquals(uris, page.items.map { it.uri })
                assertEquals(listOf("Row 0", "Row 1", "Row 2", "Row 3"), recordedPinNames)
                assertEquals(1, backing.saveCount.get())
                val lastPinIdx = events.indexOfLast { it.startsWith("pin:") || it == "backing:save" }
                val firstReadIdx = events.indexOfFirst { it.startsWith("read:") }
                assertTrue("Expected all pinning before any parallel read, timeline=$events", lastPinIdx in 0 until firstReadIdx)
                assertArrayEquals(ByteArray(32), openedKey)
            }
        }

    @Test
    fun invalidEarlierRowPreventsLaterRowsFromPinningOrStartingParallelReads() =
        runTest {
            val envelope = readCirclesFixture("rust_circle_post_record")
            val invalidFirstFeed =
                listOf(
                    buildFeedRowJson(owner, otherSpace, circleId, "at://$owner/blue.catbird.circle.post/3l7post2222aa", "Bad 0", envelope),
                    buildFeedRowJson(owner, space, circleId, "at://$owner/blue.catbird.circle.post/3l7post2222ab", "Valid 1", envelope),
                    buildFeedRowJson(owner, space, circleId, "at://$owner/blue.catbird.circle.post/3l7post2222ac", "Valid 2", envelope),
                ).joinToString(prefix = """{"feed":[""", postfix = """]}""", separator = ",")

            val backing = RecordingPinBacking(Collections.synchronizedList(mutableListOf()))
            val recordedPinNames = Collections.synchronizedList(mutableListOf<String>())
            val pinStore = spyPinStore(backing, recordedPinNames)
            val readCalls = AtomicInteger(0)
            val transport = buildFeedOnlyTransport(owner, invalidFirstFeed, readCalls)
            val repo = CircleReadRepository(transport, mls, moderation, StandardTestDispatcher(testScheduler), pinStore)

            assertTrue(runCatching { repo.feed(owner, space) }.isFailure)
            assertTrue("No rows should pin after invalid row 0", recordedPinNames.isEmpty())
            assertEquals(0, backing.saveCount.get())
            assertTrue(pinStore.listPins(owner).isEmpty())
            assertEquals(0, readCalls.get())
        }

    @Test
    fun pinMismatchOnEarlierRowStopsLaterRowsFromPinningOrReading() =
        runTest {
            val envelope = readCirclesFixture("rust_circle_post_record")
            val backing = RecordingPinBacking(Collections.synchronizedList(mutableListOf()))
            val recordedPinNames = Collections.synchronizedList(mutableListOf<String>())
            val pinStore = spyPinStore(backing, recordedPinNames)
            pinStore.checkAndPin(owner, CircleInfo(space, "Existing", true, circleId, owner))
            recordedPinNames.clear()
            val savesBeforeMismatch = backing.saveCount.get()

            val mismatchFeed =
                listOf(
                    buildFeedRowJson(
                        owner,
                        space,
                        altCircleId,
                        "at://$owner/blue.catbird.circle.post/3l7post2222aa",
                        "Conflict 0",
                        envelope,
                    ),
                    buildFeedRowJson(owner, space, circleId, "at://$owner/blue.catbird.circle.post/3l7post2222ab", "Valid 1", envelope),
                    buildFeedRowJson(owner, space, circleId, "at://$owner/blue.catbird.circle.post/3l7post2222ac", "Valid 2", envelope),
                ).joinToString(prefix = """{"feed":[""", postfix = """]}""", separator = ",")
            val readCalls = AtomicInteger(0)
            val transport = buildFeedOnlyTransport(owner, mismatchFeed, readCalls)
            val repo = CircleReadRepository(transport, mls, moderation, StandardTestDispatcher(testScheduler), pinStore)

            val outcome = runCatching { repo.feed(owner, space) }
            assertTrue(outcome.exceptionOrNull() is CirclePinMismatchException)
            assertEquals(listOf("Conflict 0"), recordedPinNames)
            assertEquals(savesBeforeMismatch, backing.saveCount.get())
            assertEquals(0, readCalls.get())
        }

    @Test
    fun accountSwitchDuringOrderedPinningStopsLaterPinsAndCancelsParallelReads() =
        runTest {
            val envelope = readCirclesFixture("rust_circle_post_record")
            val feedBody =
                listOf(
                    buildFeedRowJson(owner, space, circleId, "at://$owner/blue.catbird.circle.post/3l7post2222aa", "Row 0", envelope),
                    buildFeedRowJson(owner, space, circleId, "at://$owner/blue.catbird.circle.post/3l7post2222ab", "Row 1", envelope),
                    buildFeedRowJson(owner, space, circleId, "at://$owner/blue.catbird.circle.post/3l7post2222ac", "Row 2", envelope),
                ).joinToString(prefix = """{"feed":[""", postfix = """]}""", separator = ",")

            val active = AtomicBoolean(true)
            val readCalls = AtomicInteger(0)
            val recordedPinNames = Collections.synchronizedList(mutableListOf<String>())
            val backing = RecordingPinBacking(Collections.synchronizedList(mutableListOf())) { active.set(false) }
            val pinStore = spyPinStore(backing, recordedPinNames)
            val transport = buildFeedOnlyTransport(owner, feedBody, readCalls, active)
            val repo = CircleReadRepository(transport, mls, moderation, StandardTestDispatcher(testScheduler), pinStore)

            assertTrue(runCatching { repo.feed(owner, space) }.isFailure)
            assertEquals(listOf("Row 0"), recordedPinNames)
            assertEquals(1, backing.saveCount.get())
            assertEquals(0, readCalls.get())
        }

    @Test
    fun accountSwitchAfterOrderedPinningCancelsInFlightParallelReadsAndZeroesKeys() =
        runTest {
            val envelopeV3 = readCirclesFixture("rust_circle_post_record")
            val envelopeV4 = envelopeV3.replace("\"keyVersion\": 3", "\"keyVersion\": 4")
            val wrapped = readCirclesFixture("rust_circle_key_record")
            val epoch = CircleRawJson.parse(readCirclesFixture("rust_author_mailbox_keys").encodeToByteArray())
            val pds = "https://author.example.com".toHttpUrl()
            val feedBody =
                listOf(
                    buildFeedRowJson(owner, space, circleId, "at://$owner/blue.catbird.circle.post/3l7post2222aa", "Row 0", envelopeV3),
                    buildFeedRowJson(owner, space, circleId, "at://$owner/blue.catbird.circle.post/3l7post2222ab", "Row 1", envelopeV4),
                ).joinToString(prefix = """{"feed":[""", postfix = """]}""", separator = ",")

            val active = AtomicBoolean(true)
            val openedKey = ByteArray(32) { 73 }
            val siblingCancelled = CompletableDeferred<Boolean>()
            val recordedPinNames = Collections.synchronizedList(mutableListOf<String>())
            val pinStore = spyPinStore(RecordingPinBacking(Collections.synchronizedList(mutableListOf())), recordedPinNames)
            val native = mockk<CatbirdMlsClient>()
            every { mls.activeCircleClient(owner) } returns native
            every { moderation.moderatePost(any()) } returns ModerationDecision(emptyList(), false)
            every { native.circleKeyOpen(wrapped, space, owner) } returns CircleKeyOpenResult(openedKey, circleId, 3uL)
            every { native.circlePostOpen(any()) } returns readCirclesFixture("swift_circle_post_payload")

            val transport = mockk<CircleReadTransport>()
            coEvery { transport.authorPds(owner) } returns pds
            coEvery { transport.mailboxRecord(owner, pds, "self") } coAnswers {
                try {
                    delay(10_000)
                    epoch
                } finally {
                    siblingCancelled.complete(true)
                }
            }
            every { transport.bind(owner) } returns
                CircleBoundSession(owner, { check(active.get()) { "The active account changed." } }) { endpoint, params ->
                    when {
                        endpoint == "blue.catbird.circle.getFeed" -> CircleHttpResult(200, feedBody.encodeToByteArray())
                        endpoint == "blue.catbird.circle.getKeys" && params["sinceVersion"] == "2" ->
                            CircleHttpResult(200, """{"keys":[{"keyVersion":3,"record":$wrapped}]}""".encodeToByteArray())
                        endpoint == "blue.catbird.circle.getKeys" && params["sinceVersion"] == "3" -> {
                            delay(50)
                            active.set(false)
                            CircleHttpResult(200, """{"keys":[]}""".encodeToByteArray())
                        }
                        else -> error("Unexpected $endpoint")
                    }
                }
            val repo = CircleReadRepository(transport, mls, moderation, StandardTestDispatcher(testScheduler), pinStore)
            assertTrue(runCatching { repo.feed(owner, space) }.isFailure)
            assertEquals(listOf("Row 0", "Row 1"), recordedPinNames)
            assertTrue(siblingCancelled.await())
            assertArrayEquals(ByteArray(32), openedKey)
        }
}

private fun readCirclesFixture(name: String): String =
    checkNotNull(CircleFeedPinOrderingTest::class.java.getResource("/circles-read/$name.json")).readText().trimEnd()

private fun buildFeedRowJson(
    owner: String,
    rowSpace: String,
    rowCircleId: String,
    uri: String,
    circleName: String,
    envelope: String,
): String {
    val circleSummary = """{"uri":"$rowSpace","name":"$circleName","circleId":"$rowCircleId","owner":"$owner"}"""
    val post =
        """{"${'$'}type":"blue.catbird.circle.defs#encryptedPostView","uri":"$uri","cid":"bafyreicid",""" +
            """"author":{"did":"$owner","handle":"a.example"},"record":$envelope,"indexedAt":"2026-11-07T12:00:00.000Z"}"""
    return """{"circle":$circleSummary,"post":$post}"""
}

private fun spyPinStore(
    backing: CirclePinBacking,
    recordedPinNames: MutableList<String>,
    events: MutableList<String>? = null,
): CirclePinStore =
    spyk(CirclePinStore(backing)).also { store ->
        every { store.checkAndPin(any(), any()) } answers {
            val info = secondArg<CircleInfo>()
            recordedPinNames += info.name
            events?.add("pin:${info.name}")
            callOriginal()
        }
    }

private fun buildFeedOnlyTransport(
    owner: String,
    feedBody: String,
    readCalls: AtomicInteger,
    active: AtomicBoolean = AtomicBoolean(true),
): CircleReadTransport {
    val transport = mockk<CircleReadTransport>()
    coEvery { transport.authorPds(any()) } coAnswers {
        readCalls.incrementAndGet()
        "https://author.example.com".toHttpUrl()
    }
    every { transport.bind(owner) } returns
        CircleBoundSession(owner, { check(active.get()) { "The active account changed." } }) { endpoint, _ ->
            if (endpoint == "blue.catbird.circle.getFeed") {
                CircleHttpResult(200, feedBody.encodeToByteArray())
            } else {
                readCalls.incrementAndGet()
                error("Parallel read should not start")
            }
        }
    return transport
}

@Suppress("LongParameterList")
private fun buildHappyFeedTransport(
    owner: String,
    space: String,
    circleId: String,
    feedBody: String,
    wrapped: String,
    payload: String,
    epoch: CircleRawJson,
    openedKey: ByteArray,
    events: MutableList<String>,
    mls: MlsSdkManager,
    moderation: ModerationEngine,
): CircleReadTransport {
    val pds = "https://author.example.com".toHttpUrl()
    val native = mockk<CatbirdMlsClient>()
    every { mls.activeCircleClient(owner) } returns native
    every { moderation.moderatePost(any()) } returns ModerationDecision(emptyList(), false)
    every { native.circleKeyOpen(wrapped, space, owner) } returns CircleKeyOpenResult(openedKey, circleId, 3uL)
    every { native.circlePostOpen(any()) } answers {
        events += "read:postOpen"
        payload
    }
    val transport = mockk<CircleReadTransport>()
    coEvery { transport.authorPds(owner) } coAnswers {
        events += "read:authorPds"
        delay(5)
        pds
    }
    coEvery { transport.mailboxRecord(owner, pds, "self") } coAnswers {
        events += "read:mailbox"
        delay(5)
        epoch
    }
    every { transport.bind(owner) } returns
        CircleBoundSession(owner, {}) { endpoint, _ ->
            when (endpoint) {
                "blue.catbird.circle.getFeed" -> CircleHttpResult(200, feedBody.encodeToByteArray())
                "blue.catbird.circle.getKeys" -> {
                    events += "read:getKeys"
                    delay(5)
                    CircleHttpResult(200, """{"keys":[{"keyVersion":3,"record":$wrapped}]}""".encodeToByteArray())
                }
                else -> error("Unexpected $endpoint")
            }
        }
    return transport
}

private class RecordingPinBacking(
    private val events: MutableList<String>,
    private val onSave: (() -> Unit)? = null,
) : CirclePinBacking {
    private val delegate = InMemoryCirclePinBacking()
    val saveCount = AtomicInteger(0)

    override fun load(accountDid: String): List<CirclePin> = delegate.load(accountDid)

    override fun save(
        accountDid: String,
        pins: List<CirclePin>,
    ) {
        saveCount.incrementAndGet()
        events += "backing:save"
        delegate.save(accountDid, pins)
        onSave?.invoke()
    }
}
