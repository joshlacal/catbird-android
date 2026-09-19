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
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesDelete
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInput
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInputWritesUnion
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesOutput
import blue.catbird.petrel.generated.ComAtprotoRepoListRecordsOutput
import blue.catbird.petrel.generated.ComAtprotoRepoListRecordsRecord
import blue.catbird.petrel.generated.applyWrites
import blue.catbird.petrel.generated.getLists
import blue.catbird.petrel.generated.listRecords
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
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
        every { sessionManager.getSession() } returns SessionData(
            did = myDid,
            accessToken = "access",
            refreshToken = "refresh",
            gatewaySessionId = "gateway",
            email = "me@example.com",
            handle = "me.bsky.social"
        )
        repo = ListRepositoryImpl(client, sessionManager)
    }

    @Test
    fun `deleteList removes orphan listitems and list in chunks of 10`() = runTest {
        val records = (1..23).map { idx ->
            ComAtprotoRepoListRecordsRecord(
                uri = ATProtocolURI("at://$myDid/app.bsky.graph.listitem/item$idx"),
                cid = CID("bafyreicid$idx"),
                value = buildJsonObject {
                    put("list", listUri)
                    put("subject", "did:plc:user$idx")
                }
            )
        }

        coEvery { client.com.atproto.repo.listRecords(any()) } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoListRecordsOutput(
                records = records,
                cursor = null
            )
        )

        val writesSlots = mutableListOf<ComAtprotoRepoApplyWritesInput>()
        coEvery { client.com.atproto.repo.applyWrites(capture(writesSlots)) } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoApplyWritesOutput()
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
            }
        )
    }

    @Test
    fun `getAllUserLists accumulates across pagination`() = runTest {
        val list1 = createDefsListView("1", "List 1", AppBskyGraphDefsListPurpose.APP_BSKY_GRAPH_DEFS_CURATELIST)
        val list2 = createDefsListView("2", "List 2", AppBskyGraphDefsListPurpose.APP_BSKY_GRAPH_DEFS_CURATELIST)

        coEvery { client.app.bsky.graph.getLists(match { it.cursor == null }) } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyGraphGetListsOutput(
                lists = listOf(list1),
                cursor = "cursor1"
            )
        )
        coEvery { client.app.bsky.graph.getLists(match { it.cursor == "cursor1" }) } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyGraphGetListsOutput(
                lists = listOf(list2),
                cursor = null
            )
        )

        val all = repo.getAllUserLists(myDid).getOrThrow()
        assertEquals(2, all.size)
        assertEquals("List 1", all[0].name)
        assertEquals("List 2", all[1].name)
    }

    private fun createDefsListView(rkey: String, name: String, purpose: AppBskyGraphDefsListPurpose): AppBskyGraphDefsListView {
        return AppBskyGraphDefsListView(
            uri = ATProtocolURI("at://$myDid/app.bsky.graph.list/$rkey"),
            cid = CID("bafyreicid$rkey"),
            name = name,
            purpose = purpose,
            creator = AppBskyActorDefsProfileView(
                did = DID.parse(myDid),
                handle = Handle("me.bsky.social"),
            ),
            indexedAt = ATProtocolDate("2026-01-01T00:00:00Z"),
        )
    }
}
