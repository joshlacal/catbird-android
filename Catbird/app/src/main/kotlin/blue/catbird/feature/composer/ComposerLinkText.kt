package blue.catbird.feature.composer

import blue.catbird.data.repository.ResolvedLink
import blue.catbird.feature.composer.drafts.DraftMapper
import blue.catbird.feature.composer.state.ComposerPostDraft

internal val composerLinkPattern = Regex("""https?://[^\s<>\[\]()'"]*[^\s<>\[\]()'"\.,;:!?]""")

/** A catalog alias can touch a URL after editing. Preserve UTF-16 offsets and never mask typed lookalikes. */
internal fun ComposerPostDraft.linkDetectionText(): String {
    if (bluemojiPlacements.isEmpty()) return text
    val masked = text.toCharArray()
    for (placement in bluemojiPlacements) {
        if (placement.matches(text)) masked.fill(' ', placement.start, placement.end)
    }
    return masked.concatToString()
}

/** Match the original editor URL, never a redirect, substring or prefix of a longer URL. */
private fun String.linkRange(url: String): IntRange? =
    composerLinkPattern
        .findAll(this)
        .firstOrNull { match ->
            val before = getOrNull(match.range.first - 1)
            val after = getOrNull(match.range.last + 1)
            match.value == url && before.isLinkStart() && after.isLinkEnd()
        }?.range

private fun Char?.isLinkStart() = this == null || isWhitespace() || this in "([<\"'“‘"

private fun Char?.isLinkEnd() = this == null || isWhitespace() || this in ")]>\"'.,;:!?"

internal val ComposerPostDraft.cardOnlyLink: Boolean
    get() = linkUrl?.let { linkDetectionText().linkRange(it) == null } == true

internal fun ComposerPostDraft.needsLinkRecovery(preview: ResolvedLink.External?): Boolean = cardOnlyLink && (hasMedia || preview == null)

internal data class LinkTextEdit(
    val text: String,
    val cursor: Int,
)

/** Change only one token. UpdateText uses this caret to retain selected Bluemoji instances. */
internal fun ComposerPostDraft.linkTextEdit(preview: ResolvedLink.External?): LinkTextEdit? {
    val url = linkUrl?.takeIf { it.isNotBlank() } ?: return null
    val range = linkDetectionText().linkRange(url)
    return when {
        range == null -> {
            val separator = if (text.isEmpty() || text.last().isWhitespace()) "" else " "
            val restored = text + separator + url
            LinkTextEdit(restored, restored.length)
        }
        // In these cases the original URL would not survive posting or draft restoration.
        hasMedia || preview == null || DraftMapper.isGifUri(url) -> null
        else -> LinkTextEdit(text.removeRange(range), range.first)
    }
}
