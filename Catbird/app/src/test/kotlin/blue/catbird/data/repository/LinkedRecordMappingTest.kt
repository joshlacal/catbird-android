package blue.catbird.data.repository

import blue.catbird.data.local.db.AppDatabaseConverters
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.petrel.generated.AppBskyFeedDefsPostViewEmbedUnion
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkedRecordMappingTest {
    private val did = "did:plc:ewvi7nxzyoun6zhxrhs64oiz"
    private val json = Json { ignoreUnknownKeys = true }

    private fun embed(
        collection: String,
        viewType: String,
        fields: JsonObjectBuilder.() -> Unit,
    ): FeedEmbed? {
        val envelope =
            buildJsonObject {
                put("\$type", "app.bsky.embed.record#view")
                putJsonObject("record") {
                    put("\$type", viewType)
                    put("uri", "at://$did/$collection/3ju")
                    put("cid", "bafyreig6tezt4cjl2od6b7l3bntyydf3amyjvkqkgzjv5bgwpj7i5uy7mi")
                    put("indexedAt", "2026-12-08T12:30:00Z")
                    putJsonObject("creator") {
                        put("did", did)
                        put("handle", "robin.test")
                        put("displayName", "Robin")
                    }
                    fields()
                }
            }
        return json.decodeFromString<AppBskyFeedDefsPostViewEmbedUnion>(envelope.toString()).toDomainModel()
    }

    @Test
    fun embeddedNonPostRecordsMapToTheirOwnDestinationsAndSurviveTheFeedCache() {
        val feed =
            embed("app.bsky.feed.generator", "app.bsky.feed.defs#generatorView") {
                put("did", did)
                put("displayName", "Bird spotting")
            }
        val list =
            embed("app.bsky.graph.list", "app.bsky.graph.defs#listView") {
                put("name", "Birders")
                put("purpose", "app.bsky.graph.defs#curatelist")
            }
        val labeler = embed("app.bsky.labeler.service", "app.bsky.labeler.defs#labelerView") {}
        val pack =
            embed("app.bsky.graph.starterpack", "app.bsky.graph.defs#starterPackViewBasic") {
                putJsonObject("record") { put("name", "Start birding") }
            }
        for ((value, expected) in listOf(
            feed to FeedEmbed.LinkedRecord("Feed", "Bird spotting", "https://bsky.app/profile/$did/feed/3ju"),
            list to FeedEmbed.LinkedRecord("List", "Birders", "https://bsky.app/profile/$did/lists/3ju"),
            labeler to FeedEmbed.LinkedRecord("Labeling service", "Robin", "https://bsky.app/profile/$did"),
            pack to FeedEmbed.LinkedRecord("Starter pack", "Start birding", "https://bsky.app/starter-pack/$did/3ju"),
        )) {
            assertEquals(expected, value)
            assertEquals(expected, AppDatabaseConverters.decodeFeedEmbed(AppDatabaseConverters.encodeFeedEmbed(value)))
        }
    }

    @Test
    fun tileOpensOnlyTheCanonicalViewerAndBlockedAuthorProducesNoLink() {
        fun tile(blocked: Boolean) =
            embed("ing.dasl.masl", "app.bsky.embed.record#viewRecord") {
                putJsonObject("author") {
                    put("did", did)
                    put("handle", "robin.test")
                    putJsonObject("viewer") { put("blockedBy", blocked) }
                }
                putJsonObject("value") {
                    putJsonObject("tile") {
                        put("name", "Bird map")
                        put("url", "https://example.org/unrelated")
                    }
                }
            }
        assertEquals(FeedEmbed.LinkedRecord("Web tile", "Bird map", "https://appmosphe.re/$did/3ju"), tile(false))
        assertNull(tile(true))
    }

    @Test
    fun mismatchedRecordCollectionHasNoDestination() {
        val view =
            embed("ing.dasl.masl", "app.bsky.feed.defs#generatorView") {
                put("did", did)
                put("displayName", "Feed")
            }
        assertNull(view)
    }
}
