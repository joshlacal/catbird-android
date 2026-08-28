package blue.catbird.services.moderation

import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import java.time.Instant
import java.util.regex.Pattern

object MutedWordMatcher {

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
                val pattern = Pattern.compile("\\b" + Pattern.quote(wordValue) + "\\b", Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE)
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
