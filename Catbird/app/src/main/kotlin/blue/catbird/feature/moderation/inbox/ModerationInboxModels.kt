package blue.catbird.feature.moderation.inbox

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import blue.catbird.R
import blue.catbird.feature.moderation.report.ReportOptions
import blue.catbird.petrel.generated.ToolsOzoneInboxDefsNotification
import blue.catbird.petrel.generated.ToolsOzoneInboxDefsNotificationTargetUnion
import blue.catbird.petrel.generated.ToolsOzoneInboxDefsSubjectRefSubjectUnion
import blue.catbird.petrel.generated.ToolsOzoneInboxDefsSubjectView
import blue.catbird.petrel.generated.ToolsOzoneInboxDefsSubjectViewSubjectUnion
import blue.catbird.petrel.generated.ToolsOzoneInboxListReportsReportView
import blue.catbird.petrel.generated.ToolsOzoneInboxListReportsReportViewSubjectUnion

internal enum class InboxSection(
    @StringRes val title: Int,
    @StringRes val empty: Int,
    val seenSections: List<String>,
) {
    Activity(R.string.inbox_activity, R.string.inbox_empty_activity, listOf("reports", "subjects", "accountStatus")),
    Actions(R.string.inbox_actions, R.string.inbox_empty_actions, listOf("subjects", "accountStatus")),
    Reports(R.string.inbox_reports, R.string.inbox_empty_reports, listOf("reports")),
}

@Immutable
internal sealed interface InboxTarget {
    data class Report(
        val id: Long,
    ) : InboxTarget

    data class Subject(
        val identifier: String,
    ) : InboxTarget
}

@Immutable
internal data class InboxRow(
    val key: String,
    @StringRes val title: Int,
    val date: String,
    val unread: Boolean,
    val target: InboxTarget?,
    @StringRes val description: Int? = null,
)

internal data class InboxPage(
    val items: List<InboxRow>,
    val cursor: String?,
)

internal fun ToolsOzoneInboxDefsNotification.row(): InboxRow {
    val destination =
        when (val reference = target) {
            is ToolsOzoneInboxDefsNotificationTargetUnion.ReportRef -> InboxTarget.Report(reference.value.reportId)
            is ToolsOzoneInboxDefsNotificationTargetUnion.SubjectRef ->
                when (val subject = reference.value.subject) {
                    is ToolsOzoneInboxDefsSubjectRefSubjectUnion.RepoRef -> InboxTarget.Subject(subject.value.did.toString())
                    is ToolsOzoneInboxDefsSubjectRefSubjectUnion.StrongRef -> InboxTarget.Subject(subject.value.uri.toString())
                    is ToolsOzoneInboxDefsSubjectRefSubjectUnion.Unexpected -> null
                }
            else -> null
        }
    val title =
        when (reason) {
            "reportResolved" -> R.string.inbox_report_resolved
            "reportReopened" -> R.string.inbox_report_reopened
            "actionTaken" -> R.string.inbox_action_taken
            "actionReversed" -> R.string.inbox_action_reversed
            "appealResolved" -> R.string.inbox_appeal_reviewed
            "standingChanged" -> R.string.inbox_standing_changed
            else -> R.string.inbox_update
        }
    return InboxRow("notification:$id", title, createdAt.value, !isRead, destination)
}

internal fun ToolsOzoneInboxDefsSubjectView.row(): InboxRow {
    val identifier =
        when (val ref = subject) {
            is ToolsOzoneInboxDefsSubjectViewSubjectUnion.RepoRef -> ref.value.did.toString()
            is ToolsOzoneInboxDefsSubjectViewSubjectUnion.StrongRef -> ref.value.uri.toString()
            is ToolsOzoneInboxDefsSubjectViewSubjectUnion.Unexpected -> null
        }
    return InboxRow(
        key = identifier ?: "unknown:$subject:${createdAt.value}",
        title =
            when (subject) {
                is ToolsOzoneInboxDefsSubjectViewSubjectUnion.RepoRef -> R.string.inbox_your_account
                else -> R.string.inbox_your_content
            },
        date = updatedAt.value,
        unread = !isRead,
        target = identifier?.let(InboxTarget::Subject),
        description = enforcementLabel(enforcement.state),
    )
}

internal fun ToolsOzoneInboxListReportsReportView.row(): InboxRow {
    val title =
        when (subject) {
            is ToolsOzoneInboxListReportsReportViewSubjectUnion.RepoRef -> R.string.inbox_reported_account
            is ToolsOzoneInboxListReportsReportViewSubjectUnion.MessageRef -> R.string.inbox_reported_message
            is ToolsOzoneInboxListReportsReportViewSubjectUnion.ConvoRef -> R.string.inbox_reported_chat
            else -> R.string.inbox_reported_content
        }
    return InboxRow("report:$id", title, updatedAt.value, !isRead, InboxTarget.Report(id), reportStatus(status))
}

@StringRes
internal fun enforcementLabel(state: String): Int =
    when (state) {
        "none" -> R.string.inbox_no_enforcement
        "labeled", "labelApplied" -> R.string.inbox_labeled
        "removed", "takendown", "takedown" -> R.string.inbox_taken_down
        "suspended", "suspension" -> R.string.inbox_suspended
        "strike" -> R.string.inbox_strike
        "warn", "warning" -> R.string.inbox_warning
        else -> R.string.inbox_action_taken
    }

@StringRes
internal fun reportStatus(status: String): Int =
    when (status) {
        "resolved" -> R.string.inbox_report_resolved
        "pending" -> R.string.inbox_report_pending
        else -> R.string.inbox_update
    }

internal fun reasonLabel(reason: String): String? =
    ReportOptions.categories.firstNotNullOfOrNull { category ->
        category.options.firstOrNull { it.reason.value == reason }?.title
    }
