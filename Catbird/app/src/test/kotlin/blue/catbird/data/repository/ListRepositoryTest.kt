package blue.catbird.data.repository

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.domain.model.ListPurpose
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyGraphDefsListPurpose
import blue.catbird.petrel.generated.AppBskyGraphDefsListView
import blue.catbird.petrel.generated.AppBskyGraphGetListsOutput
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInput
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInputWritesUnion
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesOutput
import blue.catbird.petrel.generated.ComAtprotoRepoListRecordsOutput
import blue.catbird.petrel.generated.ComAtprotoRepoListRecordsRecord
import blue.catbird.petrel.generated.applyWrites
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.getLists
import blue.catbird.petrel.generated.listRecords
import blue.catbird.petrel.generated.uploadBlob
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ListRepositoryTest {
    private val client: ATProtoClient = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private lateinit var repo: ListRepository

    private val myDid = "did:plc:me"
    private val listUri = "at://did:plc:me/app.bsky.graph.list/3kabc"

    @Before
    fun setup() {
        io.mockk.mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoListRecordsKt")
        io.mockk.mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesKt")
        io.mockk.mockkStatic("blue.catbird.petrel.generated.AppBskyGraphGetListsKt")
        every { sessionManager.getSession() } returns
            SessionData(
                did = myDid,
                accessToken = "access",
                refreshToken = "refresh",
                gatewaySessionId = "gateway",
                email = "me@example.com",
                handle = "me.bsky.social",
            )
        repo = ListRepositoryImpl(client, sessionManager)
    }

    @Test
    fun `deleteList removes orphan listitems and list in chunks of 10`() =
        runTest {
            val records =
                (1..23).map { idx ->
                    ComAtprotoRepoListRecordsRecord(
                        uri = ATProtocolURI("at://$myDid/app.bsky.graph.listitem/item$idx"),
                        cid = CID("bafyreicid$idx"),
                        value =
                            buildJsonObject {
                                put("list", listUri)
                                put("subject", "did:plc:user$idx")
                            },
                    )
                }

            coEvery {
                client.com.atproto.repo
                    .listRecords(any())
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        ComAtprotoRepoListRecordsOutput(
                            records = records,
                            cursor = null,
                        ),
                )

            val writesSlots = mutableListOf<ComAtprotoRepoApplyWritesInput>()
            coEvery {
                client.com.atproto.repo
                    .applyWrites(capture(writesSlots))
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = ComAtprotoRepoApplyWritesOutput(),
                )

            repo.deleteList(listUri).getOrThrow()

            // 23 items + 1 list record = 24 deletes -> 3 chunks (10, 10, 4)
            assertEquals(3, writesSlots.size)
            assertEquals(10, writesSlots[0].writes.size)
            assertEquals(10, writesSlots[1].writes.size)
            assertEquals(4, writesSlots[2].writes.size)

            assertTrue(
                writesSlots.last().writes.any {
                    (it as? ComAtprotoRepoApplyWritesInputWritesUnion.Delete)?.value?.collection?.toString() == "app.bsky.graph.list"
                },
            )
        }

    @Test
    fun `getAllUserLists accumulates across pagination`() =
        runTest {
            val list1 = createDefsListView("1", "List 1", AppBskyGraphDefsListPurpose.APP_BSKY_GRAPH_DEFS_CURATELIST)
            val list2 = createDefsListView("2", "List 2", AppBskyGraphDefsListPurpose.APP_BSKY_GRAPH_DEFS_CURATELIST)

            coEvery {
                client.app.bsky.graph
                    .getLists(match { it.cursor == null })
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        AppBskyGraphGetListsOutput(
                            lists = listOf(list1),
                            cursor = "cursor1",
                        ),
                )
            coEvery {
                client.app.bsky.graph
                    .getLists(match { it.cursor == "cursor1" })
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        AppBskyGraphGetListsOutput(
                            lists = listOf(list2),
                            cursor = null,
                        ),
                )

            val all = repo.getAllUserLists(myDid).getOrThrow()
            assertEquals(2, all.size)
            assertEquals("List 1", all[0].name)
            assertEquals("List 2", all[1].name)
        }

    @Test
    fun `createList passes avatar through sanitizer before uploadBlob`() =
        runTest {
            io.mockk.mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoUploadBlobKt")
            io.mockk.mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordKt")
            val raw = byteArrayOf(1, 2, 3, 4)
            val stripped = byteArrayOf(9, 8, 7)
            (repo as ListRepositoryImpl).avatarCompressor = { input ->
                assertTrue(input.contentEquals(raw))
                stripped
            }

            val uploadSlot = io.mockk.slot<blue.catbird.petrel.generated.ComAtprotoRepoUploadBlobInput>()
            coEvery {
                client.com.atproto.repo
                    .uploadBlob(capture(uploadSlot))
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        blue.catbird.petrel.generated.ComAtprotoRepoUploadBlobOutput(
                            blob =
                                blue.catbird.petrel.core.types.Blob(
                                    type = "blob",
                                    mimeType = "image/jpeg",
                                    size = stripped.size,
                                    ref =
                                        blue.catbird.petrel.core.types
                                            .ATProtoLink("bafyreiblob"),
                                ),
                        ),
                )
            coEvery {
                client.com.atproto.repo
                    .createRecord(any())
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput(
                            uri = ATProtocolURI(listUri),
                            cid = CID("bafyreicid"),
                        ),
                )

            val result = repo.createList("Test", ListPurpose.CURATE_LIST, avatar = raw)
            assertTrue(result.isSuccess)
            assertTrue(uploadSlot.captured.data.contentEquals(stripped))
        }

    @Test
    fun `createList rejects undecodable avatar without calling uploadBlob`() =
        runTest {
            io.mockk.mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoUploadBlobKt")
            (repo as ListRepositoryImpl).avatarCompressor = {
                throw IllegalArgumentException("Avatar file could not be decoded as a valid image")
            }

            val result = repo.createList("Bad", ListPurpose.CURATE_LIST, avatar = byteArrayOf(0, 1, 2))
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is IllegalArgumentException)
            coVerify(exactly = 0) {
                client.com.atproto.repo
                    .uploadBlob(any())
            }
        }

    @Test
    fun `addMembersBatch chunks 125 members into 50, 50, and 25 applyWrites calls`() =
        runTest {
            val writesSlots = mutableListOf<ComAtprotoRepoApplyWritesInput>()
            coEvery {
                client.com.atproto.repo
                    .applyWrites(capture(writesSlots))
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = ComAtprotoRepoApplyWritesOutput(),
                )

            val dids = (1..125).map { "did:plc:user$it" }
            val result = repo.addMembersBatch(listUri, dids)

            assertTrue(result.isSuccess)
            assertEquals(3, writesSlots.size)
            assertEquals(listOf(50, 50, 25), writesSlots.map { it.writes.size })

            val writtenSubjects =
                writesSlots.flatMap { input ->
                    input.writes.map { write ->
                        val create = (write as ComAtprotoRepoApplyWritesInputWritesUnion.Create).value
                        assertEquals("app.bsky.graph.listitem", create.collection.toString())
                        val obj = create.value as JsonObject
                        assertEquals(listUri, obj["list"]?.jsonPrimitive?.contentOrNull)
                        obj["subject"]?.jsonPrimitive?.contentOrNull
                    }
                }
            assertEquals(dids, writtenSubjects)
        }

    @Test
    fun `addMembersBatch writes 150 members in 3 applyWrites calls and zero createRecord calls`() =
        runTest {
            io.mockk.mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordKt")
            val writesSlots = mutableListOf<ComAtprotoRepoApplyWritesInput>()
            coEvery {
                client.com.atproto.repo
                    .applyWrites(capture(writesSlots))
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = ComAtprotoRepoApplyWritesOutput(),
                )

            val dids = (1..150).map { "did:plc:member$it" }
            val result = repo.addMembersBatch(listUri, dids)

            assertTrue(result.isSuccess)
            assertEquals(3, writesSlots.size)
            assertEquals(listOf(50, 50, 50), writesSlots.map { it.writes.size })
            coVerify(exactly = 3) {
                any<ATProtoClient.Com.Atproto.Repo>().applyWrites(any())
            }
            coVerify(exactly = 0) {
                any<ATProtoClient.Com.Atproto.Repo>().createRecord(any())
            }
        }

    @Test
    fun `addMembersBatch returns success with zero network calls for empty input`() =
        runTest {
            val result = repo.addMembersBatch(listUri, emptyList())

            assertTrue(result.isSuccess)
            coVerify(exactly = 0) {
                client.com.atproto.repo
                    .applyWrites(any())
            }
        }

    @Test
    fun `addMembersBatch deduplicates duplicate DIDs`() =
        runTest {
            val writesSlots = mutableListOf<ComAtprotoRepoApplyWritesInput>()
            coEvery {
                client.com.atproto.repo
                    .applyWrites(capture(writesSlots))
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = ComAtprotoRepoApplyWritesOutput(),
                )

            val dids = listOf("did:plc:a", "did:plc:b", "did:plc:a", "did:plc:c", "did:plc:b")
            val result = repo.addMembersBatch(listUri, dids)

            assertTrue(result.isSuccess)
            assertEquals(1, writesSlots.size)
            val subjects =
                writesSlots.single().writes.map { write ->
                    val create = (write as ComAtprotoRepoApplyWritesInputWritesUnion.Create).value
                    (create.value as JsonObject)["subject"]?.jsonPrimitive?.contentOrNull
                }
            assertEquals(listOf("did:plc:a", "did:plc:b", "did:plc:c"), subjects)
        }

    @Test
    fun `addMembersBatch returns failure on non-2xx chunk response and stops remaining chunks`() =
        runTest {
            coEvery {
                client.com.atproto.repo
                    .applyWrites(any())
            } returnsMany
                listOf(
                    ATProtoResponse(
                        responseCode = 200,
                        data = ComAtprotoRepoApplyWritesOutput(),
                    ),
                    ATProtoResponse(
                        responseCode = 429,
                        data = null,
                        errorBody = "RateLimitExceeded",
                    ),
                    ATProtoResponse(
                        responseCode = 200,
                        data = ComAtprotoRepoApplyWritesOutput(),
                    ),
                )

            val dids = (1..125).map { "did:plc:user$it" }
            val result = repo.addMembersBatch(listUri, dids)

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is IllegalStateException)
            coVerify(exactly = 2) {
                client.com.atproto.repo
                    .applyWrites(any())
            }
        }

    private fun createDefsListView(
        rkey: String,
        name: String,
        purpose: AppBskyGraphDefsListPurpose,
    ): AppBskyGraphDefsListView {
        return AppBskyGraphDefsListView(
            uri = ATProtocolURI("at://$myDid/app.bsky.graph.list/$rkey"),
            cid = CID("bafyreicid$rkey"),
            name = name,
            purpose = purpose,
            creator =
                AppBskyActorDefsProfileView(
                    did = DID.parse(myDid),
                    handle = Handle("me.bsky.social"),
                ),
            indexedAt = ATProtocolDate("2026-01-01T00:00:00Z"),
        )
    }
}
