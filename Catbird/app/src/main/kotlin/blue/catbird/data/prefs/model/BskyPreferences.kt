package blue.catbird.data.prefs.model

import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPref
import blue.catbird.petrel.generated.AppBskyActorDefsPreferencesPreferencesUnion
import java.time.Instant

enum class LabelPreference(val wireValue: String) {
    IGNORE("ignore"),
    WARN("warn"),
    HIDE("hide");

    companion object {
        fun fromWire(value: String?): LabelPreference = when (value?.lowercase()) {
            "ignore" -> IGNORE
            "warn" -> WARN
            "hide" -> HIDE
            else -> WARN
        }
    }
}

enum class SavedFeedType {
    FEED,
    LIST,
    TIMELINE,
    UNKNOWN;

    companion object {
        fun fromWire(value: String): SavedFeedType = when (value.lowercase()) {
            "feed" -> FEED
            "list" -> LIST
            "timeline" -> TIMELINE
            else -> UNKNOWN
        }
    }
}

data class SavedFeed(
    val id: String,
    val type: SavedFeedType,
    val value: String,
    val pinned: Boolean
)

@JvmInline
value class MutedWordTarget private constructor(val wireValue: String) {
    companion object {
        val CONTENT = MutedWordTarget("content")
        val TAG = MutedWordTarget("tag")

        fun fromWire(value: String): MutedWordTarget = when (value.lowercase()) {
            CONTENT.wireValue -> CONTENT
            TAG.wireValue -> TAG
            else -> MutedWordTarget(value)
        }
    }
}

data class MutedWord(
    val id: String?,
    val value: String,
    val targets: Set<MutedWordTarget>,
    val actorTarget: String?,
    val expiresAt: Instant?
)

data class ModerationPrefs(
    val adultContentEnabled: Boolean,
    val labels: Map<String, LabelPreference>,
    val labelersPrefs: Map<String, Map<String, LabelPreference>>,
    val labelers: List<String>,
    val mutedWords: List<MutedWord>,
    val hiddenPosts: Set<String>
)

data class FeedViewPrefs(
    val hideReplies: Boolean = false,
    val hideRepliesByUnfollowed: Boolean = false,
    val hideRepliesByLikeCount: Long? = null,
    val hideReposts: Boolean = false,
    val hideQuotePosts: Boolean = false
)

data class ThreadViewPrefs(
    val sort: String = "hotness",
    val treeViewEnabled: Boolean = false
)

data class BskyPreferences(
    val moderationPrefs: ModerationPrefs,
    val savedFeeds: List<SavedFeed>,
    val feedViewPrefs: FeedViewPrefs,
    val threadViewPrefs: ThreadViewPrefs,
    val interests: List<String>,
    val birthDate: Instant?,
    val verificationHideBadges: Boolean,
    val postInteractionSettings: AppBskyActorDefsPostInteractionSettingsPref?,
    /** Raw entries this model does not interpret (incl. Unexpected) — MUST be re-emitted on write. */
    val passthrough: List<AppBskyActorDefsPreferencesPreferencesUnion>
)
