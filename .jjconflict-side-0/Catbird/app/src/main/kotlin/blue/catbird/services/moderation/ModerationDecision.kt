package blue.catbird.services.moderation

import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabel

enum class ModerationContext {
    PROFILE_LIST,
    PROFILE_VIEW,
    AVATAR,
    BANNER,
    DISPLAY_NAME,
    CONTENT_LIST,
    CONTENT_VIEW,
    CONTENT_MEDIA
}

enum class LabelTarget {
    ACCOUNT,
    PROFILE,
    CONTENT
}

sealed interface ModerationCause {
    val priority: Int

    data class Blocking(val uri: String) : ModerationCause {
        override val priority = 4
    }

    data object BlockedBy : ModerationCause {
        override val priority = 4
    }

    data object Muted : ModerationCause {
        override val priority = 6
    }

    data class MutedWord(val word: String) : ModerationCause {
        override val priority = 6
    }

    data object HiddenPost : ModerationCause {
        override val priority = 6
    }

    data class Label(
        val label: String,
        val labelerDid: String?,
        val def: InterpretedLabelDefinition,
        val setting: LabelPreference,
        val target: LabelTarget,
        override val priority: Int
    ) : ModerationCause
}

data class ModerationUi(
    val filter: Boolean,
    val blur: Boolean,
    val alert: Boolean,
    val inform: Boolean,
    val noOverride: Boolean,
    val primaryCause: ModerationCause?
)

class ModerationDecision internal constructor(
    private val causes: List<ModerationCause>,
    private val isMe: Boolean
) {
    val allCauses: List<ModerationCause> get() = causes

    fun ui(context: ModerationContext): ModerationUi {
        if (isMe && causes.none { it is ModerationCause.Label && !it.def.configurable }) {
            // Self content is unmoderated except for unconfigurable labels like !hide
            return ModerationUi(
                filter = false,
                blur = false,
                alert = false,
                inform = false,
                noOverride = false,
                primaryCause = null
            )
        }

        var filter = false
        var blur = false
        var alert = false
        var inform = false
        var noOverride = false
        var primaryCause: ModerationCause? = null

        // Sort causes by priority ascending (1 highest, 8 lowest)
        val sortedCauses = causes.sortedBy { it.priority }

        for (cause in sortedCauses) {
            when (cause) {
                is ModerationCause.Blocking, is ModerationCause.BlockedBy -> {
                    if (context == ModerationContext.PROFILE_VIEW) {
                        alert = true
                    } else {
                        filter = true
                    }
                    if (primaryCause == null) primaryCause = cause
                }
                is ModerationCause.Muted, is ModerationCause.MutedWord -> {
                    if (context == ModerationContext.CONTENT_LIST || context == ModerationContext.PROFILE_LIST) {
                        filter = true
                    } else if (context == ModerationContext.CONTENT_VIEW) {
                        inform = true
                    }
                    if (primaryCause == null) primaryCause = cause
                }
                is ModerationCause.HiddenPost -> {
                    if (context == ModerationContext.CONTENT_LIST) {
                        filter = true
                    }
                    if (primaryCause == null) primaryCause = cause
                }
                is ModerationCause.Label -> {
                    val appliesToContext = when (cause.target) {
                        LabelTarget.ACCOUNT -> true
                        LabelTarget.PROFILE -> context in listOf(ModerationContext.PROFILE_LIST, ModerationContext.PROFILE_VIEW, ModerationContext.AVATAR, ModerationContext.BANNER, ModerationContext.DISPLAY_NAME)
                        LabelTarget.CONTENT -> context in listOf(ModerationContext.CONTENT_LIST, ModerationContext.CONTENT_VIEW, ModerationContext.CONTENT_MEDIA)
                    }

                    if (appliesToContext) {
                        when (cause.setting) {
                            LabelPreference.HIDE -> {
                                if (context == ModerationContext.CONTENT_LIST || context == ModerationContext.PROFILE_LIST) {
                                    filter = true
                                } else {
                                    blur = true
                                }
                                if (cause.def.severity == LabelSeverity.ALERT) alert = true
                                if (!cause.def.configurable) noOverride = true
                            }
                            LabelPreference.WARN -> {
                                if (cause.def.blurs == LabelBlurs.MEDIA && context == ModerationContext.CONTENT_MEDIA) {
                                    blur = true
                                } else if (cause.def.blurs == LabelBlurs.CONTENT) {
                                    blur = true
                                }
                                if (cause.def.severity == LabelSeverity.ALERT) alert = true
                                if (cause.def.severity == LabelSeverity.INFORM) inform = true
                            }
                            LabelPreference.IGNORE -> {
                                if (cause.def.severity == LabelSeverity.INFORM && context == ModerationContext.CONTENT_VIEW) {
                                    inform = true
                                }
                            }
                        }
                        if (primaryCause == null) primaryCause = cause
                    }
                }
            }
        }

        return ModerationUi(
            filter = filter,
            blur = blur,
            alert = alert,
            inform = inform,
            noOverride = noOverride,
            primaryCause = primaryCause
        )
    }
}

/** Decisions attached to each post for the UI layer. */
data class PostModeration(
    val decision: ModerationDecision,
    val list: ModerationUi,
    val view: ModerationUi,
    val media: ModerationUi,
)

/** Decisions attached to each profile for the UI layer. */
data class ProfileModeration(
    val decision: ModerationDecision,
    val screen: ModerationUi,
    val listRow: ModerationUi,
    val avatar: ModerationUi,
    val banner: ModerationUi,
)
