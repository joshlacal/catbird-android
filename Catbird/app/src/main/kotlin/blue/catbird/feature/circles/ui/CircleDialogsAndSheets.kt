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
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.feature.circles.data.CircleAvailability
import blue.catbird.feature.circles.data.CircleInfo
import blue.catbird.feature.circles.data.CircleMemberProfile
import blue.catbird.theme.CatbirdCornerShapes
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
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
                            isRemoved -> stringResource(R.string.misc_circle_access_removed)
                            isReauth -> stringResource(R.string.misc_re_authorize_private_circles)
                            else -> stringResource(R.string.misc_private_end_to_end_encrypted_circles)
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
                            stringResource(R.string.misc_circles_let_you_share_encrypted_posts)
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
    onCreate: (String, String?, List<CircleMemberProfile>, Boolean) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var confirmUnencrypted by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<CircleMemberProfile>() }
    val semantic = LocalCatbirdSemanticColors.current
    val trimmedName = name.trim()
    // M19: compute ONE explicit encryption decision before creation and show it clearly.
    val willEncrypt = state.mlsEncryptionReady && state.supportsEncryptedPosts
    val valid = trimmedName.length in 1..64 && description.trim().length <= 240 && !state.busyAction

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = CatbirdCornerShapes.xl,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                CreateCircleHeader(
                    willEncrypt = willEncrypt,
                    supportsEncryptedPosts = state.supportsEncryptedPosts,
                    mlsReady = state.mlsEncryptionReady,
                    onOpenEncryptedSetup = onOpenEncryptedSetup,
                )
            }
            item {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.misc_circle_name_64, trimmedName.length)) },
                    singleLine = true,
                    shape = CatbirdCornerShapes.lg,
                    modifier = Modifier.fillMaxWidth().testTag("create_circle_name"),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.misc_description_optional)) },
                    minLines = 2,
                    maxLines = 4,
                    shape = CatbirdCornerShapes.lg,
                    modifier = Modifier.fillMaxWidth().testTag("create_circle_description"),
                )
            }
            if (selected.isNotEmpty()) {
                item {
                    Text(stringResource(R.string.misc_selected_members_150, selected.size), style = MaterialTheme.typography.labelLarge)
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
                    label = { Text(stringResource(R.string.misc_search_people_to_add)) },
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
                    requireEncrypted = willEncrypt,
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
                        Text(stringResource(R.string.common_cancel))
                    }
                    Button(
                        onClick = {
                            if (willEncrypt) {
                                onCreate(
                                    trimmedName,
                                    description.trim().takeIf { it.isNotEmpty() },
                                    selected.toList(),
                                    true,
                                )
                            } else {
                                confirmUnencrypted = true
                            }
                        },
                        enabled = valid,
                        shape = CatbirdCornerShapes.pill,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("create_circle_submit"),
                    ) {
                        Text(if (state.busyAction) stringResource(R.string.misc_creating) else stringResource(R.string.misc_create_circle))
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (confirmUnencrypted) {
        UnencryptedCircleConfirmDialog(
            onDismiss = { confirmUnencrypted = false },
            onConfirm = {
                confirmUnencrypted = false
                onCreate(
                    trimmedName,
                    description.trim().takeIf { it.isNotEmpty() },
                    selected.toList(),
                    false,
                )
            },
        )
    }
}

@Composable
private fun CreateCircleHeader(
    willEncrypt: Boolean,
    supportsEncryptedPosts: Boolean,
    mlsReady: Boolean,
    onOpenEncryptedSetup: (() -> Unit)?,
) {
    val semantic = LocalCatbirdSemanticColors.current
    Text(
        if (willEncrypt) stringResource(R.string.misc_new_private_circle) else stringResource(R.string.misc_new_unencrypted_circle),
        style = MaterialTheme.typography.headlineSmall,
    )
    Spacer(Modifier.height(4.dp))
    Surface(
        color = (if (willEncrypt) semantic.encryptionShield else semantic.warning).copy(alpha = 0.14f),
        shape = CatbirdCornerShapes.pill,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = if (willEncrypt) Icons.Default.Lock else Icons.Default.Warning,
                contentDescription = null,
                tint = if (willEncrypt) semantic.encryptionShield else semantic.warning,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text =
                    when {
                        willEncrypt -> stringResource(R.string.misc_end_to_end_encrypted_circle)
                        !supportsEncryptedPosts -> stringResource(R.string.misc_unencrypted_circle_encryption_unavailable_on_this)
                        else -> stringResource(R.string.misc_unencrypted_circle_enable_encrypted_chat_backup)
                    },
                style = MaterialTheme.typography.labelMedium,
                color = if (willEncrypt) semantic.encryptionText else semantic.warning,
            )
        }
    }
    if (!mlsReady && onOpenEncryptedSetup != null) {
        Spacer(Modifier.height(8.dp))
        FilledTonalButton(
            onClick = onOpenEncryptedSetup,
            shape = CatbirdCornerShapes.pill,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.misc_set_up_encrypted_backup))
        }
    }
}

