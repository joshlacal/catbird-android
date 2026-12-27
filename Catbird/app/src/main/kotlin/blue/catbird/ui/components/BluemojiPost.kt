package blue.catbird.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.bluemoji.BluemojiCatalog
import blue.catbird.data.bluemoji.BluemojiClaim
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.ui.richtext.RichTextSpans
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface BluemojiPostServices {
    fun catalog(): BluemojiCatalog

    fun preferences(): PreferencesRepository
}

internal data class BluemojiPixels(
    val image: ImageBitmap,
    val description: String,
)

internal fun interface BluemojiReader {
    suspend fun resolve(
        claim: BluemojiClaim,
        sticker: Boolean,
    ): BluemojiPixels?
}

internal val LocalBluemojiReader = staticCompositionLocalOf<BluemojiReader?> { null }

/** A post never supplies a URL, pixel data or alt description to the renderer. */
@Composable
private fun rememberReader(postUri: String): BluemojiReader? {
    val injected = LocalBluemojiReader.current
    return if (injected != null || LocalInspectionMode.current || postUri.isBlank()) injected else catalogReader(postUri)
}

@Composable
private fun catalogReader(postUri: String): BluemojiReader? {
    val context = LocalContext.current.applicationContext
    val services = remember(context) { EntryPointAccessors.fromApplication(context, BluemojiPostServices::class.java) }
    val prefs by services.preferences().preferences.collectAsStateWithLifecycle()
    if (postUri in prefs.moderationPrefs.hiddenPosts) return null
    return remember(services) {
        BluemojiReader { claim, sticker ->
            withContext(Dispatchers.Default) {
                val catalog = services.catalog()
                val item = catalog.item(claim.did, claim.name, claim.uri, claim.cid)
                val bytes = catalog.imageData(item, sticker)
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext null
                BluemojiPixels(bitmap.asImageBitmap(), item.alt?.takeIf { it.isNotBlank() } ?: item.name)
            }
        }
    }
}

internal data class InlineBluemoji(
    val start: Int,
    val end: Int,
    val claim: BluemojiClaim,
)

private fun ModerationUi?.concealsInlineMedia(): Boolean {
    val restricted = this?.run { blur || alert || noOverride } == true
    return restricted || this?.filter == true
}

/** Trust neither offsets nor display strings. Keep tappable spans intact even for overlapping facets. */
internal fun inlineBluemoji(
    text: String,
    facets: List<RichTextFacet>,
    mediaUi: ModerationUi? = null,
): List<InlineBluemoji> {
    if (mediaUi.concealsInlineMedia() || facets.none { it.feature is FacetFeature.Bluemoji }) return emptyList()
    val links = RichTextSpans.build(text, facets)
    val matches = mutableListOf<InlineBluemoji>()

    fun overlapsLink(item: InlineBluemoji): Boolean = links.any { it.start < item.end && it.end > item.start }

    for (facet in facets.sortedBy { it.byteStart }) {
        val match = facet.inlineMatch(text)
        val next = matches.lastOrNull()?.end ?: 0
        if (match != null && match.start >= next && !overlapsLink(match)) {
            matches += match
        }
        if (matches.size == 12) break
    }
    return matches
}

private fun RichTextFacet.inlineMatch(text: String): InlineBluemoji? {
    val claim = (feature as? FacetFeature.Bluemoji)?.claim ?: return null
    val start = RichTextSpans.utf8ToUtf16Index(text, byteStart)
    val end = RichTextSpans.utf8ToUtf16Index(text, byteEnd)
    val matches = start != null && end != null && text.startsWith(claim.name, start)
    return if (matches && end == start + claim.name.length) {
        InlineBluemoji(start, end, claim)
    } else {
        null
    }
}

@Composable
private fun rememberPixels(
    postUri: String,
    claims: List<BluemojiClaim>,
    sticker: Boolean,
): Map<BluemojiClaim, BluemojiPixels> {
    val reader = if (claims.isEmpty()) null else rememberReader(postUri)
    if (reader == null) return emptyMap()
    val images = remember(postUri, claims, sticker, reader) { mutableStateMapOf<BluemojiClaim, BluemojiPixels>() }
    LaunchedEffect(images, postUri, claims, sticker, reader) {
        for (batch in claims.distinct().chunked(3)) {
            coroutineScope {
                for (claim in batch) {
                    launch {
                        try {
                            reader.resolve(claim, sticker)?.let { images[claim] = it }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // Stale, offline, unsupported and moderated records all keep the literal alias.
                        }
                    }
                }
            }
        }
    }
    return images
}

@Composable
internal fun BluemojiPostText(
    text: String,
    facets: List<RichTextFacet>,
    postUri: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    mediaUi: ModerationUi? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val highlighted = rememberHighlightedPostText(text, facets = facets)
    val matches = remember(text, facets, mediaUi) { inlineBluemoji(text, facets, mediaUi) }
    val pixels = rememberPixels(postUri, matches.map { it.claim }, sticker = false)
    if (pixels.isEmpty()) {
        Text(highlighted, modifier = modifier, style = style, maxLines = maxLines, overflow = overflow)
        return
    }
    val content = mutableMapOf<String, InlineTextContent>()
    val annotated =
        buildAnnotatedString {
            var cursor = 0
            for ((start, end, claim) in matches) {
                val asset = pixels[claim] ?: continue
                val id = "bluemoji-$start"
                append(highlighted.subSequence(cursor, start))
                appendInlineContent(id, claim.name)
                content[id] =
                    InlineTextContent(Placeholder(1.2.em, 1.2.em, PlaceholderVerticalAlign.TextCenter)) {
                        Image(asset.image, asset.description, Modifier.fillMaxSize())
                    }
                cursor = end
            }
            append(highlighted.subSequence(cursor, text.length))
        }
    Text(annotated, modifier = modifier, style = style, inlineContent = content, maxLines = maxLines, overflow = overflow)
}

/** A bare sticker alias belongs to the media fallback. Any facet makes the caption authored content. */
internal fun FeedEmbed?.authoredCaption(
    text: String,
    facets: List<RichTextFacet>,
): String = if (this is FeedEmbed.Sticker && text == name && facets.isEmpty()) "" else text

@Composable
internal fun BluemojiSticker(
    embed: FeedEmbed.Sticker,
    postUri: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    caption: String = "",
) {
    val pixels = rememberPixels(postUri, listOfNotNull(embed.claim), sticker = true)
    val asset = embed.claim?.let { pixels[it] }
    if (asset == null) {
        // authoredCaption already removed the bare alias. A remaining match may belong
        // to a different collection, a link, or literal text. Keep the attachment distinct.
        val fallback = if (caption.contains(embed.name)) "Sticker · ${embed.name}" else embed.name
        Text(fallback, modifier = modifier, style = MaterialTheme.typography.bodyMedium)
    } else {
        val edge = if (compact) 96.dp else 168.dp
        Image(asset.image, asset.description, modifier.sizeIn(maxWidth = edge, maxHeight = edge))
    }
}
