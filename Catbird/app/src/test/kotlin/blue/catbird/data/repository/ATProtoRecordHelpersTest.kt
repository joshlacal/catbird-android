package blue.catbird.data.repository

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordOutput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import kotlin.math.abs

class ATProtoRecordHelpersTest {
    private val client: ATProtoClient = mockk(relaxed = true)

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordKt")
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordKt")
    }

    @After
    fun tearDown() {
        unmockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordKt")
        unmockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordKt")
    }

    // ── nowIso8601Utc ────────────────────────────────────────────────────

    @Test
    fun `nowIso8601Utc formats current UTC timestamp with millisecond precision`() {
        val formatted = nowIso8601Utc()
        assertTrue(
            "Expected UTC ISO-8601 with millis, got: $formatted",
            ISO_8601_UTC_REGEX.matches(formatted),
        )
        val parsed = Instant.parse(formatted)
        val driftSeconds = abs(Instant.now().epochSecond - parsed.epochSecond)
        assertTrue("Expected timestamp close to now, drift was ${driftSeconds}s", driftSeconds < 10)
    }

    // ── requireCurrentUserDid ────────────────────────────────────────────

    @Test
    fun `requireCurrentUserDid returns DID when authenticated`() {
        every { client.getDid() } returns "did:plc:alice"
        assertEquals("did:plc:alice", client.requireCurrentUserDid())
    }

    @Test
    fun `requireCurrentUserDid throws when DID is null`() {
        every { client.getDid() } returns null
        val error =
            runCatching { client.requireCurrentUserDid() }
                .exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertEquals("Not authenticated – no DID available", error?.message)
    }

    // ── parseAtRecordUriOrNull ───────────────────────────────────────────

    @Test
    fun `parseAtRecordUriOrNull parses valid at URI`() {
        val parsed = parseAtRecordUriOrNull("at://did:plc:alice/app.bsky.graph.follow/3kabc")
        assertEquals(
            ParsedAtRecordUri(
                repo = "did:plc:alice",
                collection = "app.bsky.graph.follow",
                rkey = "3kabc",
            ),
            parsed,
        )
    }

    @Test
    fun `parseAtRecordUriOrNull parses URI without at scheme when three segments present`() {
        val parsed = parseAtRecordUriOrNull("did:plc:alice/app.bsky.graph.block/3kxyz")
        assertEquals(
            ParsedAtRecordUri(
                repo = "did:plc:alice",
                collection = "app.bsky.graph.block",
                rkey = "3kxyz",
            ),
            parsed,
        )
    }

    @Test
    fun `parseAtRecordUriOrNull returns null when fewer than three segments`() {
        assertNull(parseAtRecordUriOrNull("at://did:plc:alice/app.bsky.graph.follow"))
        assertNull(parseAtRecordUriOrNull("at://did:plc:alice"))
        assertNull(parseAtRecordUriOrNull("invalid"))
        assertNull(parseAtRecordUriOrNull(""))
    }

    // ── createSubjectRecord ──────────────────────────────────────────────

    @Test
    fun `createSubjectRecord sends expected payload and returns created URI on 2xx`() =
        runTest {
            val createdUri = "at://did:plc:alice/app.bsky.feed.like/3klike"
            val inputSlot = slot<ComAtprotoRepoCreateRecordInput>()
            coEvery {
                client.com.atproto.repo
                    .createRecord(capture(inputSlot))
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        ComAtprotoRepoCreateRecordOutput(
                            uri = ATProtocolURI(createdUri),
                            cid = CID("bafyreicreated"),
                        ),
                )

            val result =
                client.createSubjectRecord(
                    repo = "did:plc:alice",
                    collection = NSID("app.bsky.feed", "like"),
                    subjectUri = "at://did:plc:bob/app.bsky.feed.post/3kpost",
                    subjectCid = "bafyreisubject",
                    requireHttpSuccess = true,
                )

            assertEquals(createdUri, result)
            val captured = inputSlot.captured
            assertEquals("did:plc:alice", captured.repo.toString())
            assertEquals("app.bsky.feed.like", captured.collection.value)
            val recordObj = captured.record.jsonObject
            assertEquals("app.bsky.feed.like", recordObj["\$type"]?.jsonPrimitive?.content)
            val subjectObj = recordObj["subject"]?.jsonObject
            assertEquals("at://did:plc:bob/app.bsky.feed.post/3kpost", subjectObj?.get("uri")?.jsonPrimitive?.content)
            assertEquals("bafyreisubject", subjectObj?.get("cid")?.jsonPrimitive?.content)
            val createdAt = recordObj["createdAt"]?.jsonPrimitive?.content ?: ""
            assertTrue(ISO_8601_UTC_REGEX.matches(createdAt))
        }

    @Test
    fun `createSubjectRecord throws on non-2xx when requireHttpSuccess is true`() =
        runTest {
            coEvery {
                client.com.atproto.repo
                    .createRecord(any())
            } returns
                ATProtoResponse(
                    responseCode = 500,
                    data =
                        ComAtprotoRepoCreateRecordOutput(
                            uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.like/3klike"),
                            cid = CID("bafyreicreated"),
                        ),
                )

            val error =
                runCatching {
                    client.createSubjectRecord(
                        repo = "did:plc:alice",
                        collection = NSID("app.bsky.feed", "like"),
                        subjectUri = "at://did:plc:bob/app.bsky.feed.post/3kpost",
                        subjectCid = "bafyreisubject",
                        requireHttpSuccess = true,
                    )
                }.exceptionOrNull()

            assertTrue(error is IllegalStateException)
            assertEquals("createRecord failed with HTTP 500", error?.message)
        }

    @Test
    fun `createSubjectRecord returns URI on non-2xx when requireHttpSuccess is false`() =
        runTest {
            val createdUri = "at://did:plc:alice/app.bsky.feed.repost/3krepost"
            coEvery {
                client.com.atproto.repo
                    .createRecord(any())
            } returns
                ATProtoResponse(
                    responseCode = 500,
                    data =
                        ComAtprotoRepoCreateRecordOutput(
                            uri = ATProtocolURI(createdUri),
                            cid = CID("bafyreicreated"),
                        ),
                )

            val result =
                client.createSubjectRecord(
                    repo = "did:plc:alice",
                    collection = NSID("app.bsky.feed", "repost"),
                    subjectUri = "at://did:plc:bob/app.bsky.feed.post/3kpost",
                    subjectCid = "bafyreisubject",
                    requireHttpSuccess = false,
                )

            assertEquals(createdUri, result)
        }

    @Test
    fun `createSubjectRecord throws when response data has no URI`() =
        runTest {
            coEvery {
                client.com.atproto.repo
                    .createRecord(any())
            } returns ATProtoResponse(responseCode = 200, data = null)

            val error =
                runCatching {
                    client.createSubjectRecord(
                        repo = "did:plc:alice",
                        collection = NSID("app.bsky.feed", "like"),
                        subjectUri = "at://did:plc:bob/app.bsky.feed.post/3kpost",
                        subjectCid = "bafyreisubject",
                        requireHttpSuccess = true,
                    )
                }.exceptionOrNull()

            assertTrue(error is IllegalStateException)
            assertEquals("No URI in createRecord response", error?.message)
        }

    // ── deleteRepoRecord ─────────────────────────────────────────────────

    @Test
    fun `deleteRepoRecord passes repo collection and rkey on 2xx`() =
        runTest {
            val inputSlot = slot<ComAtprotoRepoDeleteRecordInput>()
            coEvery {
                client.com.atproto.repo
                    .deleteRecord(capture(inputSlot))
            } returns ATProtoResponse(responseCode = 200, data = ComAtprotoRepoDeleteRecordOutput())

            client.deleteRepoRecord(
                repo = "did:plc:alice",
                collection = "app.bsky.graph.follow",
                rkey = "3kfollow",
                requireHttpSuccess = true,
            )

            assertEquals("did:plc:alice", inputSlot.captured.repo.toString())
            assertEquals("app.bsky.graph.follow", inputSlot.captured.collection.value)
            assertEquals("3kfollow", inputSlot.captured.rkey)
        }

    @Test
    fun `deleteRepoRecord throws on non-2xx when requireHttpSuccess is true`() =
        runTest {
            coEvery {
                client.com.atproto.repo
                    .deleteRecord(any())
            } returns ATProtoResponse(responseCode = 403, data = null)

            val error =
                runCatching {
                    client.deleteRepoRecord(
                        repo = "did:plc:alice",
                        collection = "app.bsky.graph.follow",
                        rkey = "3kfollow",
                        requireHttpSuccess = true,
                    )
                }.exceptionOrNull()

            assertTrue(error is IllegalStateException)
            assertEquals("deleteRecord failed with HTTP 403", error?.message)
        }

    @Test
    fun `deleteRepoRecord ignores non-2xx when requireHttpSuccess is false`() =
        runTest {
            coEvery {
                client.com.atproto.repo
                    .deleteRecord(any())
            } returns ATProtoResponse(responseCode = 500, data = null)

            val result =
                runCatching {
                    client.deleteRepoRecord(
                        repo = "did:plc:alice",
                        collection = "app.bsky.feed.like",
                        rkey = "3klike",
                        requireHttpSuccess = false,
                    )
                }

            assertTrue(result.isSuccess)
        }

    // ── deleteRecordByUri ────────────────────────────────────────────────

    @Test
    fun `deleteRecordByUri extracts repo and rkey and delegates to deleteRepoRecord`() =
        runTest {
            val inputSlot = slot<ComAtprotoRepoDeleteRecordInput>()
            coEvery {
                client.com.atproto.repo
                    .deleteRecord(capture(inputSlot))
            } returns ATProtoResponse(responseCode = 200, data = ComAtprotoRepoDeleteRecordOutput())

            client.deleteRecordByUri(
                recordUri = "at://did:plc:alice/app.bsky.feed.like/3klike99",
                collection = "app.bsky.feed.like",
                requireHttpSuccess = true,
            )

            assertEquals("did:plc:alice", inputSlot.captured.repo.toString())
            assertEquals("app.bsky.feed.like", inputSlot.captured.collection.value)
            assertEquals("3klike99", inputSlot.captured.rkey)
        }

    @Test
    fun `deleteRecordByUri respects requireHttpSuccess flag on non-2xx`() =
        runTest {
            coEvery {
                client.com.atproto.repo
                    .deleteRecord(any())
            } returns ATProtoResponse(responseCode = 502, data = null)

            val strictError =
                runCatching {
                    client.deleteRecordByUri(
                        recordUri = "at://did:plc:alice/app.bsky.feed.like/3klike99",
                        collection = "app.bsky.feed.like",
                        requireHttpSuccess = true,
                    )
                }.exceptionOrNull()
            assertTrue(strictError is IllegalStateException)
            assertEquals("deleteRecord failed with HTTP 502", strictError?.message)

            val lenientResult =
                runCatching {
                    client.deleteRecordByUri(
                        recordUri = "at://did:plc:alice/app.bsky.feed.like/3klike99",
                        collection = "app.bsky.feed.like",
                        requireHttpSuccess = false,
                    )
                }
            assertTrue(lenientResult.isSuccess)
        }

    private companion object {
        val ISO_8601_UTC_REGEX = Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$""")
    }
}
