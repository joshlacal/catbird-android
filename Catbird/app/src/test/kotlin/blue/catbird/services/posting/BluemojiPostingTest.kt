package blue.catbird.services.posting

import android.content.Context
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.bluemoji.BluemojiClaim
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.data.bluemoji.BluemojiPlacement
import blue.catbird.data.outbox.PostOutboxPayload
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.editText
import blue.catbird.feature.composer.state.insertBluemoji
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.petrel.generated.AppBskyRichtextFacetFeaturesUnion
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInput
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInputWritesUnion
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesOutput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput
import blue.catbird.petrel.generated.applyWrites
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.util.recordFixtureCid
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class BluemojiPostingTest {
    private val did = "did:plc:w5pfavrjij2ax3ur34tvbkg2"
    private val item =
        BluemojiItem(
            uri = "at://$did/blue.moji.collection.item/legacy",
            cid = recordFixtureCid("emoji"),
            did = did,
            name = ":wave:",
            alt = "Wave",
            inlineFormats = mapOf("png_128" to "bafkreid2gz6qqan76e5ixrw2tgrwof5aqhulxj2gqptryn7j7s4og5vepm"),
        )
    private val url = "https://example.com/post"
    private val client = mockk<ATProtoClient>(relaxed = true)
    private val session = mockk<SessionManager>()
    private val json = Json { ignoreUnknownKeys = true }
    private val service =
        PostingService(
            atProtoClient = client,
            facetDetector = FacetDetector(client),
            sessionManager = session,
            json = json,
            httpClient = mockk(relaxed = true),
            context = mockk<Context>(relaxed = true),
        )

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesKt")
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordKt")
        every { session.getSession() } returns
            SessionData(did = did, handle = "test.example", accessToken = "test", refreshToken = "test", email = null)
    }

    @After
    fun tearDown() {
        unmockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesKt")
        unmockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordKt")
    }

    private suspend fun send(
        post: DraftPost,
        facets: List<RichTextFacet> = emptyList(),
    ): AppBskyFeedPost {
        val request = slot<ComAtprotoRepoCreateRecordInput>()
        coEvery {
            client.com.atproto.repo
                .createRecord(capture(request))
        } returns
            ATProtoResponse(
                responseCode = 200,
                data =
                    ComAtprotoRepoCreateRecordOutput(
                        uri = ATProtocolURI("at://$did/app.bsky.feed.post/test"),
                        cid = CID(recordFixtureCid("post")),
                    ),
            )
        service.createPost(post, facets).getOrThrow()
        return json.decodeFromJsonElement(request.captured.record)
    }

    private fun adjacent(prefix: String): DraftPost {
        val inserted = ComposerPostDraft(text = prefix).insertBluemoji(item, prefix.length, prefix.length)
        val joined = inserted.draft.editText("$prefix:wave: ", prefix.length)
        return DraftPost(text = joined.text.trim(), bluemojiPlacements = joined.bluemojiPlacements)
    }

    @Test
    fun queuedPostKeepsTheOriginalLinkAfterRemovingOnlyTheSeparator() =
        runTest {
            val draft = adjacent("🌱 $url")
            val wire = json.encodeToString(PostOutboxPayload.serializer(), PostOutboxPayload.fromDraftPost(draft))
            val record = send(json.decodeFromString(PostOutboxPayload.serializer(), wire).toDraftPost())
            assertEquals("🌱 $url:wave:", record.text)
            val facets = requireNotNull(record.facets)
            val link = facets.first().features.single() as AppBskyRichtextFacetFeaturesUnion.Link
            assertEquals(url, link.value.uri.toString())
            assertEquals(2, facets.size)
            assertEquals(facets.first().index.byteEnd, facets.last().index.byteStart)
            assertEquals(item.uri, BluemojiClaim.fromFacet(facets.last().features.single())?.uri)
        }

    @Test
    fun threadKeepsBothTagsAroundASelectedUnicodeAliasAndLeavesTypedTextAlone() =
        runTest {
            val request = slot<ComAtprotoRepoApplyWritesInput>()
            coEvery {
                client.com.atproto.repo
                    .applyWrites(capture(request))
            } returns
                ATProtoResponse(responseCode = 200, data = ComAtprotoRepoApplyWritesOutput())
            val prefix = "🌱 #birds"
            val emoji = item.copy(name = ":花:")
            val text = prefix + emoji.name + "#朝"
            val placement = BluemojiPlacement(prefix.length, prefix.length + emoji.name.length, emoji)
            val draft = DraftPost(text = text, bluemojiPlacements = listOf(placement))
            val posts = listOf(draft, adjacent("#birds"), DraftPost(text = item.name))
            service.publishThread(ThreadPublishRequest(posts = posts)).getOrThrow()
            val records =
                request.captured.writes
                    .filterIsInstance<ComAtprotoRepoApplyWritesInputWritesUnion.Create>()
                    .filter { it.value.collection.toString() == "app.bsky.feed.post" }
                    .map { json.decodeFromJsonElement<AppBskyFeedPost>(it.value.value) }
            assertEquals(posts.map { it.text }, records.map { it.text })
            val facets = requireNotNull(records.first().facets)
            assertEquals(listOf(5L, 11L, 16L), facets.map { it.index.byteStart })
            assertEquals(listOf(11L, 16L, 20L), facets.map { it.index.byteEnd })
            assertEquals(emoji.name, BluemojiClaim.fromFacet(facets[1].features.single())?.name)
            val tags = facets.map { it.features.single() }.filterIsInstance<AppBskyRichtextFacetFeaturesUnion.Tag>()
            assertEquals(listOf("birds", "朝"), tags.map { it.value.tag })
            assertEquals(2, records[1].facets?.size)
            assertEquals(null, records[2].facets)
        }

    @Test
    fun explicitLinkKeepsItsEntireRangeEvenWhenTheLabelIsASelectedAlias() =
        runTest {
            val draft = adjacent("#birds")
            val manual = RichTextFacet(0, draft.text.length, FacetFeature.Link(url))
            val record = send(draft, listOf(manual))
            val facet = requireNotNull(record.facets).single()
            assertEquals(draft.text.length.toLong(), facet.index.byteEnd)
            val link = facet.features.single() as AppBskyRichtextFacetFeaturesUnion.Link
            assertEquals(url, link.value.uri.toString())
        }

    @Test
    fun invalidAndStalePlacementsDoNotHideOrdinaryTags() =
        runTest {
            val text = "#birds:wave:"
            val draft =
                DraftPost(
                    text = text,
                    bluemojiPlacements =
                        listOf(
                            BluemojiPlacement(-1, 5, item),
                            BluemojiPlacement(6, 999, item),
                            BluemojiPlacement(6, 12, item.copy(name = ":bird:")),
                        ),
                )
            val tag = requireNotNull(send(draft).facets).single().features.single()
            assertEquals("birds:wave:", (tag as AppBskyRichtextFacetFeaturesUnion.Tag).value.tag)
        }
}
