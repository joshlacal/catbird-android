package blue.catbird.data.repository

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.feature.chat.sentBubbleHighlightStyle
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.services.posting.FacetDetector
import blue.catbird.ui.richtext.RichLinkAction
import blue.catbird.ui.richtext.RichLinkTarget
import blue.catbird.ui.richtext.RichTextSpans
import blue.catbird.ui.richtext.buildRichText
import blue.catbird.ui.richtext.resolveRichLinkAction
import io.mockk.mockk
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DmFacetsTest {
    private val detector = FacetDetector(mockk<ATProtoClient>(relaxed = true))

    private fun utf8(s: String) = s.toByteArray(Charsets.UTF_8).size

    @Test
    fun outgoingDmFacetsCarryUtf8ByteOffsetsAroundEmoji() =
        runTest {
            val text = "👋 see https://example.com/a and #kotlin 🎉"
            val resolved =
                listOf(
                    RichTextFacet(0, 0, FacetFeature.Mention("")), // unresolved mention: never sent
                )
            val facets =
                detectOutgoingDmFacets(
                    text,
                    detect = { detector.detectFacetsLocal(it).filter { f -> f.feature !is FacetFeature.Mention } + resolved },
                    detectLocal = detector::detectFacetsLocal,
                )!!
            val link = facets.single { it.features.single() is blue.catbird.petrel.generated.AppBskyRichtextFacetFeaturesUnion.Link }
            val linkStart = utf8(text.substring(0, text.indexOf("https://")))
            assertEquals(linkStart.toLong(), link.index.byteStart)
            assertEquals((linkStart + utf8("https://example.com/a")).toLong(), link.index.byteEnd)

            val tag = facets.single { it.features.single() is blue.catbird.petrel.generated.AppBskyRichtextFacetFeaturesUnion.Tag }
            val tagStart = utf8(text.substring(0, text.indexOf("#kotlin")))
            assertEquals(tagStart.toLong(), tag.index.byteStart)
            assertEquals((tagStart + utf8("#kotlin")).toLong(), tag.index.byteEnd)
            assertEquals(2, facets.size)
        }

    @Test
    fun resolvedMentionIsSentAndRoundTripsToDomain() =
        runTest {
            val text = "hi @alice.test"
            val mention = RichTextFacet(3, 14, FacetFeature.Mention("did:plc:alice"))
            val facets = detectOutgoingDmFacets(text, detect = { listOf(mention) }, detectLocal = { emptyList() })!!
            assertEquals(listOf(mention), facets.mapNotNull { it.toDomainFacet() })
        }

    @Test
    fun slowMentionResolutionFallsBackToLinksAndTagsOnly() =
        runTest {
            val text = "@alice.test https://x.example #tag"
            val facets =
                detectOutgoingDmFacets(
                    text,
                    detect = { awaitCancellation() },
                    detectLocal = detector::detectFacetsLocal,
                    timeoutMs = 10,
                )!!
            assertEquals(2, facets.size)
        }

    @Test
    fun detectionFailureOrPlainTextSendsNullFacets() =
        runTest {
            assertNull(detectOutgoingDmFacets("boom", detect = { error("network") }, detectLocal = { emptyList() }))
            assertNull(
                detectOutgoingDmFacets("just words", detect = detector::detectFacetsLocal, detectLocal = detector::detectFacetsLocal),
            )
        }

    @Test
    fun incomingDmFacetBecomesClickableAndMaskedLinkGoesThroughWarning() {
        val text = "tap my site please"
        val start = text.indexOf("my site")
        val incoming =
            RichTextFacet(start, start + "my site".length, FacetFeature.Link("https://phish.example"))
                .toLexiconFacet()!!
                .toDomainFacet()!!
        val tapped = mutableListOf<RichLinkTarget>()
        val annotated =
            buildRichText(
                text,
                RichTextSpans.build(text, listOf(incoming)),
                sentBubbleHighlightStyle(Color.White),
            ) { tapped += it }

        val link = annotated.getLinkAnnotations(0, text.length).single()
        assertEquals("my site", text.substring(link.start, link.end))
        (link.item as LinkAnnotation.Clickable).let { it.linkInteractionListener!!.onClick(it) }

        val target = tapped.single() as RichLinkTarget.Url
        assertEquals(RichLinkTarget.Url("https://phish.example", "my site"), target)
        // Label is not a domain, so the helper decides on the target alone; a label that names a
        // different domain must be confirmed first.
        val warned = mutableListOf<Pair<String, String>>()
        val action =
            resolveRichLinkAction(
                target.copy(label = "bank.com"),
                requiresWarning = { url, label ->
                    warned += url to label
                    true
                },
                inAppRoute = { null },
            )
        assertEquals(RichLinkAction.ConfirmUrl("https://phish.example"), action)
        assertEquals(listOf("https://phish.example" to "bank.com"), warned)
    }
}
