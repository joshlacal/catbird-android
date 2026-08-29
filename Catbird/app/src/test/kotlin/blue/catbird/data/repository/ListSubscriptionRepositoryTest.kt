package blue.catbird.data.repository

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListPurpose
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyGraphDefsListPurpose
import blue.catbird.petrel.generated.AppBskyGraphDefsListView
import blue.catbird.petrel.generated.AppBskyGraphGetListBlocksOutput
import blue.catbird.petrel.generated.AppBskyGraphGetListMutesOutput
import blue.catbird.petrel.generated.AppBskyGraphMuteActorListInput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.petrel.generated.getListBlocks
import blue.catbird.petrel.generated.getListMutes
import blue.catbird.petrel.generated.muteActorList
import blue.catbird.petrel.generated.unmuteActorList
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ListSubscriptionRepositoryTest {

    private val client: ATProtoClient = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val listRepository: ListRepository = mockk(relaxed = true)
    private lateinit var repo: ListSubscriptionRepository

    @Before
    fun setup() {
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyGraphMuteActorListKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyGraphUnmuteActorListKt")
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordKt")
        every { sessionManager.getSession() } returns SessionData(
            did = "did:plc:me",
            accessToken = "access",
            refreshToken = "refresh",
            gatewaySessionId = "gateway",
            email = "me@example.com",
            handle = "me.bsky.social"
        )
        repo = ListSubscriptionRepositoryImpl(client, sessionManager, listRepository)
    }

    @Test
    fun `blockList creates listblock record and returns its uri`() = runTest {
        val listUri = "at://did:plc:other/app.bsky.graph.list/123"
        val createdBlockUri = "at://did:plc:me/app.bsky.graph.listblock/3kabc"

        val inputSlot = slot<ComAtprotoRepoCreateRecordInput>()
        coEvery {
            client.com.atproto.repo.createRecord(capture(inputSlot))
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoCreateRecordOutput(
                uri = ATProtocolURI(createdBlockUri),
                cid = CID("bafyreicid"),
            ),
        )
        coEvery { listRepository.awaitListVisible(listUri, any()) } returns true

        val resultUri = repo.blockList(listUri).getOrThrow()

        assertEquals(createdBlockUri, resultUri)
        assertEquals("app.bsky.graph.listblock", inputSlot.captured.collection.toString())
    }

    @Test
    fun `muteList calls muteActorList on client`() = runTest {
        val listUri = "at://did:plc:other/app.bsky.graph.list/123"
        val inputSlot = slot<AppBskyGraphMuteActorListInput>()
        coEvery {
            client.app.bsky.graph.muteActorList(capture(inputSlot))
        } returns ATProtoResponse(
            responseCode = 200,
            data = Unit,
        )
        coEvery { listRepository.awaitListVisible(listUri, any()) } returns true

        val result = repo.muteList(listUri)
        assertTrue(result.isSuccess)
        assertEquals(listUri, inputSlot.captured.list.toString())
    }
}
