package blue.catbird.feature.circles.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.feature.circles.data.CircleAvailability
import blue.catbird.feature.circles.data.CircleInfo
import blue.catbird.feature.circles.data.CircleMemberProfile
import blue.catbird.theme.CatbirdCornerShapes
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.ui.components.AvatarImage

@Composable
internal fun EnableCirclesConsentCard(
    availability: CircleAvailability,
    busy: Boolean,
    onEnable: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalCatbirdSemanticColors.current
    val isReauth = availability == CircleAvailability.SessionExpired
    val isRemoved = availability == CircleAvailability.Removed
    Card(
        modifier = modifier.fillMaxWidth().padding(16.dp).testTag("circles_enable_card"),
        shape = CatbirdCornerShapes.xl,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    imageVector = if (isRemoved) Icons.Default.Warning else Icons.Default.Lock,
                    contentDescription = null,
                    tint = if (isRemoved) semantic.warning else semantic.encryptionShield,
                )
                Text(
                    text =
                        when {
                            isRemoved -> "Circle Access Removed"
                            isReauth -> "Re-authorize Private Circles"
                            else -> "Private End-to-End Encrypted Circles"
                        },
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Text(
                text =
                    when {
                        isRemoved -> stringResource(R.string.circle_removed)
                        isReauth -> stringResource(R.string.circle_session_expired)
                        else ->
                            "Circles let you share encrypted posts with a chosen group of friends. " +
                                "Approving Circle permissions updates your account session without signing out."
                    },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!isRemoved) {
                Button(
                    onClick = onEnable,
                    enabled = !busy,
                    shape = CatbirdCornerShapes.pill,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("circles_enable_cta"),
                ) {
                    Text(stringResource(if (isReauth) R.string.circle_reauth_button else R.string.circle_enable_button))
                }
            } else {
                OutlinedButton(
                    onClick = onRetry,
                    enabled = !busy,
                    shape = CatbirdCornerShapes.pill,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.circle_retry))
                }
            }
        }
    }
}

