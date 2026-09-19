package blue.catbird.services.moderation

import blue.catbird.data.prefs.model.LabelPreference

enum class LabelBlurs { CONTENT, MEDIA, NONE }
enum class LabelSeverity { ALERT, INFORM, NONE }

data class InterpretedLabelDefinition(
    val identifier: String,
    val blurs: LabelBlurs,
    val severity: LabelSeverity,
    val defaultSetting: LabelPreference,
    val adultOnly: Boolean,
    val configurable: Boolean,
    val localizedName: String?,
    val localizedDescription: String?,
    val definedBy: String?   // labeler DID; null = global/bundled
)

object GlobalLabels {
    val DEFS: Map<String, InterpretedLabelDefinition> = mapOf(
        "!hide" to InterpretedLabelDefinition(
            identifier = "!hide",
            blurs = LabelBlurs.CONTENT,
            severity = LabelSeverity.ALERT,
            defaultSetting = LabelPreference.HIDE,
            adultOnly = false,
            configurable = false,
            localizedName = "Content hidden",
            localizedDescription = "This content has been hidden by moderators",
            definedBy = null
        ),
        "!warn" to InterpretedLabelDefinition(
            identifier = "!warn",
            blurs = LabelBlurs.CONTENT,
            severity = LabelSeverity.INFORM,
            defaultSetting = LabelPreference.WARN,
            adultOnly = false,
            configurable = false,
            localizedName = "Content warning",
            localizedDescription = "This content has a warning label",
            definedBy = null
        ),
        "!no-unauthenticated" to InterpretedLabelDefinition(
            identifier = "!no-unauthenticated",
            blurs = LabelBlurs.CONTENT,
            severity = LabelSeverity.INFORM,
            defaultSetting = LabelPreference.HIDE,
            adultOnly = false,
            configurable = false,
            localizedName = "Sign-in required",
            localizedDescription = "Content requires sign-in",
            definedBy = null
        ),
        "porn" to InterpretedLabelDefinition(
            identifier = "porn",
            blurs = LabelBlurs.MEDIA,
            severity = LabelSeverity.ALERT,
            defaultSetting = LabelPreference.HIDE,
            adultOnly = true,
            configurable = true,
            localizedName = "Adult Content (Pornography)",
            localizedDescription = "Explicit sexual images or video",
            definedBy = null
        ),
        "sexual" to InterpretedLabelDefinition(
            identifier = "sexual",
            blurs = LabelBlurs.MEDIA,
            severity = LabelSeverity.ALERT,
            defaultSetting = LabelPreference.WARN,
            adultOnly = true,
            configurable = true,
            localizedName = "Sexually Suggestive",
            localizedDescription = "Not pornography, but sexually suggestive",
            definedBy = null
        ),
        "nudity" to InterpretedLabelDefinition(
            identifier = "nudity",
            blurs = LabelBlurs.MEDIA,
            severity = LabelSeverity.ALERT,
            defaultSetting = LabelPreference.WARN,
            adultOnly = true,
            configurable = true,
            localizedName = "Nudity",
            localizedDescription = "Artistic, non-sexual nudity",
            definedBy = null
        ),
        "graphic-media" to InterpretedLabelDefinition(
            identifier = "graphic-media",
            blurs = LabelBlurs.MEDIA,
            severity = LabelSeverity.ALERT,
            defaultSetting = LabelPreference.WARN,
            adultOnly = false,
            configurable = true,
            localizedName = "Graphic Media",
            localizedDescription = "Explicit violence or disturbing images",
            definedBy = null
        ),
        "gore" to InterpretedLabelDefinition(
            identifier = "gore",
            blurs = LabelBlurs.MEDIA,
            severity = LabelSeverity.ALERT,
            defaultSetting = LabelPreference.WARN,
            adultOnly = false,
            configurable = true,
            localizedName = "Graphic Violence (Gore)",
            localizedDescription = "Violent or gory content",
            definedBy = null
        ),
        "spam" to InterpretedLabelDefinition(
            identifier = "spam",
            blurs = LabelBlurs.CONTENT,
            severity = LabelSeverity.INFORM,
            defaultSetting = LabelPreference.WARN,
            adultOnly = false,
            configurable = true,
            localizedName = "Spam",
            localizedDescription = "Excessive spam or unwanted commercial content",
            definedBy = null
        ),
        "impersonation" to InterpretedLabelDefinition(
            identifier = "impersonation",
            blurs = LabelBlurs.CONTENT,
            severity = LabelSeverity.INFORM,
            defaultSetting = LabelPreference.WARN,
            adultOnly = false,
            configurable = true,
            localizedName = "Impersonation",
            localizedDescription = "Accounts pretending to be someone else",
            definedBy = null
        )
    )
}
