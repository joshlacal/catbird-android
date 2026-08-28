package blue.catbird.feature.moderation.report

import blue.catbird.petrel.generated.ComAtprotoModerationDefsReasonType

object ReasonCompat {
    val newToOld: Map<ComAtprotoModerationDefsReasonType, ComAtprotoModerationDefsReasonType> = mapOf(
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONAPPEAL to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONAPPEAL,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONOTHER to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONOTHER,

        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONVIOLENCEANIMAL to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONVIOLENCETHREATS to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONVIOLENCEGRAPHICCONTENT to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONVIOLENCEGLORIFICATION to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONVIOLENCEEXTREMISTCONTENT to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONVIOLENCETRAFFICKING to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONVIOLENCEOTHER to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,

        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALABUSECONTENT to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONSEXUAL,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALNCII to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONSEXUAL,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALDEEPFAKE to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONSEXUAL,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALANIMAL to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONSEXUAL,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALUNLABELED to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONSEXUAL,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALOTHER to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONSEXUAL,

        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYCSAM to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYGROOM to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYPRIVACY to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYHARASSMENT to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYOTHER to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,

        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTTROLL to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONRUDE,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTTARGETED to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONRUDE,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTHATESPEECH to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONRUDE,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTDOXXING to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONRUDE,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTOTHER to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONRUDE,

        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGBOT to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONMISLEADING,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGIMPERSONATION to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONMISLEADING,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONSPAM,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSCAM to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONMISLEADING,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGELECTIONS to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONMISLEADING,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGOTHER to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONMISLEADING,

        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONRULESITESECURITY to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONRULEPROHIBITEDSALES to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONRULEBANEVASION to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONRULEOTHER to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,

        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSELFHARMCONTENT to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSELFHARMED to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSELFHARMSTUNTS to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSELFHARMSUBSTANCES to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
        ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSELFHARMOTHER to
            ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION,
    )

    /**
     * Reason actually sent, honoring the labeler's declared reasonTypes (null = send new).
     */
    fun effectiveReason(
        selected: ComAtprotoModerationDefsReasonType,
        labelerReasonTypes: List<ComAtprotoModerationDefsReasonType>?
    ): ComAtprotoModerationDefsReasonType {
        if (labelerReasonTypes == null) {
            return selected
        }
        if (selected in labelerReasonTypes) {
            return selected
        }
        val mappedOld = newToOld[selected]
        if (mappedOld != null && mappedOld in labelerReasonTypes) {
            return mappedOld
        }
        return selected
    }
}
