package blue.catbird.feature.circles.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.feature.circles.data.CircleInfo
import blue.catbird.feature.circles.data.CirclePostItem
import blue.catbird.feature.circles.data.CircleReportReason
import blue.catbird.mls.MlsSdkManager
import blue.catbird.theme.CatbirdCornerShapes
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CirclePostComposerSheet(
    circle: CircleInfo?,
    replyTarget: CirclePostItem?,
    supportsImages: Boolean,
    busy: Boolean,
    onDismiss: () -> Unit,
    onPublish: (String) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    val semantic = LocalCatbirdSemanticColors.current
    val trimmed = text.trim()
    val canSubmit = trimmed.isNotEmpty() && trimmed.length <= 1000 && !busy

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = CatbirdCornerShapes.xl,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = semantic.encryptionShield, modifier = Modifier.size(18.dp))
                Text(
                    text =
                        if (replyTarget != null) {
                            "Reply in ${circle?.name ?: "Circle"}"
                        } else {
                            "Post to ${circle?.name ?: "Circle"}"
                        },
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            if (replyTarget?.post != null) {
                Surface(
                    shape = CatbirdCornerShapes.md,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Replying to @${replyTarget.post.author.handle}: ${replyTarget.post.text.take(120)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Encrypted message (${trimmed.length}/1000)") },
                minLines = 4,
                maxLines = 10,
                shape = CatbirdCornerShapes.lg,
                modifier = Modifier.fillMaxWidth().testTag("circle_composer_input"),
            )
            if (!supportsImages) {
                Surface(
                    shape = CatbirdCornerShapes.md,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth().testTag("circle_composer_images_disabled"),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.Default.Image,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                        Text(
                            text = stringResource(R.string.circle_images_disabled_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    shape = CatbirdCornerShapes.pill,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = { onPublish(trimmed) },
                    enabled = canSubmit,
                    shape = CatbirdCornerShapes.pill,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("circle_composer_submit"),
                ) {
                    Text(if (busy) "Sealing…" else "Post")
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/**
 * Privacy-safe Circle post overflow menu:
 * Strictly excludes public Bluesky Pin, Bookmark, Hide, Add-to-List, Quote, and Share actions
 * so private Circle URIs/content never leak to public PDS/AppView endpoints.
 */
@Composable
internal fun CirclePostOverflowMenu(
    item: CirclePostItem,
    viewerDid: String?,
    onDeleteOwnPost: () -> Unit,
    onMuteAuthor: (String) -> Unit,
    onBlockAuthor: (String) -> Unit,
    onReportPost: (String) -> Unit,
    onReportMember: (String) -> Unit,
) {
    val post = item.post ?: return
    val authorDid = post.author.did
    val isOwnPost = viewerDid != null && MlsSdkManager.canonicalDidEquals(viewerDid, authorDid)
    var expanded by remember { mutableStateOf(false) }

    Box {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag("circle_post_overflow_${item.uri}"),
        ) {
            Icon(Icons.Default.MoreVert, contentDescription = "Circle post options")
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            if (isOwnPost) {
                DropdownMenuItem(
                    text = { Text("Delete Circle post", color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    onClick = {
                        expanded = false
                        onDeleteOwnPost()
                    },
                )
            } else {
                DropdownMenuItem(
                    text = { Text("Mute @${post.author.handle}") },
                    leadingIcon = { Icon(Icons.Default.VolumeOff, contentDescription = null) },
                    onClick = {
                        expanded = false
                        onMuteAuthor(authorDid)
                    },
                )
                DropdownMenuItem(
                    text = { Text("Block @${post.author.handle}", color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Icon(Icons.Default.Block, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    onClick = {
                        expanded = false
                        onBlockAuthor(authorDid)
                    },
                )
                DropdownMenuItem(
                    text = { Text("Report Circle post") },
                    leadingIcon = { Icon(Icons.Default.Flag, contentDescription = null) },
                    onClick = {
                        expanded = false
                        onReportPost(authorDid)
                    },
                )
                DropdownMenuItem(
                    text = { Text("Report member") },
                    leadingIcon = { Icon(Icons.Default.Flag, contentDescription = null) },
                    onClick = {
                        expanded = false
                        onReportMember(authorDid)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CircleReportDialog(
    targetHandle: String,
    reportMemberOnly: Boolean,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (CircleReportReason) -> Unit,
) {
    var selectedReason by remember { mutableStateOf(CircleReportReason.Abuse) }
    val semantic = LocalCatbirdSemanticColors.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (reportMemberOnly) "Report @$targetHandle" else "Report Circle Post")
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = semantic.encryptionShield, modifier = Modifier.size(18.dp))
                    Text(
                        text = stringResource(R.string.circle_report_disclosure),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(modifier = Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircleReportReason.entries.forEach { reason ->
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .selectable(
                                        selected = selectedReason == reason,
                                        role = Role.RadioButton,
                                        onClick = { selectedReason = reason },
                                    ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selectedReason == reason, onClick = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(reason.label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        },
        confirmButton = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Cancel")
                }
                TextButton(
                    onClick = { onSubmit(selectedReason) },
                    enabled = !busy,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Submit Report")
                }
            }
        },
    )
}
