package blue.catbird.data.bluemoji

import blue.catbird.data.outbox.PostOutboxPayload
import blue.catbird.domain.model.DraftPost
import blue.catbird.petrel.core.types.ATProtoLink
import blue.catbird.petrel.core.types.Blob
import blue.catbird.petrel.generated.AppBskyFeedPostEmbedUnion
import blue.catbird.petrel.generated.AppBskyRichtextFacet
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BluemojiCatalogTest {
    private val did = "did:plc:w5pfavrjij2ax3ur34tvbkg2"
    private val uri = "at://$did/blue.moji.collection.item/legacy"
    private val cid = "bafyreigcbejsa3332dexqnqg5t5nx5d46g57u2nndfotuiwjsq3hvsmkfa"
    private val asset = "bafkreid2gz6qqan76e5ixrw2tgrwof5aqhulxj2gqptryn7j7s4og5vepm"
    private val png = Blob(ref = ATProtoLink(asset), size = 1024, mimeType = "image/png")
    private val view =
        buildJsonObject {
            bluemojiRecord("wave", "Waving", png, png).forEach { (key, value) -> put(key, value) }
            put("uri", uri)
            put("did", did)
            put("cid", cid)
        }
    private val item = requireNotNull(view.toBluemoji())

    @Test
    fun publicReadsAndStickerVerification() =
        runTest {
            val adult = JsonObject(view + ("adultOnly" to JsonPrimitive(true)))
            val engine =
                MockEngine { request ->
                    assertNull(request.headers[HttpHeaders.Authorization])
                    assertEquals("moji.blue", request.url.host)
                    val params = request.url.parameters
                    when (request.url.encodedPath.substringAfterLast('/')) {
                        "blue.moji.collection.searchItems" -> {
                            assertEquals("x+y & z", params["q"])
                            assertEquals("a+b=", params["cursor"])
                            respond("""{"items":[$adult,$view,$view],"cursor":"next"}""")
                        }
                        "blue.moji.collection.listCollection" -> {
                            assertEquals(did, params["repo"])
                            respond("""{"items":[$view]}""")
                        }
                        "blue.moji.feed.getTrending" -> respond("""{"items":[{"emoji":{"name":":wave:","uri":"$uri"}}]}""")
                        "blue.moji.collection.getItem" -> {
                            assertEquals(did, params["repo"])
                            assertEquals("legacy", params["name"])
                            respond("""{"item":$view,"uri":"$uri"}""")
                        }
                        asset -> respond(byteArrayOf(1, 2, 3))
                        else -> error("Unexpected URL")
                    }
                }
            HttpClient(engine).use { http ->
                val catalog = BluemojiCatalog(http, mockk())
                val page = catalog.search("x+y & z", cursor = "a+b=")
                assertEquals(listOf(item), page.items)
                assertEquals("next", page.cursor)
                assertEquals(listOf(item), catalog.collection(did).items)
                assertEquals(listOf(item), catalog.search("").items)
                val wire = Json.encodeToString(AppBskyFeedPostEmbedUnion.serializer(), item.stickerEmbed())
                val embed = Json.parseToJsonElement(wire).jsonObject
                assertEquals(MOJI_STICKER, embed.string("\$type"))
                assertEquals(item, catalog.sticker(embed))
                assertTrue(runCatching { catalog.item("not-a-did", ":wave:") }.exceptionOrNull() is IllegalArgumentException)
                val stale = Json.parseToJsonElement(wire.replace(cid, asset)).jsonObject
                assertTrue(runCatching { catalog.sticker(stale) }.isFailure)
            }
        }

    @Test
    fun internationalStrongRefsUseTheAliasButStillRequireAnExactRecordMatch() =
        runTest {
            val name = ":café:"
            val canonical = uri.replace("/legacy", "/xn--caf-dma")
            val source = JsonObject(view + mapOf("uri" to JsonPrimitive(canonical), "name" to JsonPrimitive(name)))
            val expected = requireNotNull(source.toBluemoji())
            val engine =
                MockEngine { request ->
                    assertEquals(name, request.url.parameters["name"])
                    assertEquals(did, request.url.parameters["repo"])
                    respond("""{"uri":"$canonical","item":$source}""")
                }
            HttpClient(engine).use { http ->
                val catalog = BluemojiCatalog(http, mockk())
                val embed = Json.encodeToString(AppBskyFeedPostEmbedUnion.serializer(), expected.stickerEmbed())
                assertEquals(expected, catalog.sticker(Json.parseToJsonElement(embed).jsonObject))
                assertTrue(runCatching { catalog.item(did, name, "$canonical-other", cid) }.isFailure)
                assertTrue(runCatching { catalog.item(did, name, canonical, asset) }.isFailure)
                val text = "😸 :café:"
                val facet = appendBluemojiFacets(text, listOf(BluemojiPlacement(3, text.length, expected)), emptyList()).single()
                val wire = Json.encodeToString(AppBskyRichtextFacet.serializer(), facet)
                val decoded = Json.decodeFromString(AppBskyRichtextFacet.serializer(), wire)
                val ref = requireNotNull(BluemojiClaim.fromFacet(decoded.features.single()))
                assertEquals(5L, decoded.index.byteStart)
                assertEquals(12L, decoded.index.byteEnd)
                assertEquals(expected, catalog.item(ref.did, ref.name, ref.uri, ref.cid))
            }
        }

    @Test
    fun trendingDistinguishesThrottlingFromRemovedOrFilteredItems() =
        runTest {
            var calls = 0
            val engine =
                MockEngine { request ->
                    if (request.url.encodedPath.endsWith("getTrending")) {
                        val visible = """{"emoji":{"name":":wave:","uri":"$uri"}}"""
                        val hidden = """{"emoji":{"name":":wave:","uri":"$uri","adultOnly":true}}"""
                        val malformed = """{"emoji":{"name":":wave:","uri":"$uri","adultOnly":"false"}}"""
                        respond("""{"items":[$visible,$hidden,$malformed]}""")
                    } else {
                        calls++
                        respond("", if (calls == 1) HttpStatusCode.TooManyRequests else HttpStatusCode.Gone)
                    }
                }
            HttpClient(engine).use { http ->
                val catalog = BluemojiCatalog(http, mockk())
                assertTrue(runCatching { catalog.search("") }.isFailure)
                assertTrue(catalog.search("").items.isEmpty())
                assertEquals(2, calls)
            }
        }

    @Test
    fun cacheCombinesConcurrentReadsAndEvictsOldEntries() =
        runTest {
            var requests = 0
            val cache = BluemojiReadCache<Int>(capacity = 1, ttlSeconds = 60)
            val first = async { cache.value("a") { ++requests } }
            val second = async { cache.value("a") { ++requests } }
            assertEquals(first.await(), second.await())
            assertEquals(1, requests)
            cache.store("b", 2)
            assertEquals(2, cache.value("a") { ++requests })
            val expired = BluemojiReadCache<Int>(capacity = 1, ttlSeconds = 0)
            expired.store("a", 3)
            assertEquals(4, expired.value("a") { 4 })
        }

    @Test
    fun finalTextFacetsAreUtf8AndPreserveHistoricalRecordIdentity() {
        val text = "😺 :wave: :wave: :wave:"
        val other = item.copy(uri = item.uri.replace("/legacy", "/other"))
        val placements = listOf(BluemojiPlacement(3, 9, item), BluemojiPlacement(17, 23, other))
        val facets = appendBluemojiFacets(text, placements, emptyList())
        assertEquals(listOf(5L, 19L), facets.map { it.index.byteStart })
        assertEquals(listOf(11L, 25L), facets.map { it.index.byteEnd })
        assertEquals(other.uri, BluemojiClaim.fromFacet(facets.last().features.single())?.uri)
        val wire = Json.encodeToString(AppBskyRichtextFacet.serializer(), facets.first())
        val decoded = Json.decodeFromString(AppBskyRichtextFacet.serializer(), wire)
        assertTrue(wire.contains("blue.moji.richtext.facet#formats_v1"))
        assertEquals(BluemojiClaim(did, ":wave:", uri, cid), BluemojiClaim.fromFacet(decoded.features.single()))
        assertEquals(facets, appendBluemojiFacets(text, placements, facets))
        assertTrue(appendBluemojiFacets("😺 :wove:", placements, emptyList()).isEmpty())
    }

    @Test
    fun queuedPostsKeepSelectionsAndReadLegacyPayloads() {
        val draft = DraftPost(text = ":wave:", bluemojiPlacements = listOf(BluemojiPlacement(0, 6, item)), bluemojiSticker = item)
        val queued = PostOutboxPayload.fromDraftPost(draft)
        val wire = Json.encodeToString(PostOutboxPayload.serializer(), queued)
        val restored = Json.decodeFromString(PostOutboxPayload.serializer(), wire).toDraftPost()
        assertEquals(draft, restored)
        val legacy = Json.decodeFromString(PostOutboxPayload.serializer(), """{"text":"hello"}""").toDraftPost()
        assertEquals(DraftPost(text = "hello"), legacy)
    }

    @Test
    fun noUploadWithoutBlobAndRecordPermissions() {
        fun permitsUpload(scopes: Set<String>): Boolean = gatewayUploadAccess(scopes) == BluemojiUploadAccess.GRANTED
        assertEquals(BluemojiUploadAccess.REQUEST_CREATE, gatewayUploadAccess(setOf("atproto", "blob:*/*")))
        assertEquals(BluemojiUploadAccess.UNAVAILABLE, gatewayUploadAccess(setOf("atproto")))
        assertFalse(permitsUpload(setOf("repo:$MOJI_COLLECTION?action=create")))
        assertTrue(permitsUpload(setOf("transition:generic")))
        assertTrue(permitsUpload(setOf("repo:$MOJI_COLLECTION?action=create", "blob:image/png")))
        assertFalse(permitsUpload(setOf("repo:$MOJI_COLLECTION?action=delete", "blob:image/png")))
    }

    @Test
    fun newRecordsAreVersionOneAndCanRemainInlineOnly() {
        val alias = uploadAlias(" :Wave: ")
        assertEquals("wave", alias)
        listOf("", ".cat", "ab--cd", "a:b", "cat dog", "a".repeat(65)).forEach {
            assertThrows(IllegalArgumentException::class.java) { uploadAlias(it) }
        }
        val record = bluemojiRecord(alias, "Waving", png, null)
        assertEquals(":wave:", record.string("name"))
        assertTrue(record.toString().contains("blue.moji.collection.item#formats_v1"))
        assertFalse(record.containsKey("stickerFormats"))
        assertNull(JsonObject(view + ("did" to JsonPrimitive("did:plc:other"))).toBluemoji())
        assertNull(JsonObject(view + ("adultOnly" to JsonPrimitive("false"))).toBluemoji())
    }
}
