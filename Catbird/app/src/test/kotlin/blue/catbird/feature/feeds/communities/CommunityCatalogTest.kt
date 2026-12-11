package blue.catbird.feature.feeds.communities

import blue.catbird.R
import blue.catbird.petrel.auth.gateway.InMemoryGatewaySessionStorage
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.configureGateway
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.petrel.network.NetworkService
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList

class CommunityCatalogTest {
    @Test
    fun readsCatalogAndDetailsAsSelectedAccountWithOpaqueSearchCursor() =
        runBlocking {
            val requests = CopyOnWriteArrayList<List<String?>>()
            val summary =
                """
                {"communityId":7,"title":"Birders","description":"Field notes","sceneId":1,"sceneSlug":"outdoors",
                 "sceneTitle":"Outdoors","macroCategory":"Nature","symbolName":"leaf","eligibleCount":2,"postCoherenceBps":0,
                 "socialCoherenceBps":0,"curatedListTags":[],"neighborCommunityIds":[],"samplePostUris":[],"sampleAccountDids":[],
                 "feedGeneratorUris":[],"starterPackUris":[]}
                """.trimIndent()
            val list = """{"catalogVersion":"v1","totalCount":1,"scenes":[],"cursor":"next","communities":[$summary]}"""
            val detail = """{"catalogVersion":"v1","community":$summary,"members":[],"samplePosts":[],"neighborCommunities":[]}"""
            val engine =
                MockEngine { request ->
                    requests.add(
                        listOf(
                            request.method.value,
                            request.url.encodedPath,
                            request.headers["Authorization"],
                            request.headers["atproto-proxy"],
                            request.url.encodedQuery,
                        ),
                    )
                    val body = if (request.url.encodedPath.endsWith(".listCommunities")) list else detail
                    respond(
                        content = body,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
            val origin = "http://127.0.0.1:8080"
            val client = ATProtoClient(NetworkService(origin, client = HttpClient(engine)))
            val sessions = InMemoryGatewaySessionStorage()
            val gateway = client.configureGateway(origin, "http://127.0.0.1:8080/callback", sessions, sessions, HttpClient(engine))
            try {
                val did = "did:plc:222222222222222222222222"
                sessions.saveSession(did, "catalog-fixture")
                val catalog = CommunityCatalog(client, mockk())
                val page = catalog.page(did, " skies & water ", "p+/=2")
                assertEquals("next", page.cursor)
                assertEquals(page.entries.single(), catalog.detail(did, 7).summary)
                val methods = listOf("listCommunities", "getCommunity")
                val expected =
                    methods.map {
                        listOf("GET", "/xrpc/blue.catbird.intel.$it", "Bearer catalog-fixture", "did:web:intel.catbird.blue#catbird_intel")
                    }
                assertEquals(expected, requests.map { it.take(4) })
                val query =
                    requests.first().last().orEmpty().split("&").associate {
                        val (name, value) = it.split("=", limit = 2)
                        name to URLDecoder.decode(value, "UTF-8")
                    }
                assertEquals(mapOf("q" to "skies & water", "limit" to "24", "cursor" to "p+/=2"), query)
                assertNull(client.networkService.getServiceDID("blue.catbird.intel.createSnapshot"))
            } finally {
                gateway.close()
                client.close()
            }
        }

    @Test
    fun mergesRepeatedCommunitiesAndStopsOnRepeatedCursor() {
        val summary = CommunitySummary(7, "Birders", "Field notes", "Outdoors")
        val state = CommunityState(entries = listOf(summary), cursor = "same")
        val next = state.append(CommunityPage(listOf(summary, summary.copy(id = 9)), "same"), "same")
        assertEquals(listOf(7L, 9L), next.entries.map { it.id })
        assertNull(next.cursor)
        val failure = assertThrows(CatalogFailure::class.java) { ATProtoResponse<String>(403, null).catalogData() }
        assertEquals(R.string.communities_denied, failure.messageRes)
    }
}
