package blue.catbird.feature.chat.bluesky

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.ui.adaptive.adaptiveDialogWidth

private data class ReportOption(
    val type: String,
    val label: String,
)

private val ReportOptions =
    listOf(
        ReportOption("com.atproto.moderation.defs#reasonSpam", "Spam"),
        ReportOption("com.atproto.moderation.defs#reasonViolation", "Community Guidelines Violation"),
        ReportOption("com.atproto.moderation.defs#reasonMisleading", "Misleading"),
        ReportOption("com.atproto.moderation.defs#reasonSexual", "Unwanted Sexual Content"),
        ReportOption("com.atproto.moderation.defs#reasonRude", "Rude or Harassing"),
        ReportOption("com.atproto.moderation.defs#reasonOther", "Other"),
    )

@Composable
fun ReportMessageDialog(
    onDismiss: () -> Unit,
    onSubmit: (reasonType: String, details: String?) -> Unit,
    title: String = "Report Message",
) {
    var selectedReason by remember { mutableStateOf(ReportOptions.first().type) }
    var details by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.adaptiveDialogWidth(),
        shape =
            androidx.compose.foundation.shape
                .RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = title,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .imePadding()
                        .selectableGroup(),
            ) {
                ReportOptions.forEach { option ->
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = (option.type == selectedReason),
                                    onClick = { selectedReason = option.type },
                                    role = Role.RadioButton,
                                ).padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = (option.type == selectedReason),
                            onClick = null,
                        )
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = details,
                    onValueChange = { if (it.length <= 300) details = it },
                    label = { Text(stringResource(R.string.chat_details_optional)) },
                    placeholder = { Text(stringResource(R.string.chat_describe_the_issue)) },
                    shape =
                        androidx.compose.foundation.shape
                            .RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3,
                    supportingText = { Text("${details.length}/300") },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSubmit(selectedReason, details.takeIf { it.isNotBlank() })
                },
                shape = androidx.compose.foundation.shape.CircleShape,
            ) {
                Text(stringResource(R.string.chat_submit_report))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shape = androidx.compose.foundation.shape.CircleShape,
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
fun AfterReportDialog(
    onDismiss: () -> Unit,
    onBlock: (() -> Unit)?,
    onLeave: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape =
            androidx.compose.foundation.shape
                .RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                stringResource(R.string.chat_report_submitted),
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            )
        },
        text = {
            Text(
                stringResource(
                    if (onBlock != null) {
                        R.string.chat_thank_you_for_submitting_this_report
                    } else {
                        R.string.chat_thank_you_for_submitting_this_report_group
                    },
                ),
            )
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onBlock != null) {
                    TextButton(
                        onClick = {
                            onBlock()
                            onDismiss()
                        },
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text(stringResource(R.string.lists_block), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(
                    onClick = {
                        onLeave()
                        onDismiss()
                    },
                    shape = androidx.compose.foundation.shape.CircleShape,
                ) {
                    Text(stringResource(R.string.chat_leave), color = MaterialTheme.colorScheme.error)
                }
                TextButton(
                    onClick = onDismiss,
                    shape = androidx.compose.foundation.shape.CircleShape,
                ) {
                    Text(stringResource(R.string.common_done))
                }
            }
        },
    )
}
