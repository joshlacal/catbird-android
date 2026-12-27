package blue.catbird.services.posting

import android.content.Context
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.ReplyRef
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedGetPostsOutput
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInput
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInputWritesUnion
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesOutput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput
import blue.catbird.petrel.generated.applyWrites
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.getPosts
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.util.recordFixtureCid
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Stitch insight 0f27e798: reply roots must point at the conversation root, never at the
 * immediate parent, across single replies, multi-post reply threads and the outbox.
 */
class PostingServiceReplyRootTest {
    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val facetDetector = mockk<FacetDetector>(relaxed = true)
    private val sessionManager = mockk<SessionManager>(relaxed = true)
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var service: PostingService

    private val convRootUri = "at://did:plc:bob/app.bsky.feed.post/root"
    private val convRootCid = recordFixtureCid("conv-root")
    private val nestedUri = "at://did:plc:carol/app.bsky.feed.post/nested"
    private val nestedCid = recordFixtureCid("nested")

    @Before
    fun setup() {
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesKt")
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetPostsKt")
        every { sessionManager.getSession() } returns
            SessionData(
                did = "did:plc:alice",
                handle = "alice.bsky.social",
                accessToken = "jwt",
                refreshToken = "rjwt",
                email = "alice@example.com",
            )
        coEvery { facetDetector.detectFacets(any()) } returns emptyList()
        service =
            PostingService(
                atProtoClient = atProtoClient,
                facetDetector = facetDetector,
                sessionManager = sessionManager,
                json = json,
                httpClient = mockk(relaxed = true),
                context = mockk<Context>(relaxed = true),
            )
    }

    private fun nestedReplyRef() =
        ReplyRef(
            parentUri = nestedUri,
            parentCid = nestedCid,
            rootUri = convRootUri,
            rootCid = convRootCid,
        )

    private fun captureApplyWrites(): io.mockk.CapturingSlot<ComAtprotoRepoApplyWritesInput> {
        val writesSlot = slot<ComAtprotoRepoApplyWritesInput>()
        coEvery {
            atProtoClient.com.atproto.repo
                .applyWrites(capture(writesSlot))
        } returns
            ATProtoResponse(responseCode = 200, data = ComAtprotoRepoApplyWritesOutput())
        return writesSlot
    }

    private fun creates(
        input: ComAtprotoRepoApplyWritesInput,
        collection: String,
    ) = input.writes
        .filterIsInstance<ComAtprotoRepoApplyWritesInputWritesUnion.Create>()
        .filter { it.value.collection.toString() == collection }

    private fun postUri(create: ComAtprotoRepoApplyWritesInputWritesUnion.Create) =
        "at://did:plc:alice/app.bsky.feed.post/${create.value.rkey}"

    private fun decodePost(create: ComAtprotoRepoApplyWritesInputWritesUnion.Create): AppBskyFeedPost =
        json.decodeFromJsonElement(create.value.value)

    @Test
    fun orderedLanguageTagsReachEveryRecordInAThread() =
        runTest {
            val writes = captureApplyWrites()
            val tags = listOf("ja", "es", "pt-BR")
            val posts = listOf(DraftPost(text = "one"), DraftPost(text = "two"))
            service.publishThread(ThreadPublishRequest(posts = posts, languages = tags)).getOrThrow()
            val records = creates(writes.captured, "app.bsky.feed.post")
            assertEquals(2, records.size)
            records.forEach { assertEquals(tags, decodePost(it).langs?.map { language -> language.toString() }) }
        }

    @Test
    fun explicitlyUntaggedPostsOmitLanguagesInTheWirePayload() =
        runTest {
            val writes = captureApplyWrites()
            val posts = listOf(DraftPost(text = "123"), DraftPost(text = "456"))
            service.publishThread(ThreadPublishRequest(posts = posts, languages = emptyList())).getOrThrow()
            val records = creates(writes.captured, "app.bsky.feed.post")
            assertEquals(2, records.size)
            records.forEach { assertNull(it.value.value.jsonObject["langs"]) }
        }

