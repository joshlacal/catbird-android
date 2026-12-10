package blue.catbird.ui.richtext

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.RichTextFacet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RichTextSpansTest {
    private fun bytes(s: String) = s.toByteArray(Charsets.UTF_8).size

    /** Facet over [needle] in [text], computed with real UTF-8 byte offsets. */
    private fun facetOver(
        text: String,
        needle: String,
        feature: FacetFeature,
    ): RichTextFacet {
        val start = text.indexOf(needle)
        val byteStart = bytes(text.substring(0, start))
        return RichTextFacet(byteStart, byteStart + bytes(needle), feature)
    }

    private fun visible(
        text: String,
        span: RichTextSpan,
    ) = text.substring(span.start, span.end)

    @Test
    fun asciiOffsetsMapOneToOne() {
        val text = "hi @alice.test see"
        assertEquals(3, RichTextSpans.utf8ToUtf16Index(text, 3))
        assertEquals(text.length, RichTextSpans.utf8ToUtf16Index(text, text.length))
        val spans = RichTextSpans.fromFacets(text, listOf(facetOver(text, "@alice.test", FacetFeature.Mention("did:plc:alice"))))
        assertEquals("@alice.test", visible(text, spans.single()))
        assertEquals(RichLinkTarget.Mention("did:plc:alice"), spans.single().target)
    }

    @Test
    fun emojiSurrogatePairsAndCjkShiftIndicesCorrectly() {
        // 👋🏽 = 2 code points, 4 UTF-16 units, 8 UTF-8 bytes; 日本 = 2 units, 6 bytes.
        val text = "👋🏽 日本 #タグ and https://example.com/x"
        val facets =
            listOf(
                facetOver(text, "#タグ", FacetFeature.Hashtag("タグ")),
                facetOver(text, "https://example.com/x", FacetFeature.Link("https://example.com/x")),
            )
        val spans = RichTextSpans.fromFacets(text, facets)
        assertEquals(listOf("#タグ", "https://example.com/x"), spans.map { visible(text, it) })
        assertEquals(RichLinkTarget.Hashtag("タグ"), spans[0].target)
    }

    @Test
    fun combiningMarksStayInsideTheFacet() {
        // "é" as e + U+0301 (2 code points, 3 bytes) inside a hashtag.
        val text = "x #café y"
        val spans = RichTextSpans.fromFacets(text, listOf(facetOver(text, "#café", FacetFeature.Hashtag("café"))))
        assertEquals("#café", visible(text, spans.single()))
    }

    @Test
    fun offsetsInsideAMultibyteCharacterOrOutOfRangeAreRejected() {
        val text = "😀 ok"
        assertNull(RichTextSpans.utf8ToUtf16Index(text, 2)) // mid-emoji
        assertNull(RichTextSpans.utf8ToUtf16Index(text, -1))
        assertNull(RichTextSpans.utf8ToUtf16Index(text, bytes(text) + 1))
        val bad =
            listOf(
                RichTextFacet(1, 4, FacetFeature.Link("https://a.example")), // starts mid-emoji
                RichTextFacet(5, 99, FacetFeature.Link("https://b.example")), // past the end
                RichTextFacet(-3, 2, FacetFeature.Link("https://c.example")),
                RichTextFacet(5, 5, FacetFeature.Link("https://d.example")), // empty
                RichTextFacet(7, 5, FacetFeature.Link("https://e.example")), // reversed
            )
        assertEquals(emptyList<RichTextSpan>(), RichTextSpans.fromFacets(text, bad))
    }

    @Test
    fun overlappingFacetsKeepTheFirstAndDropTheRest() {
        val text = "see example.com now"
        val first = facetOver(text, "example.com", FacetFeature.Link("https://example.com"))
        val overlapping = RichTextFacet(first.byteStart + 2, first.byteEnd + 4, FacetFeature.Hashtag("x"))
        val spans = RichTextSpans.fromFacets(text, listOf(overlapping, first))
        assertEquals(listOf("example.com"), spans.map { visible(text, it) })
    }

    @Test
    fun linkFacetKeepsRealTargetAndVisibleLabel() {
        val text = "read this: example.com/short…"
        val span =
            RichTextSpans
                .fromFacets(
                    text,
                    listOf(facetOver(text, "example.com/short…", FacetFeature.Link("https://example.com/short/full/path?q=1"))),
                ).single()
        assertEquals(RichLinkTarget.Url("https://example.com/short/full/path?q=1", "example.com/short…"), span.target)
    }

    @Test
    fun regexFallbackOnlyWhenRecordHasNoFacets() {
        val text = "hello @bob.test #news example.com"
        assertEquals(3, RichTextSpans.build(text, emptyList()).size)
        // With facets present, un-faceted look-alikes stay plain text (matches the reference app).
        val onlyTag = listOf(facetOver(text, "#news", FacetFeature.Hashtag("news")))
        assertEquals(listOf("#news"), RichTextSpans.build(text, onlyTag).map { visible(text, it) })
    }

    @Test
    fun builtTextCarriesClickableLinksOnlyOverSpansAndRoutesTaps() {
        val text = "hi @alice.test and #tag and https://x.example ok"
        val facets =
            listOf(
                facetOver(text, "@alice.test", FacetFeature.Mention("did:plc:alice")),
                facetOver(text, "#tag", FacetFeature.Hashtag("tag")),
                facetOver(text, "https://x.example", FacetFeature.Link("https://x.example")),
            )
        val tapped = mutableListOf<RichLinkTarget>()
        val annotated = buildRichText(text, RichTextSpans.build(text, facets), SpanStyle(color = Color.Red)) { tapped += it }

        val links = annotated.getLinkAnnotations(0, text.length)
        assertEquals(listOf("@alice.test", "#tag", "https://x.example"), links.map { text.substring(it.start, it.end) })
        // Plain text ("hi ", " and ", " ok") has no link, so taps there reach the card's own click.
        assertTrue(annotated.getLinkAnnotations(0, 3).isEmpty())
        assertTrue(annotated.getLinkAnnotations(text.length - 3, text.length).isEmpty())

        links.forEach { range ->
            val link = range.item as LinkAnnotation.Clickable
            link.linkInteractionListener!!.onClick(link)
        }
        assertEquals(
            listOf(
                RichLinkTarget.Mention("did:plc:alice"),
                RichLinkTarget.Hashtag("tag"),
                RichLinkTarget.Url("https://x.example", "https://x.example"),
            ),
            tapped,
        )
    }

    @Test
    fun nonInteractiveTextIsStyledButHasNoLinks() {
        val text = "preview @catbird.blue #Material3Expressive"
        val annotated = buildRichText(text, RichTextSpans.build(text, emptyList()), SpanStyle(color = Color.Red), onClick = null)
        assertEquals(2, annotated.spanStyles.size)
        assertTrue(annotated.getLinkAnnotations(0, text.length).isEmpty())
    }
}