@Composable
private fun UnencryptedCircleConfirmDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val semantic = LocalCatbirdSemanticColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.circle_unencrypted_confirm_title)) },
        text = { Text(stringResource(R.string.circle_unencrypted_confirm_body)) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.circle_unencrypted_confirm_action), color = semantic.warning)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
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
    onConfirmRoster: (List<String>) -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    val pendingInvites = remember { mutableStateListOf<CircleMemberProfile>() }
    val existingDids = remember(state.members) { state.members.map { it.did }.toSet() }
    val semantic = LocalCatbirdSemanticColors.current

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = CatbirdCornerShapes.xl,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                CircleManagementHeader(circle = circle)
            }
            if (state.isCircleOwner && circle?.encrypted == true) {
                item {
                    CircleManagementRosterNotice(
                        state = state,
                        onConfirmRoster = onConfirmRoster,
                    )
                }
            }
            if (state.isCircleOwner) {
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = {
                            query = it
                            onSearchCandidates(it, existingDids)
                        },
                        label = { Text(stringResource(R.string.misc_invite_members_by_handle_or_name)) },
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
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.misc_wrap_key_invite, pendingInvites.size))
                        }
                    }
                }
            }
            item {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Text(stringResource(R.string.misc_current_members, state.members.size), style = MaterialTheme.typography.titleSmall)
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
                            text = if (member.isOwner) stringResource(R.string.misc_owner, member.handle) else "@${member.handle}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (member.isUnapprovedOnDevice) {
                            Text(
                                text = stringResource(R.string.circle_roster_unexpected_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = semantic.warning,
                            )
                        }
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
private fun CircleManagementHeader(circle: CircleInfo?) {
    Text(
        text = circle?.name?.let { stringResource(R.string.misc_manage, it) } ?: stringResource(R.string.circle_manage_members),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(
        text =
            if (circle?.encrypted != false) {
                stringResource(R.string.misc_removing_a_member_rotates_the_circle)
            } else {
                stringResource(R.string.misc_manage_members_who_can_read_and)
            },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun CircleManagementRosterNotice(
    state: CirclesState,
    onConfirmRoster: (List<String>) -> Unit,
) {
    val semantic = LocalCatbirdSemanticColors.current
    if (state.rosterNeedsConfirmation) {
        Card(
            shape = CatbirdCornerShapes.lg,
            colors = CardDefaults.cardColors(containerColor = semantic.warning.copy(alpha = 0.12f)),
            modifier = Modifier.fillMaxWidth().testTag("circle_roster_confirm_card"),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.circle_roster_confirm_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.circle_roster_confirm_body), style = MaterialTheme.typography.bodySmall)
                Button(
                    onClick = { onConfirmRoster(state.members.filterNot { it.isOwner }.map { it.did }) },
                    enabled = !state.busyAction,
                    shape = CatbirdCornerShapes.pill,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.circle_roster_confirm_action))
                }
            }
        }
    } else if (state.unexpectedMemberDids.isNotEmpty()) {
        Surface(
            shape = CatbirdCornerShapes.lg,
            color = semantic.warning.copy(alpha = 0.14f),
            modifier = Modifier.fillMaxWidth().testTag("circle_roster_unexpected_banner"),
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = semantic.warning)
                Text(
                    text =
                        pluralStringResource(
                            R.plurals.circle_roster_unexpected_warning,
                            state.unexpectedMemberDids.size,
                            state.unexpectedMemberDids.size,
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.warning,
                )
            }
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
                    Text(
                        stringResource(R.string.misc_encrypted_keys_verified),
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.encryptionText,
                    )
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
