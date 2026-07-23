package blue.catbird.domain.model

/**
 * Domain models for content moderation across feeds, profiles, and messages.
 */

data class Label(
    val value: String,
    val src: String,
    val uri: String,
    val cts: String,
    val neg: Boolean? = null
)

data class LabelPreference(
    val labelValue: String,
    val visibility: LabelVisibility
)

enum class LabelVisibility {
    SHOW, WARN, HIDE
}

data class LabelPreferences(
    val preferences: Map<String, LabelVisibility>
) {
    fun visibilityFor(labelValue: String): LabelVisibility =
        preferences[labelValue] ?: defaults[labelValue] ?: LabelVisibility.WARN

    companion object {
        val defaults: Map<String, LabelVisibility> = mapOf(
            "porn" to LabelVisibility.HIDE,
            "sexual" to LabelVisibility.WARN,
            "nudity" to LabelVisibility.WARN,
            "nsfl" to LabelVisibility.HIDE,
            "gore" to LabelVisibility.HIDE,
            "graphic-media" to LabelVisibility.WARN,
            "!hide" to LabelVisibility.HIDE,
            "!warn" to LabelVisibility.WARN,
            "!no-promote" to LabelVisibility.SHOW,
            "!no-unauthenticated" to LabelVisibility.SHOW,
            "dmca-violation" to LabelVisibility.HIDE,
            "doxxing" to LabelVisibility.HIDE,
            "spoiler" to LabelVisibility.WARN
        )

        val DEFAULT = LabelPreferences(defaults)
    }
}

sealed class ContentVisibility {
    data object Show : ContentVisibility()
    data class Warn(val message: String) : ContentVisibility()
    data object Hide : ContentVisibility()
}

data class ReportReason(
    val type: ReportType,
    val description: String? = null
)

enum class ReportType(val apiValue: String, val displayName: String) {
    SPAM("com.atproto.moderation.defs#reasonSpam", "Spam"),
    VIOLATION("com.atproto.moderation.defs#reasonViolation", "Community Guidelines Violation"),
    MISLEADING("com.atproto.moderation.defs#reasonMisleading", "Misleading"),
    SEXUAL("com.atproto.moderation.defs#reasonSexual", "Unwanted Sexual Content"),
    RUDE("com.atproto.moderation.defs#reasonRude", "Rude or Harassing"),
    OTHER("com.atproto.moderation.defs#reasonOther", "Other")
}

sealed class ReportSubject {
    data class Post(val uri: String, val cid: String) : ReportSubject()
    data class Account(val did: String) : ReportSubject()
}

data class MutedWord(
    val value: String,
    val targets: List<String> = listOf("content", "tag")
) {
    companion object {
        const val TARGET_CONTENT = "content"
        const val TARGET_TAG = "tag"
    }
}

data class ModerationProfile(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?
)

data class ProfilePage(
    val profiles: List<ModerationProfile>,
    val cursor: String?
)
