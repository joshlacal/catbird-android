package blue.catbird.feature.composer.state

import blue.catbird.data.bluemoji.BluemojiItem

internal data class BluemojiInsertion(
    val draft: ComposerPostDraft,
    val cursor: Int,
)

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
    // Never turn unrelated typed text into a facet when two collections share a name.
    val existing = bluemoji.entries.firstOrNull { it.value.uri == item.uri }?.key
    val alias =
        existing ?: generateSequence(1) { it + 1 }
            .map { n ->
                if (n == 1) {
                    item.name
                } else {
                    val suffix = "-$n:"
                    val stem = item.name.dropLast(1).take(130 - suffix.length)
                    stem.trimEnd { it.isHighSurrogate() } + suffix
                }
            }.first { it !in bluemoji && it !in before && it !in after }
    val leading = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
    val trailing = if (after.firstOrNull()?.isWhitespace() == true) "" else " "
    val replacement = leading + alias + trailing
    val newText = before + replacement + after
    return BluemojiInsertion(
        copy(
            text = newText,
            bluemoji = bluemoji.filterKeys { it in newText } + (alias to item),
        ),
        from + replacement.length,
    )
}
