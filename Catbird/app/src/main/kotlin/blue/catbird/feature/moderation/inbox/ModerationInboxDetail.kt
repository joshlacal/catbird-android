package blue.catbird.feature.moderation.inbox

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.petrel.generated.ToolsOzoneInboxDefsAppealView
import blue.catbird.petrel.generated.ToolsOzoneInboxDefsNotificationPreferences
import blue.catbird.petrel.generated.ToolsOzoneInboxDefsSubjectViewDetail
import blue.catbird.petrel.generated.ToolsOzoneInboxDefsSubjectViewDetailSubjectUnion
import blue.catbird.petrel.generated.ToolsOzoneInboxGetReportOutput
import blue.catbird.petrel.generated.ToolsOzoneInboxGetReportReportViewSubjectUnion
import blue.catbird.theme.titleMediumEmphasizedStyle
import blue.catbird.ui.components.CatbirdInlineErrorBanner
import blue.catbird.util.Graphemes
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Composable
internal fun InboxDetailContent(
    overlay: InboxOverlay,
    retry: () -> Unit,
    save: (ToolsOzoneInboxDefsNotificationPreferences) -> Unit,
    appeal: (String) -> Unit,
    openContext: (InboxContextTarget) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (overlay.loading || overlay.saving) item { LinearWavyProgressIndicator(Modifier.fillMaxWidth()) }
        overlay.error?.let { message ->
            item {
                CatbirdInlineErrorBanner(
                    message = stringResource(message),
                    onRetry = if (overlay.detail == null) retry else null,
                )
            }
        }
        when (val detail = overlay.detail) {
            is InboxDetail.Preferences ->
                item {
                    val prefs = detail.data
                    Column {
                        PreferenceSwitch(
                            R.string.inbox_preferences_reports,
                            prefs.reports,
                            !overlay.saving,
                        ) { save(prefs.copy(reports = it)) }
                        HorizontalDivider()
                        PreferenceSwitch(
                            R.string.inbox_preferences_account,
                            prefs.account,
                            !overlay.saving,
                        ) { save(prefs.copy(account = it)) }
                        HorizontalDivider()
                        PreferenceSwitch(R.string.inbox_preferences_labels, prefs.labels, !overlay.saving) { save(prefs.copy(labels = it)) }
                    }
                }
            is InboxDetail.Report -> item { ReportDetail(detail.data, showArchivedText = overlay.preview?.text.isNullOrBlank()) }
            is InboxDetail.Subject -> subjectDetail(detail.data, overlay, appeal)
            null -> Unit
        }
        overlay.preview?.let { preview ->
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    preview.displayName?.takeIf(String::isNotBlank)?.let { Text(it, style = titleMediumEmphasizedStyle()) }
                    Text("@${preview.handle}")
                    preview.text?.takeIf(String::isNotBlank)?.let { Text(it, maxLines = 4) }
                    val label = if (preview.target is InboxContextTarget.Post) R.string.inbox_open_post else R.string.inbox_open_profile
                    Button(onClick = { openContext(preview.target) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(label))
                    }
                }
            }
        }
    }
}

@Composable
private fun PreferenceSwitch(
    @StringRes title: Int,
    checked: Boolean,
    enabled: Boolean,
    change: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = change)
                .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(title), modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun ReportDetail(
    output: ToolsOzoneInboxGetReportOutput,
    showArchivedText: Boolean,
) {
    val report = output.report
    val label =
        when (report.subject) {
            is ToolsOzoneInboxGetReportReportViewSubjectUnion.RepoRef -> R.string.inbox_reported_account
            is ToolsOzoneInboxGetReportReportViewSubjectUnion.MessageRef -> R.string.inbox_reported_message
            is ToolsOzoneInboxGetReportReportViewSubjectUnion.ConvoRef -> R.string.inbox_reported_chat
            else -> R.string.inbox_reported_content
        }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(label), style = titleMediumEmphasizedStyle(), modifier = Modifier.semantics { heading() })
        Text(stringResource(reportStatus(report.status)))
        reasonLabel(report.reasonType)?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
        report.reason?.let { Text(it) }
        recordText(report.record)?.takeIf { showArchivedText }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        Text(localizedDate(report.createdAt.value), style = MaterialTheme.typography.labelMedium)
        output.resolution?.let { resolution ->
            HorizontalDivider()
            val outcome =
                when (resolution.outcome) {
                    "actionTaken" -> R.string.inbox_outcome_action
                    "noAction" -> R.string.inbox_outcome_no_action
                    else -> R.string.inbox_resolution
                }
            Text(stringResource(outcome))
            resolution.actionTaken?.let { Text(stringResource(enforcementLabel(it))) }
            Text(localizedDate(resolution.resolvedAt.value), style = MaterialTheme.typography.labelMedium)
        }
    }
}

