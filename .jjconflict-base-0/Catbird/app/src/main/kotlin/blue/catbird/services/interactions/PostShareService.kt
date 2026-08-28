package blue.catbird.services.interactions

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.petrel.generated.AppBskyRichtextFacetByteSlice
import blue.catbird.petrel.generated.AppBskyRichtextFacetFeaturesUnion
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PostShareService @Inject constructor(
    @ApplicationContext private val context: Context
) {

    fun postShareUrl(authorHandleOrDid: String, postUri: String): String {
        val handleOrDid = authorHandleOrDid.ifBlank { "handle.invalid" }
        val rkey = postUri.substringAfterLast('/')
        return "https://bsky.app/profile/$handleOrDid/post/$rkey"
    }

    fun profileShareUrl(handleOrDid: String): String {
        val valid = handleOrDid.ifBlank { "handle.invalid" }
        return "https://bsky.app/profile/$valid"
    }

    fun shareViaSheet(url: String) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }
        val shareIntent = Intent.createChooser(sendIntent, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(shareIntent)
    }

    fun copyToClipboard(label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = ClipData.newPlainText(label, text)
        clipboard?.setPrimaryClip(clip)
    }

    fun copyPostText(record: AppBskyFeedPost): String {
        val text = record.text
        val facets = record.facets.orEmpty()
        if (facets.isEmpty()) return text

        // Walk facets and resolve link facets
        val textBytes = text.toByteArray(Charsets.UTF_8)
        val sb = StringBuilder()
        var currentByteIndex = 0

        val sortedFacets = facets.sortedBy { it.index.byteStart }

        for (facet in sortedFacets) {
            val start = facet.index.byteStart.toInt().coerceIn(0, textBytes.size)
            val end = facet.index.byteEnd.toInt().coerceIn(start, textBytes.size)

            if (start > currentByteIndex) {
                sb.append(String(textBytes, currentByteIndex, start - currentByteIndex, Charsets.UTF_8))
            }

            val facetText = String(textBytes, start, end - start, Charsets.UTF_8)
            val linkFeature = facet.features.firstOrNull { it is AppBskyRichtextFacetFeaturesUnion.Link }
            if (linkFeature is AppBskyRichtextFacetFeaturesUnion.Link) {
                val uri = linkFeature.value.uri.toString()
                sb.append(facetText)
                if (!facetText.equals(uri, ignoreCase = true)) {
                    sb.append(" ($uri)")
                }
            } else {
                sb.append(facetText)
            }

            currentByteIndex = end
        }

        if (currentByteIndex < textBytes.size) {
            sb.append(String(textBytes, currentByteIndex, textBytes.size - currentByteIndex, Charsets.UTF_8))
        }

        return sb.toString()
    }
}