    @Test
    fun `three-post reply to nested reply keeps conversation root and chains parents`() =
        runTest {
            val writesSlot = captureApplyWrites()

            val result =
                service.publishThread(
                    ThreadPublishRequest(
                        posts = listOf(DraftPost(text = "one"), DraftPost(text = "two"), DraftPost(text = "three")),
                        replyTo = nestedReplyRef(),
                    ),
                )

            assertTrue(result.isSuccess)
            val posts = creates(writesSlot.captured, "app.bsky.feed.post")
            assertEquals(3, posts.size)
            val records = posts.map(::decodePost)

            records.forEach { record ->
                assertEquals(
                    convRootUri,
                    record.reply!!
                        .root.uri
                        .toString(),
                )
                assertEquals(
                    convRootCid,
                    record.reply!!
                        .root.cid
                        .toString(),
                )
            }
            assertEquals(
                nestedUri,
                records[0]
                    .reply!!
                    .parent.uri
                    .toString(),
            )
            assertEquals(
                nestedCid,
                records[0]
                    .reply!!
                    .parent.cid
                    .toString(),
            )
            assertEquals(
                postUri(posts[0]),
                records[1]
                    .reply!!
                    .parent.uri
                    .toString(),
            )
            assertEquals(
                postUri(posts[1]),
                records[2]
                    .reply!!
                    .parent.uri
                    .toString(),
            )
            // Returned URI is the newly created first post, not the external conversation root.
            assertEquals(listOf(postUri(posts[0])), result.getOrThrow())
        }

    @Test
    fun `new top-level three-post thread roots on post one`() =
        runTest {
            val writesSlot = captureApplyWrites()

            val result =
                service.publishThread(
                    ThreadPublishRequest(
                        posts = listOf(DraftPost(text = "one"), DraftPost(text = "two"), DraftPost(text = "three")),
                    ),
                )

            assertTrue(result.isSuccess)
            val posts = creates(writesSlot.captured, "app.bsky.feed.post")
            val records = posts.map(::decodePost)
            assertNull(records[0].reply)
            assertEquals(
                postUri(posts[0]),
                records[1]
                    .reply!!
                    .root.uri
                    .toString(),
            )
            assertEquals(
                postUri(posts[0]),
                records[2]
                    .reply!!
                    .root.uri
                    .toString(),
            )
            assertEquals(
                postUri(posts[0]),
                records[1]
                    .reply!!
                    .parent.uri
                    .toString(),
            )
            assertEquals(
                postUri(posts[1]),
                records[2]
                    .reply!!
                    .parent.uri
                    .toString(),
            )
            assertEquals(listOf(postUri(posts[0])), result.getOrThrow())
        }

    @Test
    fun `threadgate skipped when post zero is a reply`() =
        runTest {
            val writesSlot = captureApplyWrites()

            service
                .publishThread(
                    ThreadPublishRequest(
                        posts = listOf(DraftPost(text = "one"), DraftPost(text = "two")),
                        replyTo = nestedReplyRef(),
                        threadgate = listOf(ThreadgateSetting.Nobody),
                    ),
                ).getOrThrow()

            assertTrue(creates(writesSlot.captured, "app.bsky.feed.threadgate").isEmpty())
        }

    @Test
    fun `threadgate created for a standalone thread`() =
        runTest {
            val writesSlot = captureApplyWrites()

            service
                .publishThread(
                    ThreadPublishRequest(
                        posts = listOf(DraftPost(text = "one"), DraftPost(text = "two")),
                        threadgate = listOf(ThreadgateSetting.Nobody),
                    ),
                ).getOrThrow()

            val gates = creates(writesSlot.captured, "app.bsky.feed.threadgate")
            assertEquals(1, gates.size)
            assertEquals(creates(writesSlot.captured, "app.bsky.feed.post")[0].value.rkey, gates[0].value.rkey)
        }

    @Test
    fun `sequential createThread reply keeps conversation root and returns first post uri`() =
        runTest {
            val inputs = mutableListOf<ComAtprotoRepoCreateRecordInput>()
            var n = 0
            coEvery {
                atProtoClient.com.atproto.repo
                    .createRecord(capture(inputs))
            } answers {
                n++
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        ComAtprotoRepoCreateRecordOutput(
                            uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.post/p$n"),
                            cid = CID(recordFixtureCid("p$n")),
                        ),
                )
            }

