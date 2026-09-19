package blue.catbird.feature.moderation.report

import blue.catbird.petrel.generated.ComAtprotoModerationDefsReasonType
import org.junit.Assert.assertEquals
import org.junit.Test

class ReasonCompatTest {

    @Test
    fun `legacy-only labeler receives mapped old reason`() {
        val sent = ReasonCompat.effectiveReason(
            selected = ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTTROLL,
            labelerReasonTypes = listOf(ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONRUDE),
        )
        assertEquals(ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONRUDE, sent)
    }

    @Test
    fun `labeler declaring new reason receives new reason`() {
        val sent = ReasonCompat.effectiveReason(
            selected = ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTTROLL,
            labelerReasonTypes = listOf(
                ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTTROLL,
                ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONRUDE
            ),
        )
        assertEquals(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTTROLL, sent)
    }

    @Test
    fun `labeler with null reasonTypes accepts any reason unchanged`() {
        val sent = ReasonCompat.effectiveReason(
            selected = ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALNCII,
            labelerReasonTypes = null,
        )
        assertEquals(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALNCII, sent)
    }
}
