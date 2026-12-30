package blue.catbird.ui.richtext

import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget

/**
 * Pure formatting, normalization, and muted-word matching helpers shared by
 * [blue.catbird.ui.components.HashtagActionSheet],
 * [blue.catbird.ui.components.PostActionHostViewModel], and
 * [blue.catbird.feature.search.tag.TagFeedViewModel].
 */
object HashtagUtils {
    fun isCashtag(rawTag: String): Boolean = rawTag.trim().startsWith("$")

    /** Formats a hashtag (`#tag`) or cashtag (`$TICKER`) for UI display and copying. */
    fun displayTag(rawTag: String): String {
        val trimmed = rawTag.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("$")) {
            "\$${trimmed.substring(1).uppercase()}"
        } else {
            "#${trimmed.removePrefix("#")}"
        }
    }

    /** Formats a tag for [blue.catbird.navigation.Routes.hashtag], preserving `$` on cashtags. */
    fun routeTag(rawTag: String): String {
        val trimmed = rawTag.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("$")) {
            "\$${trimmed.substring(1).uppercase()}"
        } else {
            trimmed.removePrefix("#")
        }
    }

    /** Pre-filled composer text with a trailing space (`#tag ` or `$TICKER `). */
    fun composerInitialText(rawTag: String): String {
        val display = displayTag(rawTag)
        return if (display.isEmpty()) "" else "$display "
    }

    /** Normalized muted-word value (trimmed, stripped of leading `#`, lowercased). */
    fun normalizeTagForMute(rawTag: String): String = rawTag.trim().removePrefix("#").lowercase()

    /** Returns all tag-targeted [MutedWord] entries matching [rawTag] case-insensitively. */
    fun matchingMutedWords(
        mutedWords: List<MutedWord>,
        rawTag: String,
    ): List<MutedWord> {
        val normalized = normalizeTagForMute(rawTag)
        if (normalized.isEmpty()) return emptyList()
        return mutedWords.filter { word ->
            MutedWordTarget.TAG in word.targets &&
                word.value
                    .trim()
                    .removePrefix("#")
                    .equals(normalized, ignoreCase = true)
        }
    }

    fun isTagMuted(
        mutedWords: List<MutedWord>,
        rawTag: String,
    ): Boolean = matchingMutedWords(mutedWords, rawTag).isNotEmpty()

    /** Builds a new tag-targeted [MutedWord] applied to all accounts with no expiration. */
    fun newMutedTagWord(rawTag: String): MutedWord =
        MutedWord(
            id = null,
            value = normalizeTagForMute(rawTag),
            targets = setOf(MutedWordTarget.TAG),
            actorTarget = "all",
            expiresAt = null,
        )

    /** Trims and strips any leading `@`, returning null when blank. */
    fun normalizeAuthorHandle(handle: String?): String? =
        handle
            ?.trim()
            ?.removePrefix("@")
            ?.takeIf { it.isNotBlank() }
}
