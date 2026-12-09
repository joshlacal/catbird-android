package blue.catbird.services.moderation

import androidx.annotation.VisibleForTesting
import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import java.time.Instant
import java.util.regex.Pattern

object MutedWordMatcher {

    internal const val MAX_PATTERN_CACHE_SIZE = 512

    private val patternCacheLock = Any()
    private val patternCache = object : LinkedHashMap<String, Pattern>(
        /* initialCapacity = */ 64,
        /* loadFactor = */ 0.75f,
        /* accessOrder = */ true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pattern>): Boolean {
            return size > MAX_PATTERN_CACHE_SIZE
        }
    }

    @VisibleForTesting
    internal fun compiledPatternFor(wordValue: String): Pattern {
        synchronized(patternCacheLock) {
            patternCache[wordValue]?.let { return it }
        }
        val compiled = Pattern.compile(
            "\\b" + Pattern.quote(wordValue) + "\\b",
            Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE,
        )
        synchronized(patternCacheLock) {
            return patternCache.getOrPut(wordValue) { compiled }
        }
    }

    @VisibleForTesting
    internal fun clearPatternCache() {
        synchronized(patternCacheLock) {
            patternCache.clear()
        }
    }

    @VisibleForTesting
    internal fun patternCacheSize(): Int = synchronized(patternCacheLock) { patternCache.size }

    fun match(
        postText: String,
        tags: List<String>,
        altTexts: List<String>,
        authorDid: String,
        isFollowingAuthor: Boolean,
        mutedWords: List<MutedWord>,
        now: Instant = Instant.now()
    ): MutedWord? {
        val activeWords = mutedWords.filter { word ->
            val notExpired = word.expiresAt == null || word.expiresAt.isAfter(now)
            val actorMatches = when (word.actorTarget) {
                "exclude-following" -> !isFollowingAuthor
                else -> true
            }
            notExpired && actorMatches
        }

        if (activeWords.isEmpty()) return null

        for (mw in activeWords) {
            val wordValue = mw.value.trim()
            if (wordValue.isEmpty()) continue

            // Tag match
            if (mw.targets.contains(MutedWordTarget.TAG)) {
                val tagMatch = tags.any { tag ->
                    tag.equals(wordValue, ignoreCase = true) ||
                    tag.equals("#$wordValue", ignoreCase = true)
                }
                if (tagMatch) return mw
            }

            // Content text match (post text + alt texts)
            if (mw.targets.contains(MutedWordTarget.CONTENT)) {
                val pattern = compiledPatternFor(wordValue)
                if (pattern.matcher(postText).find()) {
                    return mw
                }
                for (alt in altTexts) {
                    if (pattern.matcher(alt).find()) {
                        return mw
                    }
                }
            }
        }

        return null
    }
}
