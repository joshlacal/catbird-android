package blue.catbird

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.printToLog
import androidx.core.graphics.drawable.toBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.bluemoji.BluemojiClaim
import blue.catbird.data.repository.stickerProjection
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.QuotePost
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.BluemojiPixels
import blue.catbird.ui.components.BluemojiPostText
import blue.catbird.ui.components.BluemojiReader
import blue.catbird.ui.components.LocalBluemojiReader
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PostCardData
import blue.catbird.ui.richtext.LocalRichTextLinkHandler
import blue.catbird.ui.richtext.RichLinkTarget
import blue.catbird.ui.richtext.RichTextLinkHandler
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BluemojiPostDisplayTest {
    @get:Rule val ui = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val did = "did:plc:ewvi7nxzyoun6zhxrhs64oiz"
    private val claim = BluemojiClaim(did, ":bird:", null, null)
    private val sticker = FeedEmbed.Sticker(claim.name, claim)
    private val text = "Good morning :bird: #birding"
    private val facets =
        listOf(
            RichTextFacet(13, 19, FacetFeature.Bluemoji(claim)),
            RichTextFacet(20, 28, FacetFeature.Hashtag("birding")),
        )
    private val post =
        PostCardData(
            authorName = "River",
            authorDid = did,
            authorAvatarUrl = null,
            authorHandle = "river.test",
            postUri = "at://$did/app.bsky.feed.post/one",
            text = text,
            facets = facets,
            embed = sticker,
            timeAgo = "2026-01-01T08:01:00Z",
        )

    private val stickerOnly = post.copy(text = claim.name, facets = emptyList())
    private val quotedClaim = claim.copy(name = ":sunrise:")
    private val quotedSticker =
        QuotePost(
            uri = post.postUri + "-quote",
            cid = "",
            author = FeedAuthor(did, "river.test", "River", null),
            text = quotedClaim.name,
            indexedAt = post.timeAgo,
            embed = FeedEmbed.Sticker(quotedClaim.name, quotedClaim),
        )

    private fun showStickerPosts(reader: BluemojiReader) {
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalBluemojiReader provides reader) {
                    Surface {
                        Column {
                            PostCard(stickerOnly)
                            PostCard(
                                stickerOnly.copy(
                                    postUri = post.postUri + "-reply",
                                    text = "Beautiful!",
                                    embed = FeedEmbed.Record(quotedSticker),
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun hiddenStickerIsAnnouncedOnlyAfterReveal() = checkStickerAnnouncement(resolved = true)

    @Test
    fun hiddenUnavailableStickerHasOneFallbackAfterReveal() = checkStickerAnnouncement(resolved = false)

    private fun checkStickerAnnouncement(resolved: Boolean) {
        val pixels = requireNotNull(context.getDrawable(R.drawable.entry_perched_catbird)).toBitmap().asImageBitmap()
        val description = "Perched catbird"
        val warning = ModerationUi(false, true, false, false, false, null)
        val current = mutableStateOf(stickerOnly.copy(moderationMediaUi = warning))
        var calls = 0
        val reader =
            BluemojiReader { _, _ ->
                calls++
                if (resolved) BluemojiPixels(pixels, description) else null
            }
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalBluemojiReader provides reader) {
                    Surface { PostCard(current.value) }
                }
            }
        }
        captureExpressiveScreen("sticker-concealed", ui.onRoot())
        ui.onRoot().printToLog("StickerHidden")
        val concealed = ui.onAllNodes(hasContentDescription(claim.name, substring = true)).fetchSemanticsNodes().size
        ui.onNodeWithContentDescription(description, useUnmergedTree = true).assertDoesNotExist()
        ui.onNodeWithText(claim.name, useUnmergedTree = true).assertDoesNotExist()
        ui.runOnIdle { assertEquals(0, calls) }
        ui.onNodeWithText(context.getString(R.string.post_moderation_reveal)).performClick()
        ui.runOnIdle { assertEquals(1, calls) }
        captureExpressiveScreen(if (resolved) "sticker-art" else "sticker-fallback", ui.onRoot())
        ui.onRoot().printToLog("StickerRevealed")
        assertEquals("Bare sticker leaked into the concealed summary", 0, concealed)
        for (unmerged in listOf(false, true)) {
            ui.onAllNodes(hasContentDescription(claim.name, substring = true), useUnmergedTree = unmerged).assertCountEquals(0)
            ui
                .onAllNodes(hasContentDescription(description, substring = true), useUnmergedTree = unmerged)
                .assertCountEquals(if (resolved) 1 else 0)
            ui.onAllNodesWithText(claim.name, useUnmergedTree = unmerged).assertCountEquals(if (resolved) 0 else 1)
        }
        ui.runOnIdle { current.value = stickerOnly.copy(moderationMediaUi = warning.copy(noOverride = true)) }
        ui.onNodeWithText(context.getString(R.string.post_moderation_reveal)).assertDoesNotExist()
        ui.onNodeWithContentDescription(description, useUnmergedTree = true).assertDoesNotExist()
        ui.onNodeWithText(claim.name, useUnmergedTree = true).assertDoesNotExist()
        ui.onAllNodes(hasContentDescription(claim.name, substring = true)).assertCountEquals(0)
        ui.runOnIdle { assertEquals(1, calls) }
    }

    @Test
    fun resolvedStickerReplacesBareAliasInFeedAndQuote() {
        val pixels = requireNotNull(context.getDrawable(R.drawable.entry_perched_catbird)).toBitmap().asImageBitmap()
        showStickerPosts(BluemojiReader { ref, _ -> BluemojiPixels(pixels, if (ref == claim) "Perched catbird" else "Quoted bird") })
        ui.onNodeWithContentDescription("Perched catbird", useUnmergedTree = true).assertExists()
        ui.onNodeWithContentDescription("Quoted bird", useUnmergedTree = true).assertExists()
        captureExpressiveScreen("sticker-only", ui.onRoot())
        ui.onNodeWithText(claim.name, useUnmergedTree = true).assertDoesNotExist()
        ui.onNodeWithText(quotedClaim.name, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun unanchoredStickerViewShowsOneAliasWithoutResolvingArtwork() {
        val view =
            """{"${'$'}type":"blue.moji.embed.sticker#view","sticker":{"name":":bird:","did":"$did","fullsize":"https://t.invalid"}}"""
        val fallback = stickerProjection(Json.parseToJsonElement(view))
        var requests = 0
        val reader =
            BluemojiReader { _, _ ->
                requests++
                null
            }
        ui.setContent {
            CatbirdTheme {
                CompositionLocalProvider(LocalBluemojiReader provides reader) {
                    PostCard(stickerOnly.copy(embed = fallback))
                }
            }
        }
        ui.onAllNodesWithText(claim.name, useUnmergedTree = true).assertCountEquals(1)
        ui.runOnIdle { assertEquals(0, requests) }
        captureExpressiveScreen("sticker-unanchored", ui.onRoot())
    }

    @Test
    fun unavailableStickerKeepsExactlyOneBareAliasInFeedAndQuote() {
        showStickerPosts(BluemojiReader { _, _ -> null })
        ui.onNodeWithText(claim.name, useUnmergedTree = true).assertExists()
        ui.onNodeWithText(quotedClaim.name, useUnmergedTree = true).assertExists()
        captureExpressiveScreen("sticker-offline", ui.onRoot())
    }

    @Test
    fun sameAliasFromDifferentOwnersKeepsTheUnavailableStickerWhenReused() {
        val pixels = requireNotNull(context.getDrawable(R.drawable.entry_perched_catbird)).toBitmap().asImageBitmap()
        val other = claim.copy(did = "did:plc:4prkargawaafljpw576fztej")
        val current = mutableStateOf(post)
        val reader =
            BluemojiReader { ref, large ->
                if (ref == claim) BluemojiPixels(pixels, if (large) "First sticker" else "Inline bird") else null
            }
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalBluemojiReader provides reader) {
                    Surface { PostCard(current.value) }
                }
            }
        }
        ui.onNodeWithContentDescription("First sticker", useUnmergedTree = true).assertExists()
        ui.runOnIdle { current.value = post.copy(embed = FeedEmbed.Sticker(other.name, other)) }
        ui.onNodeWithContentDescription("First sticker", useUnmergedTree = true).assertDoesNotExist()
        ui.onNodeWithContentDescription("Inline bird", useUnmergedTree = true).assertExists()
        ui.onNodeWithText("Sticker · :bird:", useUnmergedTree = true).assertExists()
        captureExpressiveScreen("sticker-distinct-owners", ui.onRoot())
    }

    @Test
    fun unavailableQuoteStickerRemainsDistinctFromOfflineInlineLiteralAndLinkedAliases() {
        val inline = RichTextFacet(0, 6, FacetFeature.Bluemoji(claim))
        val other = claim.copy(did = "did:plc:4prkargawaafljpw576fztej")
        val quote = quotedSticker.copy(text = claim.name, facets = listOf(inline), embed = FeedEmbed.Sticker(other.name, other))
        val current = mutableStateOf(quote)
        var selected: RichLinkTarget? = null
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                CompositionLocalProvider(
                    LocalBluemojiReader provides BluemojiReader { _, _ -> null },
                    LocalRichTextLinkHandler provides RichTextLinkHandler { selected = it },
                ) {
                    Surface { PostCard(stickerOnly.copy(text = "Look!", embed = FeedEmbed.Record(current.value))) }
                }
            }
        }
        ui.onNodeWithText(claim.name, useUnmergedTree = true).assertExists()
        ui.onNodeWithText("Sticker · :bird:", useUnmergedTree = true).assertExists()
        captureExpressiveScreen("sticker-quote-offline", ui.onRoot())
        ui.runOnIdle { current.value = quote.copy(text = text, facets = emptyList()) }
        ui.onNodeWithText(text, useUnmergedTree = true).assertExists()
        ui.onNodeWithText("Sticker · :bird:", useUnmergedTree = true).assertExists()
        val link = "https://example.org/bird"
        ui.runOnIdle { current.value = quote.copy(facets = listOf(RichTextFacet(0, 6, FacetFeature.Link(link)))) }
        ui.onNodeWithText("Sticker · :bird:", useUnmergedTree = true).assertExists()
        ui.onNodeWithText(claim.name, useUnmergedTree = true).performFirstLinkClick()
        ui.runOnIdle { assertEquals(link, (selected as? RichLinkTarget.Url)?.url) }
    }

    @Test
    fun linkedAliasRemainsInteractiveAlongsideSticker() {
        val pixels = requireNotNull(context.getDrawable(R.drawable.entry_perched_catbird)).toBitmap().asImageBitmap()
        val link = "https://example.org/bird"
        val linked = stickerOnly.copy(facets = listOf(RichTextFacet(0, claim.name.length, FacetFeature.Link(link))))
        var selected: RichLinkTarget? = null
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                CompositionLocalProvider(
                    LocalBluemojiReader provides BluemojiReader { _, _ -> BluemojiPixels(pixels, "Perched catbird") },
                    LocalRichTextLinkHandler provides RichTextLinkHandler { selected = it },
                ) {
                    Surface { PostCard(linked) }
                }
            }
        }
        ui.onNodeWithContentDescription("Perched catbird", useUnmergedTree = true).assertExists()
        ui.onNodeWithTag("post_card").assert(hasContentDescription(claim.name, substring = true))
        captureExpressiveScreen("sticker-link", ui.onRoot())
        ui.onNodeWithText(claim.name, useUnmergedTree = true).performFirstLinkClick()
        ui.runOnIdle { assertEquals(link, (selected as? RichLinkTarget.Url)?.url) }
    }

    @Test
    fun feedInlineAndStickerAndQuotedMediaRenderWithVerifiedDescriptions() {
        val pixels = requireNotNull(context.getDrawable(R.drawable.entry_perched_catbird)).toBitmap().asImageBitmap()
        val other = claim.copy(name = ":sunrise:")
        val quote =
            QuotePost(
                uri = post.postUri + "-quote",
                cid = "",
                author = FeedAuthor(did, "river.test", "River", null),
                text = "Look who stopped by.",
                indexedAt = post.timeAgo,
                embed = FeedEmbed.Sticker(other.name, other),
            )
        val reader =
            BluemojiReader { ref, large ->
                val label =
                    when {
                        ref == other -> "Quoted bird"
                        large -> "Perched catbird"
                        else -> "Inline bird"
                    }
                BluemojiPixels(pixels, label)
            }
        var selected: RichLinkTarget? = null
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                CompositionLocalProvider(
                    LocalBluemojiReader provides reader,
                    LocalRichTextLinkHandler provides RichTextLinkHandler { selected = it },
                ) {
                    Surface {
                        Column {
                            PostCard(post)
                            PostCard(
                                post.copy(
                                    authorName = "Morgan",
                                    authorHandle = "morgan.test",
                                    postUri = post.postUri + "-reply",
                                    text = "Beautiful!",
                                    facets = emptyList(),
                                    embed = FeedEmbed.Record(quote),
                                ),
                            )
                        }
                    }
                }
            }
        }
        for (description in listOf("Inline bird", "Perched catbird", "Quoted bird")) {
            ui.onNodeWithContentDescription(description, useUnmergedTree = true).assertExists()
        }
        ui.onNodeWithText(text, useUnmergedTree = true).assertExists()
        captureExpressiveScreen("feed", ui.onRoot())
        ui.onNodeWithText(text, useUnmergedTree = true).performFirstLinkClick()
        ui.runOnIdle { assertEquals(RichLinkTarget.Hashtag("birding"), selected) }
    }

    @Test
    fun concealedContentNeverResolvesAndUnverifiedMediaRetainsAlias() {
        val warning = ModerationUi(false, true, false, false, false, null)
        val current = mutableStateOf(post.copy(moderationMediaUi = warning, embed = FeedEmbed.Sticker(":sun:", claim.copy(name = ":sun:"))))
        var calls = 0
        val reader =
            BluemojiReader { _, _ ->
                calls++
                null
            }
        ui.setContent {
            CatbirdTheme {
                CompositionLocalProvider(LocalBluemojiReader provides reader) { PostCard(current.value) }
            }
        }
        ui.onNodeWithText(text, useUnmergedTree = true).assertExists()
        ui.runOnIdle { assertEquals(0, calls) }
        ui.onNodeWithText(context.getString(R.string.post_moderation_reveal)).performClick()
        ui.onNodeWithText(":sun:", useUnmergedTree = true).assertExists()
        ui.runOnIdle {
            assertEquals(1, calls)
            current.value = post.copy(moderationListUi = warning.copy(noOverride = true))
        }
        ui.onNodeWithText(text, useUnmergedTree = true).assertDoesNotExist()
        ui.runOnIdle { assertEquals(1, calls) }
    }

    @Test
    fun threadTextRetainsAliasWhenTheImageIsUnavailable() {
        ui.setContent {
            CatbirdTheme {
                CompositionLocalProvider(LocalBluemojiReader provides BluemojiReader { _, _ -> null }) {
                    BluemojiPostText(text, facets, post.postUri, MaterialTheme.typography.bodyLarge)
                }
            }
        }
        ui.onNodeWithText(text).assertExists()
    }
}