private fun LazyListScope.subjectDetail(
    detail: ToolsOzoneInboxDefsSubjectViewDetail,
    overlay: InboxOverlay,
    onAppeal: (String) -> Unit,
) {
    item { SubjectSummary(detail, overlay.preview) }
    if (overlay.appealed) {
        item { Text(stringResource(R.string.inbox_appeal_sent)) }
    } else if ("appeal" in detail.availableActions.orEmpty() &&
        detail.subject !is ToolsOzoneInboxDefsSubjectViewDetailSubjectUnion.Unexpected
    ) {
        item { AppealEditor(overlay.saving, onAppeal) }
    }
    if (detail.actions.isNotEmpty()) {
        item {
            Text(
                stringResource(R.string.inbox_history),
                style = titleMediumEmphasizedStyle(),
                modifier = Modifier.semantics { heading() },
            )
        }
        items(detail.actions, key = { it.id }) { action ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(enforcementLabel(action.type)), style = MaterialTheme.typography.titleSmall)
                Text(localizedDate(action.createdAt.value), style = MaterialTheme.typography.labelMedium)
                action.reversedAt?.let { Text(stringResource(R.string.inbox_reversed_on, localizedDate(it.value))) }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun SubjectSummary(
    detail: ToolsOzoneInboxDefsSubjectViewDetail,
    preview: InboxPreview?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val title =
            when (detail.subject) {
                is ToolsOzoneInboxDefsSubjectViewDetailSubjectUnion.RepoRef -> R.string.inbox_your_account
                else -> R.string.inbox_your_content
            }
        Text(stringResource(title), style = titleMediumEmphasizedStyle(), modifier = Modifier.semantics { heading() })
        detail.account
            ?.handle
            ?.takeIf { preview == null }
            ?.let { Text("@$it") }
        recordText(detail.record)?.takeIf { preview?.text.isNullOrBlank() }?.let { Text(it) }
        Text(stringResource(enforcementLabel(detail.enforcement.state)))
        detail.enforcement.expiresAt?.let { Text(stringResource(R.string.inbox_expires, localizedDate(it.value))) }
        detail.appeal?.let { AppealStatus(it) }
    }
}

@Composable
private fun AppealStatus(status: ToolsOzoneInboxDefsAppealView) {
    val message =
        when (status.state) {
            "pending" -> R.string.inbox_appeal_pending
            "expired" -> R.string.inbox_appeal_expired
            "superseded" -> R.string.inbox_appeal_superseded
            "resolved" ->
                when (status.outcome) {
                    "approved" -> R.string.inbox_appeal_approved
                    "denied" -> R.string.inbox_appeal_denied
                    else -> R.string.inbox_appeal_reviewed
                }
            else -> null
        }
    if (message != null) Text(stringResource(message))
    if (status.state == "none") {
        status.appealableUntil?.let {
            Text(stringResource(R.string.inbox_appeal_deadline, localizedDate(it.value)))
        }
    }
}

@Composable
private fun AppealEditor(
    saving: Boolean,
    onAppeal: (String) -> Unit,
) {
    var composing by rememberSaveable { mutableStateOf(false) }
    var reason by rememberSaveable { mutableStateOf("") }
    if (!composing) {
        Button(onClick = { composing = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.inbox_appeal))
        }
    } else {
        val count = Graphemes.count(reason)
        val limit = ModerationInboxViewModel.APPEAL_LIMIT
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = reason,
                onValueChange = { reason = it },
                enabled = !saving,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.inbox_appeal_reason)) },
                isError = count > limit,
                supportingText = { Text(stringResource(R.string.inbox_appeal_count, count, limit)) },
                minLines = 2,
                maxLines = 6,
            )
            Button(onClick = { onAppeal(reason) }, enabled = count <= limit && !saving, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.inbox_appeal_submit))
            }
        }
    }
}

private fun recordText(record: JsonElement?): String? =
    ((record as? JsonObject)?.get("text") as? JsonPrimitive)?.takeIf { it.isString }?.content
