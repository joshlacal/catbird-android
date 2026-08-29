package blue.catbird.feature.moderation.report

import blue.catbird.petrel.generated.ComAtprotoModerationDefsReasonType

object ReportOptions {
    data class Category(
        val key: String,
        val title: String,
        val description: String,
        val options: List<Option>
    )

    data class Option(
        val title: String,
        val reason: ComAtprotoModerationDefsReasonType
    )

    val categories: List<Category> = listOf(
        Category(
            key = "misleading",
            title = "Misleading",
            description = "Spam or other inauthentic behavior or deception",
            options = listOf(
                Option("Spam", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM),
                Option("Scam", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSCAM),
                Option("Fake account or bot", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGBOT),
                Option("Impersonation", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGIMPERSONATION),
                Option("False information about elections", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGELECTIONS),
                Option("Other misleading content", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGOTHER),
            )
        ),
        Category(
            key = "sexualAdultContent",
            title = "Adult content",
            description = "Unlabeled, abusive, or non-consensual adult content",
            options = listOf(
                Option("Unlabeled adult content", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALUNLABELED),
                Option("Adult sexual abuse content", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALABUSECONTENT),
                Option("Non-consensual intimate imagery", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALNCII),
                Option("Deepfake adult content", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALDEEPFAKE),
                Option("Animal sexual abuse", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALANIMAL),
                Option("Other sexual violence content", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALOTHER),
            )
        ),
        Category(
            key = "harassmentHate",
            title = "Harassment or hate",
            description = "Abusive or discriminatory behavior",
            options = listOf(
                Option("Trolling", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTTROLL),
                Option("Targeted harassment", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTTARGETED),
                Option("Hate speech", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTHATESPEECH),
                Option("Doxxing", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTDOXXING),
                Option("Other harassing or hateful content", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTOTHER),
            )
        ),
        Category(
            key = "violencePhysicalHarm",
            title = "Violence",
            description = "Violent or threatening content",
            options = listOf(
                Option("Animal welfare", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONVIOLENCEANIMAL),
                Option("Threats or incitement", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONVIOLENCETHREATS),
                Option("Graphic violent content", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONVIOLENCEGRAPHICCONTENT),
                Option("Glorification of violence", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONVIOLENCEGLORIFICATION),
                Option("Extremist content", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONVIOLENCEEXTREMISTCONTENT),
                Option("Human trafficking", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONVIOLENCETRAFFICKING),
                Option("Other violent content", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONVIOLENCEOTHER),
            )
        ),
        Category(
            key = "childSafety",
            title = "Child safety",
            description = "Harming or endangering minors",
            options = listOf(
                Option("Child Sexual Abuse Material (CSAM)", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYCSAM),
                Option("Grooming or predatory behavior", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYGROOM),
                Option("Privacy violation of a minor", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYPRIVACY),
                Option("Minor harassment or bullying", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYHARASSMENT),
                Option("Other child safety issue", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYOTHER),
            )
        ),
        Category(
            key = "selfHarm",
            title = "Self-harm or dangerous behaviors",
            description = "Harmful or high-risk activities",
            options = listOf(
                Option("Content promoting or depicting self-harm", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSELFHARMCONTENT),
                Option("Eating disorders", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSELFHARMED),
                Option("Dangerous challenges or activities", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSELFHARMSTUNTS),
                Option("Dangerous substances or drug abuse", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSELFHARMSUBSTANCES),
                Option("Other dangerous content", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSELFHARMOTHER),
            )
        ),
        Category(
            key = "ruleBreaking",
            title = "Breaking site rules",
            description = "Banned activities or security violations",
            options = listOf(
                Option("Hacking or system attacks", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONRULESITESECURITY),
                Option("Promoting or selling prohibited items or services", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONRULEPROHIBITEDSALES),
                Option("Banned user returning", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONRULEBANEVASION),
                Option("Other network rule-breaking", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONRULEOTHER),
            )
        ),
        Category(
            key = "other",
            title = "Other",
            description = "An issue not included in these options",
            options = listOf(
                Option("Other", ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONOTHER)
            )
        ),
    )

    val detailsReasons: Set<ComAtprotoModerationDefsReasonType> = setOf(
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONVIOLENCEOTHER,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALOTHER,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYOTHER,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTOTHER,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGOTHER,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONRULEOTHER,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSELFHARMOTHER,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONOTHER,
        ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONOTHER,
    )

    val bskyOnlyReasons: Set<ComAtprotoModerationDefsReasonType> = setOf(
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYCSAM,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYGROOM,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYOTHER,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONVIOLENCEEXTREMISTCONTENT,
    )
}
