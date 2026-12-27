package blue.catbird.feature.composer.state

import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.data.bluemoji.BluemojiPlacement

internal data class BluemojiInsertion(
    val draft: ComposerPostDraft,
    val cursor: Int,
)

/** Track only selected instances. Never infer a selection from a matching shortcode. */
internal fun ComposerPostDraft.editText(
    value: String,
    cursor: Int?,
): ComposerPostDraft {
    if (value == text || bluemojiPlacements.isEmpty()) return copy(text = value)
    // A caret at the end of the edit disambiguates inserting or deleting a repeated alias.
    val suffix = text.commonSuffixWith(value).length
    val after = cursor?.coerceIn(0, value.length)?.let { value.length - it }
    val prefix = text.commonPrefixWith(value).length
    val keptTail = if (after != null && after <= suffix) after else minOf(suffix, minOf(value.length, text.length) - prefix)
    val keptHead = minOf(prefix, minOf(value.length, text.length) - keptTail)
    return replaceText(value, keptHead, text.length - keptTail)
}

private fun ComposerPostDraft.replaceText(
    value: String,
    from: Int,
    to: Int,
): ComposerPostDraft {
    val delta = value.length - text.length
    val retained =
        bluemojiPlacements.mapNotNull {
            when {
                it.end <= from -> it
                it.start >= to -> it.copy(start = it.start + delta, end = it.end + delta)
                else -> null
            }
        }
    return copy(text = value, bluemojiPlacements = retained)
}

/** Editor offsets are UTF-16 positions. The posting service computes UTF-8 facet ranges later. */
internal fun ComposerPostDraft.insertBluemoji(
    item: BluemojiItem,
    start: Int,
    end: Int,
): BluemojiInsertion {
    val from = minOf(start, end).coerceIn(0, text.length)
    val to = maxOf(start, end).coerceIn(from, text.length)
    val before = text.substring(0, from)
    val after = text.substring(to)
    val leading = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
    val trailing = if (after.firstOrNull()?.isWhitespace() == true) "" else " "
    val aliasStart = from + leading.length
    val placement = BluemojiPlacement(aliasStart, aliasStart + item.name.length, item)
    val replaced = replaceText(before + leading + item.name + trailing + after, from, to)
    return BluemojiInsertion(
        replaced.copy(bluemojiPlacements = (replaced.bluemojiPlacements + placement).sortedBy { it.start }),
        placement.end + trailing.length,
    )
}

/** Remove a single tracked inline Bluemoji placement while keeping surrounding text and later ranges synchronized. */
internal fun ComposerPostDraft.removeBluemojiPlacement(placement: BluemojiPlacement): BluemojiInsertion =
    when {
        placement !in bluemojiPlacements -> BluemojiInsertion(this, text.length)
        placement.start !in 0 until placement.end || placement.end > text.length || !placement.matches(text) ->
            BluemojiInsertion(
                copy(bluemojiPlacements = bluemojiPlacements.filterNot { it == placement }),
                text.length,
            )
        else -> {
            val start = placement.start
            val end = placement.end
            val before = text.substring(0, start)
            val after = text.substring(end)
            val (from, to) =
                when {
                    before.endsWith(' ') && after.startsWith(' ') -> start to (end + 1)
                    before.isEmpty() && after.startsWith(' ') -> start to (end + 1)
                    after.isEmpty() && before.endsWith(' ') -> (start - 1) to end
                    else -> start to end
                }
            val updatedText = text.substring(0, from) + text.substring(to)
            val replaced = replaceText(updatedText, from, to)
            BluemojiInsertion(replaced, from.coerceIn(0, updatedText.length))
        }
    }
