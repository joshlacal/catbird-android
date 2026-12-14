package blue.catbird.services.moderation

import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabelValueDefinition
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabelValueDefinitionStrings
import java.util.Locale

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
    // labeler DID; null = global/bundled
    val definedBy: String?,
)

internal fun interpretPolicies(
    labelerDid: String,
    defs: List<ComAtprotoLabelDefsLabelValueDefinition>,
    currentLocale: String = Locale.getDefault().language,
): Map<String, InterpretedLabelDefinition> {
    val result = mutableMapOf<String, InterpretedLabelDefinition>()
    for (d in defs) {
        val matchingLocale = selectLocalizedStrings(d.locales, currentLocale)
        result[d.identifier] =
            InterpretedLabelDefinition(
                identifier = d.identifier,
                blurs = parseLabelBlurs(d.blurs),
                severity = parseLabelSeverity(d.severity),
                defaultSetting = parseDefaultLabelPreference(d.defaultSetting),
                adultOnly = d.adultOnly ?: false,
                configurable = true,
                localizedName = matchingLocale?.name,
                localizedDescription = matchingLocale?.description,
                definedBy = labelerDid,
            )
    }
    return result
}

private fun parseLabelBlurs(blurs: String): LabelBlurs =
    when (blurs.lowercase()) {
        "content" -> LabelBlurs.CONTENT
        "media" -> LabelBlurs.MEDIA
        else -> LabelBlurs.NONE
    }

private fun parseLabelSeverity(severity: String): LabelSeverity =
    when (severity.lowercase()) {
        "alert" -> LabelSeverity.ALERT
        "inform" -> LabelSeverity.INFORM
        else -> LabelSeverity.NONE
    }

private fun parseDefaultLabelPreference(defaultSetting: String?): LabelPreference =
    when (defaultSetting?.lowercase()) {
        "ignore" -> LabelPreference.IGNORE
        "warn" -> LabelPreference.WARN
        "hide" -> LabelPreference.HIDE
        else -> LabelPreference.WARN
    }

private fun selectLocalizedStrings(
    locales: List<ComAtprotoLabelDefsLabelValueDefinitionStrings>,
    currentLocale: String,
): ComAtprotoLabelDefsLabelValueDefinitionStrings? =
    locales.find { it.lang.value.equals(currentLocale, ignoreCase = true) }
        ?: locales.find { it.lang.value.equals("en", ignoreCase = true) }
        ?: locales.firstOrNull()

object GlobalLabels {
    val DEFS: Map<String, InterpretedLabelDefinition> =
        mapOf(
            "!hide" to
                InterpretedLabelDefinition(
                    identifier = "!hide",
                    blurs = LabelBlurs.CONTENT,
                    severity = LabelSeverity.ALERT,
                    defaultSetting = LabelPreference.HIDE,
                    adultOnly = false,
                    configurable = false,
                    localizedName = "Content hidden",
                    localizedDescription = "This content has been hidden by moderators",
                    definedBy = null,
                ),
            "!warn" to
                InterpretedLabelDefinition(
                    identifier = "!warn",
                    blurs = LabelBlurs.CONTENT,
                    severity = LabelSeverity.INFORM,
                    defaultSetting = LabelPreference.WARN,
                    adultOnly = false,
                    configurable = false,
                    localizedName = "Content warning",
                    localizedDescription = "This content has a warning label",
                    definedBy = null,
                ),
            "!no-unauthenticated" to
                InterpretedLabelDefinition(
                    identifier = "!no-unauthenticated",
                    blurs = LabelBlurs.CONTENT,
                    severity = LabelSeverity.INFORM,
                    defaultSetting = LabelPreference.HIDE,
                    adultOnly = false,
                    configurable = false,
                    localizedName = "Sign-in required",
                    localizedDescription = "Content requires sign-in",
                    definedBy = null,
                ),
            "porn" to
                InterpretedLabelDefinition(
                    identifier = "porn",
                    blurs = LabelBlurs.MEDIA,
                    severity = LabelSeverity.ALERT,
                    defaultSetting = LabelPreference.HIDE,
                    adultOnly = true,
                    configurable = true,
                    localizedName = "Adult Content (Pornography)",
                    localizedDescription = "Explicit sexual images or video",
                    definedBy = null,
                ),
            "sexual" to
                InterpretedLabelDefinition(
                    identifier = "sexual",
                    blurs = LabelBlurs.MEDIA,
                    severity = LabelSeverity.ALERT,
                    defaultSetting = LabelPreference.WARN,
                    adultOnly = true,
                    configurable = true,
                    localizedName = "Sexually Suggestive",
                    localizedDescription = "Not pornography, but sexually suggestive",
                    definedBy = null,
                ),
            "nudity" to
                InterpretedLabelDefinition(
                    identifier = "nudity",
                    blurs = LabelBlurs.MEDIA,
                    severity = LabelSeverity.ALERT,
                    defaultSetting = LabelPreference.WARN,
                    adultOnly = true,
                    configurable = true,
                    localizedName = "Nudity",
                    localizedDescription = "Artistic, non-sexual nudity",
                    definedBy = null,
                ),
            "graphic-media" to
                InterpretedLabelDefinition(
                    identifier = "graphic-media",
                    blurs = LabelBlurs.MEDIA,
                    severity = LabelSeverity.ALERT,
                    defaultSetting = LabelPreference.WARN,
                    adultOnly = false,
                    configurable = true,
                    localizedName = "Graphic Media",
                    localizedDescription = "Explicit violence or disturbing images",
                    definedBy = null,
                ),
            "gore" to
                InterpretedLabelDefinition(
                    identifier = "gore",
                    blurs = LabelBlurs.MEDIA,
                    severity = LabelSeverity.ALERT,
                    defaultSetting = LabelPreference.WARN,
                    adultOnly = false,
                    configurable = true,
                    localizedName = "Graphic Violence (Gore)",
                    localizedDescription = "Violent or gory content",
                    definedBy = null,
                ),
            "spam" to
                InterpretedLabelDefinition(
                    identifier = "spam",
                    blurs = LabelBlurs.CONTENT,
                    severity = LabelSeverity.INFORM,
                    defaultSetting = LabelPreference.WARN,
                    adultOnly = false,
                    configurable = true,
                    localizedName = "Spam",
                    localizedDescription = "Excessive spam or unwanted commercial content",
                    definedBy = null,
                ),
            "impersonation" to
                InterpretedLabelDefinition(
                    identifier = "impersonation",
                    blurs = LabelBlurs.CONTENT,
                    severity = LabelSeverity.INFORM,
                    defaultSetting = LabelPreference.WARN,
                    adultOnly = false,
                    configurable = true,
                    localizedName = "Impersonation",
                    localizedDescription = "Accounts pretending to be someone else",
                    definedBy = null,
                ),
            "automated-funnel" to
                InterpretedLabelDefinition(
                    identifier = "automated-funnel",
                    blurs = LabelBlurs.NONE,
                    severity = LabelSeverity.NONE,
                    defaultSetting = LabelPreference.WARN,
                    adultOnly = false,
                    configurable = true,
                    localizedName = "Automated Promo Funnel",
                    localizedDescription =
                        "This account mass-replies across unrelated threads to drive clicks to an external link.",
                    definedBy = null,
                ),
        )
}
