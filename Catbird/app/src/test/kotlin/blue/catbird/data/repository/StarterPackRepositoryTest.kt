package blue.catbird.data.repository

import blue.catbird.util.recordFixtureCid
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyGraphDefsStarterPackView
import blue.catbird.petrel.generated.AppBskyGraphGetStarterPackOutput
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInput
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesOutput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput
import blue.catbird.petrel.generated.applyWrites
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.getStarterPack
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class StarterPackRepositoryTest {

    private val client: ATProtoClient = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val listRepository: ListRepository = mockk(relaxed = true)
    private lateinit var repo: StarterPackRepository

    private val myDid = "did:plc:me"
    private val packUri = "at://$myDid/app.bsky.graph.starterpack/3kpack"
    private val refListUri = "at://$myDid/app.bsky.graph.list/3kreflist"

    @Before
    fun setup() {
        io.mockk.mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordKt")
        io.mockk.mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesKt")
        io.mockk.mockkStatic("blue.catbird.petrel.generated.AppBskyGraphGetStarterPackKt")
        every { sessionManager.getSession() } returns SessionData(
            did = myDid,
            accessToken = "access",
            refreshToken = "refresh",
            gatewaySessionId = "gateway",
            email = "me@example.com",
            handle = "me.bsky.social"
        )
        repo = StarterPackRepositoryImpl(client, sessionManager, listRepository)
    }

    @Test
    fun `createStarterPack writes referencelist then listitems then pack record`() = runTest {
        val created = mutableListOf<ComAtprotoRepoCreateRecordInput>()
        coEvery { client.com.atproto.repo.createRecord(capture(created)) } returnsMany listOf(
            ATProtoResponse(
                responseCode = 200,
                data = ComAtprotoRepoCreateRecordOutput(uri = ATProtocolURI(refListUri), cid = CID(recordFixtureCid("reference list")))
            ),
            ATProtoResponse(
                responseCode = 200,
                data = ComAtprotoRepoCreateRecordOutput(uri = ATProtocolURI(packUri), cid = CID(recordFixtureCid("starter pack")))
            ),
        )

        coEvery { client.com.atproto.repo.applyWrites(any()) } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoApplyWritesOutput()
        )

        val starterPackView = AppBskyGraphDefsStarterPackView(
            uri = ATProtocolURI(packUri),
            cid = CID(recordFixtureCid("starter pack")),
            record = buildJsonObject {
                put("name", "My Pack")
                put("createdAt", "2026-01-01T00:00:00Z")
            },
            creator = blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic(
                did = DID.parse(myDid),
                handle = Handle("me.bsky.social"),
            ),
            indexedAt = ATProtocolDate("2026-01-01T00:00:00Z"),
        )
        coEvery { client.app.bsky.graph.getStarterPack(any()) } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyGraphGetStarterPackOutput(starterPack = starterPackView)
        )

        val profileDids = List(60) { "did:plc:p$it" }
        val uri = repo.createStarterPack("My Pack", null, profileDids = profileDids, feedUris = emptyList()).getOrThrow()

        assertEquals(packUri, uri)
        assertEquals("app.bsky.graph.list", created[0].collection.toString())
        assertEquals("app.bsky.graph.starterpack", created[1].collection.toString())
        coVerify(exactly = 2) { any<ATProtoClient.Com.Atproto.Repo>().applyWrites(any()) } // 60 items -> 50 + 10
    }
}
