package blue.catbird.domain.model

import blue.catbird.petrel.generated.AppBskyEmbedDefsAspectRatio

/** Bounds protocol counters for the Int-based app cache and presentation models. */
internal fun Long.toDisplayCount(): Int = coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

internal fun Int.adjustDisplayCount(delta: Int): Int = (toLong() + delta).toDisplayCount()

/** Drops dimensions that Android cannot represent as positive pixel counts. */
internal fun AppBskyEmbedDefsAspectRatio.pixelDimensions(): Pair<Int, Int>? {
    if (width !in 1L..Int.MAX_VALUE || height !in 1L..Int.MAX_VALUE) return null
    return width.toInt() to height.toInt()
}
