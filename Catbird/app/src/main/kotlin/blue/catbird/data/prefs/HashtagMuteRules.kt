package blue.catbird.data.prefs

import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import java.time.Instant

/**
 * Pure hashtag mute matching and atomic tag-only mutation rules shared between
 * [PreferencesRepository] and UI hashtag helpers.
 */
object HashtagMuteRules {
    /** Normalized muted-word value (trimmed, stripped of leading `#`, lowercased). */
    fun normalizeTagForMute(rawTag: String): String = rawTag.trim().removePrefix("#").lowercase()

    /** Matches [blue.catbird.services.moderation.MutedWordMatcher] expiration semantics. */
    fun isActiveMutedWord(
        word: MutedWord,
        now: Instant = Instant.now(),
    ): Boolean = word.expiresAt == null || word.expiresAt.isAfter(now)

    /** Returns all active (non-expired) tag-targeted [MutedWord] entries matching [rawTag]. */
    fun matchingActiveTagWords(
        mutedWords: List<MutedWord>,
        rawTag: String,
        now: Instant = Instant.now(),
    ): List<MutedWord> {
        val normalized = normalizeTagForMute(rawTag)
        if (normalized.isEmpty()) return emptyList()
        return mutedWords.filter { word ->
            isActiveMatchingTagWord(word, normalized, now)
        }
    }

    fun isTagMuted(
        mutedWords: List<MutedWord>,
        rawTag: String,
        now: Instant = Instant.now(),
    ): Boolean = matchingActiveTagWords(mutedWords, rawTag, now).isNotEmpty()

    /** Builds a new tag-targeted [MutedWord] applied to all accounts with no expiration. */
    fun newMutedTagWord(rawTag: String): MutedWord =
        MutedWord(
            id = null,
            value = normalizeTagForMute(rawTag),
            targets = setOf(MutedWordTarget.TAG),
            actorTarget = "all",
            expiresAt = null,
        )

    /**
     * Applies only the requested tag-target mutation (`muted = true` or `false`) against
     * [mutedWords], keeping unrelated targets, actor scope, expiry, identity, expired rules,
     * and same-value legacy (`id == null`) rules intact.
     */
    fun applyTagMuteMutation(
        mutedWords: List<MutedWord>,
        rawTag: String,
        muted: Boolean,
        now: Instant = Instant.now(),
        nextId: () -> String? = { null },
    ): List<MutedWord> {
        val normalized = normalizeTagForMute(rawTag)
        if (normalized.isEmpty()) return mutedWords

        return if (muted) {
            if (isTagMuted(mutedWords, normalized, now)) {
                mutedWords
            } else {
                mutedWords + newMutedTagWord(normalized).copy(id = nextId())
            }
        } else {
            mutedWords.mapNotNull { word ->
                if (!isActiveMatchingTagWord(word, normalized, now)) {
                    word
                } else {
                    val remainingTargets = word.targets - MutedWordTarget.TAG
                    if (remainingTargets.isEmpty()) {
                        null
                    } else {
                        word.copy(targets = remainingTargets)
                    }
                }
            }
        }
    }

    private fun isActiveMatchingTagWord(
        word: MutedWord,
        normalizedTag: String,
        now: Instant,
    ): Boolean =
        isActiveMutedWord(word, now) &&
            MutedWordTarget.TAG in word.targets &&
            word.value
                .trim()
                .removePrefix("#")
                .equals(normalizedTag, ignoreCase = true)
}
