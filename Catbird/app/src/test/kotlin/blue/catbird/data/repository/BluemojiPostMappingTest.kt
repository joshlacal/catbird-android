package blue.catbird.data.repository

import blue.catbird.data.bluemoji.BluemojiClaim
import blue.catbird.data.local.db.AppDatabaseConverters
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.petrel.generated.AppBskyActorDefsViewerState
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsPostViewEmbedUnion
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.ui.components.authoredCaption
import blue.catbird.ui.components.inlineBluemoji
import blue.catbird.ui.richtext.RichTextSpans
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BluemojiPostMappingTest {
    private val did = "did:plc:ewvi7nxzyoun6zhxrhs64oiz"
    private val uri = "at://$did/blue.moji.collection.item/bird"
    private val cid = "bafyreig6tezt4cjl2od6b7l3bntyydf3amyjvkqkgzjv5bgwpj7i5uy7mi"
    private val type = "\$type"
    private val claim = BluemojiClaim(did, ":bird:", uri, cid)
    private val ref = """{"uri":"$uri","cid":"$cid"}"""
    private val facet = """{"$type":"blue.moji.richtext.facet","name":":bird:","did":"$did","record":$ref}"""
    private val sticker = """{"$type":"blue.moji.embed.sticker","sticker":{ "name":":bird:","did":"$did","record":$ref}}"""
    private val record =
        """
        {
          "text":"😸 :bird: fly",
          "facets":[{"index":{"byteStart":5,"byteEnd":11},"features":[$facet]}],
          "embed":$sticker
        }
        """.trimIndent()
    private val metadata =
        """
        "uri":"at://$did/app.bsky.feed.post/3ju",
        "cid":"$cid",
        "author":{"did":"$did","handle":"alice.test"},
        "indexedAt":"2026-01-01T00:00:00Z"
        """.trimIndent()
    private val post = Json.decodeFromString<AppBskyFeedDefsPostView>("""{$metadata,"record":$record}""")

    @Test
    fun onlyExactUnfacetedStickerAliasBelongsToMedia() {
        val media = FeedEmbed.Sticker(claim.name, claim)
        assertEquals("", media.authoredCaption(claim.name, emptyList()))
        assertEquals("", media.copy(claim = null).authoredCaption(claim.name, emptyList()))
        for (text in listOf(" :bird:", ":bird: ", "Fly :bird:", ":Bird:", ":other:")) {
            assertEquals(text, media.authoredCaption(text, emptyList()))
        }
        val features =
            listOf(
                FacetFeature.Bluemoji(claim),
                FacetFeature.Bluemoji(claim.copy(did = "did:plc:other")),
                FacetFeature.Link("https://example.org/bird"),
                FacetFeature.Hashtag("bird"),
            )
        for (feature in features) {
            val facets = listOf(RichTextFacet(0, claim.name.length, feature))
            assertEquals(claim.name, media.authoredCaption(claim.name, facets))
        }
        assertEquals(claim.name, null.authoredCaption(claim.name, emptyList()))
    }

    @Test
    fun missingViewPreservesRecordStickerAndFacetsInFeedAndCache() {
        val feed = requireNotNull(post.toFeedPost())
        assertEquals(FeedEmbed.Sticker(":bird:", claim), feed.embed)
        assertEquals(feed.embed, AppDatabaseConverters.decodeFeedEmbed(AppDatabaseConverters.encodeFeedEmbed(feed.embed)))
        assertEquals(feed.facets, AppDatabaseConverters.decodeFacets(AppDatabaseConverters.encodeFacets(feed.facets)))
        assertEquals(claim, inlineBluemoji(feed.text, feed.facets).single().claim)
    }

    @Test
    fun labeledOrUnanchoredViewNeverUsesRecordFallbackOrUntrustedUrls() {
        val view =
            """{"$type":"blue.moji.embed.sticker#view","sticker":{"name":":bird:","fullsize":"https://t.invalid","record":$ref}}"""

        fun mapped(wire: String): FeedEmbed.Sticker {
            val embed = AppBskyFeedDefsPostViewEmbedUnion.Unexpected(Json.parseToJsonElement(wire))
            return post.copy(embed = embed).postEmbed() as FeedEmbed.Sticker
        }
        assertEquals(claim, mapped(view).claim)
        assertNull(mapped(view.replace(ref, "null")).claim)
        assertNull(mapped(view.replace(ref, """$ref,"labels":[{}]""")).claim)
        assertNull(mapped(view.replace(ref, """$ref,"adultOnly":true""")).claim)
    }

    @Test
    fun projectedDidCannotReplaceMissingRecordInFeedAndQuotedStickers() {
        val view =
            """{"$type":"blue.moji.embed.sticker#view","sticker":{"name":":bird:","fullsize":"https://t.invalid","did":"$did"}}"""
        val projected = Json.decodeFromString<AppBskyFeedDefsPostView>("""{$metadata,"record":$record,"embed":$view}""")
        val fallback = FeedEmbed.Sticker(":bird:", null)
        assertEquals(fallback, projected.postEmbed())
        val quote =
            """
            {"$type":"app.bsky.embed.record#view",
             "record":{"$type":"app.bsky.embed.record#viewRecord",$metadata,"value":$record,"embeds":[$view]}}
            """.trimIndent()
        val embed = Json.decodeFromString<AppBskyFeedDefsPostViewEmbedUnion>(quote).toDomainModel() as FeedEmbed.Record
        assertEquals(fallback, embed.post.embed)
        assertEquals(embed, AppDatabaseConverters.decodeFeedEmbed(AppDatabaseConverters.encodeFeedEmbed(embed)))
    }

    @Test
    fun rawStickerAndInlineFacetStillResolveByDidAndNameWithoutARecord() {
        val legacy = record.replace(""","record":$ref""", "")
        val projected = Json.decodeFromString<AppBskyFeedDefsPostView>("""{$metadata,"record":$legacy}""")
        val alias = claim.copy(uri = null, cid = null)
        assertEquals(FeedEmbed.Sticker(":bird:", alias), projected.postEmbed())
        assertEquals(FacetFeature.Bluemoji(alias), projected.postFacets().single().feature)
    }

    @Test
    fun blockedAndMutedAuthorsDoNotSupplyImageRequests() {
        for (viewer in listOf(AppBskyActorDefsViewerState(blockedBy = true), AppBskyActorDefsViewerState(muted = true))) {
            val hidden = post.copy(author = post.author.copy(viewer = viewer))
            assertNull(hidden.postEmbed())
            assertTrue(hidden.postFacets().isEmpty())
        }
    }

    @Test
    fun quotedStickerAndRichTextSurviveProjectionAndCache() {
        val quote =
            """
            {"$type":"app.bsky.embed.record#view",
             "record":{"$type":"app.bsky.embed.record#viewRecord",$metadata,"value":$record}}
            """.trimIndent()
        val embed = Json.decodeFromString<AppBskyFeedDefsPostViewEmbedUnion>(quote).toDomainModel() as FeedEmbed.Record
        assertEquals(FeedEmbed.Sticker(":bird:", claim), embed.post.embed)
        assertEquals(1, embed.post.facets.size)
        assertEquals(embed, AppDatabaseConverters.decodeFeedEmbed(AppDatabaseConverters.encodeFeedEmbed(embed)))
    }

    @Test
    fun coveredMediaKeepsTheAliasWithoutStartingAnyInlineResolution() {
        val clear = ModerationUi(false, false, false, false, false, null)
        val text = "😸 :bird: fly"
        val facets = post.postFacets()
        val restrictions =
            listOf(
                clear.copy(alert = true),
                clear.copy(noOverride = true),
                clear.copy(blur = true),
                clear.copy(filter = true),
            )
        restrictions.forEach { assertTrue(inlineBluemoji(text, facets, it).isEmpty()) }
        assertEquals(1, inlineBluemoji(text, facets, clear).size)
    }

    @Test
    fun byteBoundariesAndAliasesMustMatchAndLinksAlwaysWin() {
        val original = post.postFacets().single()
        val text = "😸 :bird: fly"
        val match = inlineBluemoji(text, listOf(original, original)).single()
        assertEquals(3, match.start)
        assertEquals(9, match.end)
        assertTrue(inlineBluemoji(text, listOf(original.copy(byteStart = 1))).isEmpty())
        assertTrue(inlineBluemoji(text, listOf(original.copy(byteEnd = 100))).isEmpty())
        assertTrue(inlineBluemoji(text.replace("bird", "hawk"), listOf(original)).isEmpty())
        val link = RichTextFacet(5, 11, FacetFeature.Link("https://example.com/"))
        assertTrue(inlineBluemoji(text, listOf(original, link)).isEmpty())
        assertEquals(1, RichTextSpans.build(text, listOf(original, link)).size)
        val mixed = record.replace(facet, """$facet,{"$type":"app.bsky.richtext.facet#link","uri":"https://example.com/"}""")
        assertEquals(link, parseRecordFacets(Json.parseToJsonElement(mixed)).single())
    }
}