@Composable
internal fun CirclesUnavailableCard(
    availability: CircleAvailability,
    busy: Boolean,
    onBackToHome: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDisabled = availability == CircleAvailability.Disabled
    Card(
        modifier = modifier.fillMaxWidth().padding(16.dp).testTag("circles_unavailable_card"),
        shape = CatbirdCornerShapes.xl,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(
                    imageVector = Icons.Default.CloudOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text =
                        stringResource(
                            if (isDisabled) R.string.circle_disabled_title else R.string.circle_unsupported_title,
                        ),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Text(
                text = stringResource(if (isDisabled) R.string.circle_disabled else R.string.circle_unsupported),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onBackToHome,
                shape = CatbirdCornerShapes.pill,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("circles_back_to_home_cta"),
            ) {
                Text(stringResource(R.string.circle_back_to_home))
            }
            OutlinedButton(
                onClick = onRetry,
                enabled = !busy,
                shape = CatbirdCornerShapes.pill,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("circles_unavailable_retry_cta"),
            ) {
                Text(stringResource(R.string.circle_retry))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun CreateCircleSheet(
    state: CirclesState,
    onDismiss: () -> Unit,
    onSearchCandidates: (String) -> Unit,
    onOpenEncryptedSetup: (() -> Unit)?,
    onCreate: (String, String?, List<CircleMemberProfile>) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    val selected = remember { mutableStateListOf<CircleMemberProfile>() }
    val semantic = LocalCatbirdSemanticColors.current
    val trimmedName = name.trim()
    val valid = trimmedName.length in 1..64 && description.trim().length <= 240 && !state.busyAction

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = CatbirdCornerShapes.xl,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text("New Private Circle", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(4.dp))
                Surface(
                    color = semantic.encryptionShield.copy(alpha = 0.14f),
                    shape = CatbirdCornerShapes.pill,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = semantic.encryptionShield,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text =
                                if (state.mlsEncryptionReady) {
                                    "End-to-end encrypted Circle"
                                } else {
                                    "Enable Encrypted Chat & Backup to seal Circle keys"
                                },
                            style = MaterialTheme.typography.labelMedium,
                            color = semantic.encryptionText,
                        )
                    }
                }
                if (!state.mlsEncryptionReady && onOpenEncryptedSetup != null) {
                    Spacer(Modifier.height(8.dp))
                    FilledTonalButton(
                        onClick = onOpenEncryptedSetup,
                        shape = CatbirdCornerShapes.pill,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("Set Up Encrypted Backup")
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Circle Name (${trimmedName.length}/64)") },
                    singleLine = true,
                    shape = CatbirdCornerShapes.lg,
                    modifier = Modifier.fillMaxWidth().testTag("create_circle_name"),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description (optional)") },
                    minLines = 2,
                    maxLines = 4,
                    shape = CatbirdCornerShapes.lg,
                    modifier = Modifier.fillMaxWidth().testTag("create_circle_description"),
                )
            }
            if (selected.isNotEmpty()) {
                item {
                    Text("Selected Members (${selected.size}/150)", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        selected.forEach { member ->
                            AssistChip(
                                onClick = { selected.removeAll { it.did == member.did } },
                                label = { Text("@${member.handle}") },
                                trailingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Remove ${member.handle}",
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        onSearchCandidates(it)
                    },
                    label = { Text("Search people to add") },
                    singleLine = true,
                    shape = CatbirdCornerShapes.lg,
                    modifier = Modifier.fillMaxWidth().testTag("create_circle_member_search"),
                )
                if (state.searchingCandidates) {
                    Spacer(Modifier.height(8.dp))
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
            items(state.candidateResults, key = { it.did }) { candidate ->
                val isPicked = selected.any { it.did == candidate.did }
                CandidateMemberRow(
                    candidate = candidate,
                    isSelected = isPicked,
                    requireEncrypted = state.mlsEncryptionReady && state.supportsEncryptedPosts,
                    onToggle = {
                        if (isPicked) {
                            selected.removeAll { it.did == candidate.did }
                        } else if (selected.size < 150) {
                            selected.add(candidate)
                        }
                    },
                )
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = CatbirdCornerShapes.pill,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = { onCreate(trimmedName, description.trim().takeIf { it.isNotEmpty() }, selected.toList()) },
                        enabled = valid,
                        shape = CatbirdCornerShapes.pill,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("create_circle_submit"),
                    ) {
                        Text(if (state.busyAction) "Creating…" else "Create Circle")
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CircleManagementSheet(
    circle: CircleInfo?,
    state: CirclesState,
    onDismiss: () -> Unit,
    onSearchCandidates: (String, Set<String>) -> Unit,
    onInviteMembers: (List<CircleMemberProfile>) -> Unit,
    onRemoveMember: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val pendingInvites = remember { mutableStateListOf<CircleMemberProfile>() }
    val existingDids = remember(state.members) { state.members.map { it.did }.toSet() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = CatbirdCornerShapes.xl,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    text = circle?.name?.let { "Manage \"$it\"" } ?: stringResource(R.string.circle_manage_members),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text =
                        if (circle?.encrypted != false) {
                            "Removing a member rotates the Circle encryption key so new posts remain private."
                        } else {
                            "Manage members who can read and post in this Circle."
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.isCircleOwner) {
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = {
                            query = it
                            onSearchCandidates(it, existingDids)
                        },
                        label = { Text("Invite members by handle or name") },
                        singleLine = true,
                        shape = CatbirdCornerShapes.lg,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                items(state.candidateResults.filterNot { it.did in existingDids }, key = { "cand_${it.did}" }) { candidate ->
                    val picked = pendingInvites.any { it.did == candidate.did }
                    CandidateMemberRow(
                        candidate = candidate,
                        isSelected = picked,
                        requireEncrypted = circle?.encrypted != false,
                        onToggle = {
                            if (picked) pendingInvites.removeAll { it.did == candidate.did } else pendingInvites.add(candidate)
                        },
                    )
                }
                if (pendingInvites.isNotEmpty()) {
                    item {
                        Button(
                            onClick = {
                                val snapshot = pendingInvites.toList()
                                pendingInvites.clear()
                                query = ""
                                onInviteMembers(snapshot)
                            },
                            enabled = !state.busyAction,
                            shape = CatbirdCornerShapes.pill,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Text("  Wrap Key & Invite (${pendingInvites.size})")
                        }
                    }
                }
            }
            item {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Text("Current Members (${state.members.size})", style = MaterialTheme.typography.titleSmall)
            }
            items(state.members, key = { "mem_${it.did}" }) { member ->
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AvatarImage(avatarUrl = member.avatarUrl, displayName = member.displayName ?: member.handle, size = 40.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = member.displayName?.takeIf { it.isNotBlank() } ?: "@${member.handle}",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = if (member.isOwner) "@${member.handle} · Owner" else "@${member.handle}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (state.isCircleOwner && !member.isOwner) {
                        IconButton(
                            onClick = { onRemoveMember(member.did) },
                            enabled = !state.busyAction,
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                Icons.Default.PersonRemove,
                                contentDescription = "Remove ${member.handle}",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun CandidateMemberRow(
    candidate: CircleMemberProfile,
    isSelected: Boolean,
    requireEncrypted: Boolean,
    onToggle: () -> Unit,
) {
    val semantic = LocalCatbirdSemanticColors.current
    val enabled = !requireEncrypted || candidate.isEncryptedEligible
    Card(
        onClick = { if (enabled) onToggle() },
        enabled = enabled,
        shape = CatbirdCornerShapes.lg,
        colors =
            CardDefaults.cardColors(
                containerColor =
                    if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
            ),
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AvatarImage(avatarUrl = candidate.avatarUrl, displayName = candidate.displayName ?: candidate.handle, size = 40.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = candidate.displayName?.takeIf { it.isNotBlank() } ?: "@${candidate.handle}",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "@${candidate.handle}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (candidate.eligibilityNote != null) {
                    Text(candidate.eligibilityNote, style = MaterialTheme.typography.labelSmall, color = semantic.warning)
                } else {
                    Text("Encrypted keys verified", style = MaterialTheme.typography.labelSmall, color = semantic.encryptionText)
                }
            }
            Icon(
                imageVector =
                    when {
                        !enabled -> Icons.Default.Warning
                        isSelected -> Icons.Default.CheckCircle
                        else -> Icons.Default.Add
                    },
                contentDescription = null,
                tint = if (!enabled) semantic.warning else MaterialTheme.colorScheme.primary,
            )
        }
    }
}
