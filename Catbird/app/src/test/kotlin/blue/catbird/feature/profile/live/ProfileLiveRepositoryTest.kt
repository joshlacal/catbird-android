package blue.catbird.feature.profile.live

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.repository.LinkResolver
import blue.catbird.data.repository.ResolvedLink
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoGetRecordOutput
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordInput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.petrel.generated.getRecord
import blue.catbird.petrel.generated.putRecord
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.services.live.LiveStatusResolver
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ProfileLiveRepositoryTest {
    private val did = "did:plc:ewvi7nxzyoun6zhxrhs64oiz"
    private val cid = CID("bafyreig6tezt4cjl2od6b7l3bntyydf3amyjvkqkgzjv5bgwpj7i5uy7mi")
    private val uri = ATProtocolURI("at://$did/app.bsky.actor.status/self")
    private val accountDid = MutableStateFlow<String?>(did)
    private val client = mockk<ATProtoClient>(relaxed = true)
    private val accounts = mockk<AccountManager> { every { currentDid } returns accountDid }
    private val json = Json { ignoreUnknownKeys = true }
    private val links = mockk<LinkResolver>()
    private val repository = ProfileLiveRepository(client, accounts, json, links)
    private val stubs =
        listOf("Get", "Create", "Put", "Delete")
            .map {
                "blue.catbird.petrel.generated.ComAtprotoRepo${it}RecordKt"
            }.toTypedArray()

    @Before fun prepare() {
        mockkStatic(*stubs)
        coEvery { links.resolve(any()) } answers {
            Result.success(ResolvedLink.External(firstArg(), "Live from the marsh", "Bird survey", null))
        }
    }

    @After fun cleanUp() {
        unmockkStatic(*stubs)
    }

    @Test fun recognizesSportsStreamProvidersAndTheirBoundaries() {
        assertEquals("nba.com", LiveStatusResolver.streamHost("https://watch.nba.com/live"))
        assertEquals("nba.smart.link", LiveStatusResolver.streamHost("https://nba.smart.link/watch"))
        assertEquals("nba.smart.link", LiveStatusResolver.streamHost("https://watch.nba.smart.link/live"))
        assertEquals("espn.com", LiveStatusResolver.streamHost("https://www.espn.com/watch"))
        assertNull(LiveStatusResolver.streamHost("https://another.smart.link/watch"))
        assertNull(LiveStatusResolver.streamHost("https://nba.smart.link.example.org/watch"))
        assertNull(LiveStatusResolver.streamHost("http://espn.com/watch"))
        assertNull(LiveStatusResolver.streamHost("https://guest@espn.com/watch"))
    }

    @Test fun missingStatusUsesCreateOnlyAndValidatesLinksAndAccount() =
        runTest {
            coEvery {
                client.com.atproto.repo
                    .getRecord(any())
            } returns ATProtoResponse(400, null, """{"error":"RecordNotFound"}""")
            assertNull(repository.load(did))
            val create = slot<ComAtprotoRepoCreateRecordInput>()
            coEvery {
                client.com.atproto.repo
                    .createRecord(capture(create))
            } returns
                ATProtoResponse(200, ComAtprotoRepoCreateRecordOutput(uri, cid))
            repository.publish(did, null, "https://www.twitch.tv/catbird", 60)
            assertEquals("self", create.captured.rkey)
            val record = create.captured.record.jsonObject
            assertEquals("app.bsky.actor.status", record["\$type"]?.jsonPrimitive?.content)
            assertEquals("app.bsky.actor.status#live", record["status"]?.jsonPrimitive?.content)
            assertEquals("60", record["durationMinutes"]?.jsonPrimitive?.content)
            val external = requireNotNull(record["embed"]?.jsonObject?.get("external")?.jsonObject)
            assertEquals("Live from the marsh", external["title"]?.jsonPrimitive?.content)
            assertEquals("Bird survey", external["description"]?.jsonPrimitive?.content)
            assertTrue(runCatching { repository.publish(did, null, "http://www.twitch.tv/test", 60) }.isFailure)
            accountDid.value = "did:plc:anotheruser"
            assertTrue(runCatching { repository.publish(did, null, "https://www.twitch.tv/test", 60) }.isFailure)
            coVerify(exactly = 1) {
                client.com.atproto.repo
                    .createRecord(any())
            }
            coVerify(exactly = 0) {
                client.com.atproto.repo
                    .putRecord(any())
            }
        }

    @Test fun concurrentUpdateUsesViewedCidForPutAndDelete() =
        runTest {
            val record =
                json.parseToJsonElement(
                    """{"status":"app.bsky.actor.status#live","createdAt":"2026-01-01T00:00:00Z","futureField":"keep"}""",
                )
            coEvery {
                client.com.atproto.repo
                    .getRecord(any())
            } returns ATProtoResponse(200, ComAtprotoRepoGetRecordOutput(uri, cid, record))
            val previous = requireNotNull(repository.load(did))
            val put = slot<ComAtprotoRepoPutRecordInput>()
            val delete = slot<ComAtprotoRepoDeleteRecordInput>()
            coEvery {
                client.com.atproto.repo
                    .putRecord(capture(put))
            } returns ATProtoResponse(400, null, """{"error":"InvalidSwap"}""")
            coEvery {
                client.com.atproto.repo
                    .deleteRecord(capture(delete))
            } returns ATProtoResponse(400, null, """{"error":"InvalidSwap"}""")
            assertTrue(
                runCatching {
                    repository.publish(
                        did,
                        previous,
                        "https://stream.place/catbird",
                        30,
                    )
                }.exceptionOrNull() is LiveStatusChanged,
            )
            assertTrue(runCatching { repository.stop(did, previous) }.exceptionOrNull() is LiveStatusChanged)
            assertEquals(cid, put.captured.swapRecord)
            assertEquals(cid, delete.captured.swapRecord)
            assertEquals(
                "keep",
                put.captured.record.jsonObject["futureField"]
                    ?.jsonPrimitive
                    ?.content,
            )
            coVerify(exactly = 0) {
                client.com.atproto.repo
                    .createRecord(any())
            }
        }
}