            val result =
                service.createThread(
                    listOf(
                        DraftPost(text = "one", replyTo = nestedReplyRef()) to emptyList<RichTextFacet>(),
                        DraftPost(text = "two") to emptyList(),
                        DraftPost(text = "three") to emptyList(),
                    ),
                )

            assertEquals("at://did:plc:alice/app.bsky.feed.post/p1", result.getOrThrow())
            val records =
                inputs
                    .filter { it.collection.toString() == "app.bsky.feed.post" }
                    .map { json.decodeFromJsonElement<AppBskyFeedPost>(it.record) }
            assertEquals(3, records.size)
            records.forEach {
                assertEquals(
                    convRootUri,
                    it.reply!!
                        .root.uri
                        .toString(),
                )
            }
            assertEquals(
                nestedUri,
                records[0]
                    .reply!!
                    .parent.uri
                    .toString(),
            )
            assertEquals(
                "at://did:plc:alice/app.bsky.feed.post/p1",
                records[1]
                    .reply!!
                    .parent.uri
                    .toString(),
            )
            assertEquals(
                "at://did:plc:alice/app.bsky.feed.post/p2",
                records[2]
                    .reply!!
                    .parent.uri
                    .toString(),
            )
        }

    @Test
    fun `healLegacyReplyRoot swaps in parent reply root`() =
        runTest {
            stubParent(nestedUri, nestedCid, withRoot = true)

            val healed =
                service.healLegacyReplyRoot(
                    ReplyRef(parentUri = nestedUri, parentCid = nestedCid, rootUri = nestedUri, rootCid = nestedCid),
                )

            assertEquals(nestedUri, healed.parentUri)
            assertEquals(convRootUri, healed.rootUri)
            assertEquals(convRootCid, healed.rootCid)
        }

    @Test
    fun `healLegacyReplyRoot keeps ref when parent is top level`() =
        runTest {
            stubParent(convRootUri, convRootCid, withRoot = false)
            val ref = ReplyRef(parentUri = convRootUri, parentCid = convRootCid, rootUri = convRootUri, rootCid = convRootCid)

            assertEquals(ref, service.healLegacyReplyRoot(ref))
        }

    @Test
    fun `resolver reads reply root and ignores partial roots`() {
        val nested =
            buildJsonObject {
                put("text", "x")
                putJsonObject("reply") {
                    putJsonObject("root") {
                        put("uri", convRootUri)
                        put("cid", convRootCid)
                    }
                    putJsonObject("parent") {
                        put("uri", "at://p")
                        put("cid", "c")
                    }
                }
            }
        assertEquals(convRootUri to convRootCid, ReplyRootResolver.rootFromRecord(nested))
        val partial =
            buildJsonObject {
                putJsonObject("reply") { putJsonObject("root") { put("uri", convRootUri) } }
            }
        assertNull(ReplyRootResolver.rootFromRecord(partial))
        assertNull(ReplyRootResolver.rootFromRecord(buildJsonObject { put("text", "top") }))
        assertNotNull(
            ReplyRootResolver.replyRefFor(nestedUri, nestedCid, partial).also {
                assertEquals(nestedUri, it.rootUri)
            },
        )
    }

    private fun stubParent(
        uri: String,
        cid: String,
        withRoot: Boolean,
    ) {
        val record =
            buildJsonObject {
                put("text", "parent")
                if (withRoot) {
                    putJsonObject("reply") {
                        putJsonObject("root") {
                            put("uri", convRootUri)
                            put("cid", convRootCid)
                        }
                        putJsonObject("parent") {
                            put("uri", convRootUri)
                            put("cid", convRootCid)
                        }
                    }
                }
            }
        coEvery {
            atProtoClient.app.bsky.feed
                .getPosts(any())
        } returns
            ATProtoResponse(
                responseCode = 200,
                data =
                    AppBskyFeedGetPostsOutput(
                        posts =
                            listOf(
                                AppBskyFeedDefsPostView(
                                    uri = ATProtocolURI(uri),
                                    cid = CID(cid),
                                    author =
                                        AppBskyActorDefsProfileViewBasic(
                                            did = DID.parse("did:plc:carol"),
                                            handle = Handle("carol.bsky.social"),
                                        ),
                                    record = record,
                                    indexedAt = ATProtocolDate("2026-12-10T12:00:00Z"),
                                ),
                            ),
                    ),
            )
    }
}
