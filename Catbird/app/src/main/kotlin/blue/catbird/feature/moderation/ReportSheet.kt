package blue.catbird.feature.moderation

import androidx.compose.runtime.Composable
import blue.catbird.domain.model.ReportSubject
import blue.catbird.feature.moderation.report.ReportWizardSheet

/**
 * ReportSheet delegating to the 4-step Ozone ReportWizardSheet.
 */
@Composable
fun ReportSheet(
    subject: ReportSubject,
    onDismiss: () -> Unit,
    videoTimestampSeconds: Int? = null,
    onReportSubmitted: (() -> Unit)? = null,
) {
    ReportWizardSheet(
        subject = subject,
        onDismiss = onDismiss,
        videoTimestampSeconds = videoTimestampSeconds,
        onReportSubmitted = onReportSubmitted,
    )
}
