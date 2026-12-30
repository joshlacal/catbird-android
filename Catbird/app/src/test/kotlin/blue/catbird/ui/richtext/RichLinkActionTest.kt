package blue.catbird.ui.richtext

import blue.catbird.data.local.db.AppDatabaseConverters
import blue.catbird.data.repository.parseRecordFacets
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.navigation.Routes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Uses the real LinkWarningHelper and DeepLinkHandler (android.net.Uri → Robolectric). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class RichLinkActionTest {
    @Test
    fun mentionFacetOpensProfileByDid() {
        assertEquals(
            RichLinkAction.Navigate(Routes.profile("did:plc:alice")),
            resolveRichLinkAction(RichLinkTarget.Mention("did:plc:alice")),
        )
    }

    @Test
    fun hashtagOpensActionMenuWithOptionalAuthor() {
        assertEquals(
            RichLinkAction.OpenHashtagMenu(tag = "kotlin", authorHandle = null),
            resolveRichLinkAction(RichLinkTarget.Hashtag("kotlin")),
        )
        assertEquals(
            RichLinkAction.OpenHashtagMenu(tag = "kotlin", authorHandle = "alice.bsky.social"),
            resolveRichLinkAction(RichLinkTarget.Hashtag("kotlin", authorHandle = "@alice.bsky.social")),
        )
        assertEquals(
            RichLinkAction.OpenHashtagMenu(tag = "kotlin", authorHandle = null),
            resolveRichLinkAction(RichLinkTarget.Hashtag("kotlin", authorHandle = "   ")),
        )
    }

    @Test
    fun cleanExternalLinkOpensDirectly() {
        assertEquals(
            RichLinkAction.OpenUrl("https://example.com/a"),
            resolveRichLinkAction(RichLinkTarget.Url("https://example.com/a", "example.com/a")),
        )
    }

    @Test
    fun maskedLinkWhoseTextNamesAnotherDomainGoesThroughTheWarning() {
        assertEquals(
            RichLinkAction.ConfirmUrl("https://evil.example/login"),
            resolveRichLinkAction(RichLinkTarget.Url("https://evil.example/login", "bank.com")),
        )
        // Even a trusted-host target is confirmed when the label claims a different domain.
        assertEquals(
            RichLinkAction.ConfirmUrl("https://bsky.app/profile/x"),
            resolveRichLinkAction(RichLinkTarget.Url("https://bsky.app/profile/x", "paypal.com")),
        )
    }

    @Test
    fun blueskyWebLinkRoutesInApp() {
        val action = resolveRichLinkAction(RichLinkTarget.Url("https://bsky.app/profile/alice.test", "bsky.app/profile/alice.test"))
        assertEquals(RichLinkAction.Navigate(Routes.profile("alice.test")), action)
    }

    @Test
    fun recordFacetsParseFromJsonAndSurviveTheCacheRoundTrip() {
        val record: JsonElement =
            Json.parseToJsonElement(
                """
                {"text":"hi @a #t l","facets":[
                  {"index":{"byteStart":3,"byteEnd":5},"features":[{"${'$'}type":"app.bsky.richtext.facet#mention","did":"did:plc:a"}]},
                  {"index":{"byteStart":6,"byteEnd":8},"features":[{"${'$'}type":"app.bsky.richtext.facet#tag","tag":"t"}]},
                  {"index":{"byteStart":9,"byteEnd":10},"features":[{"${'$'}type":"app.bsky.richtext.facet#link","uri":"https://l.example"}]},
                  {"index":{"byteStart":0,"byteEnd":2},"features":[{"${'$'}type":"app.bsky.richtext.facet#unknown"}]},
                  {"features":[]}
                ]}
                """.trimIndent(),
            )
        val expected =
            listOf(
                RichTextFacet(3, 5, FacetFeature.Mention("did:plc:a")),
                RichTextFacet(6, 8, FacetFeature.Hashtag("t")),
                RichTextFacet(9, 10, FacetFeature.Link("https://l.example")),
            )
        assertEquals(expected, parseRecordFacets(record))
        assertEquals(expected, AppDatabaseConverters.decodeFacets(AppDatabaseConverters.encodeFacets(expected)))
        assertEquals(emptyList<RichTextFacet>(), AppDatabaseConverters.decodeFacets(null))
    }
}
