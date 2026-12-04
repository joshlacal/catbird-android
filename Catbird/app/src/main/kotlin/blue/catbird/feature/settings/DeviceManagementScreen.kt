package blue.catbird.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.mls.OwnDeviceLifecycleState
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.adaptive.adaptiveDialogWidth

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceManagementScreen(
    onBack: () -> Unit,
    viewModel: DeviceManagementViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var removalTarget by remember { mutableStateOf<DeviceManagementDevice?>(null) }

    LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Devices", style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = viewModel::refresh,
                        enabled = !state.isLoading,
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh devices")
                    }
                },
            )
        },
    ) { padding ->
        when {
            state.isLoading && state.devices.isEmpty() -> {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            state.devices.isEmpty() -> {
                EmptyDeviceState(
                    error = state.error,
                    onRetry = viewModel::refresh,
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
            else -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                ) {
                    state.error?.let { error ->
                        item {
                            ErrorRow(
                                error = error,
                                onDismiss = viewModel::clearError,
                            )
                        }
                    }
                    items(state.devices, key = { it.deviceId }) { device ->
                        DeviceRow(
                            device = device,
                            isApproving = state.approvingDeviceId == device.deviceId,
                            isRemoving = state.removingDeviceId == device.deviceId,
                            onApprove = {
                                if (device.canApprove) {
                                    viewModel.approveDevice(device.deviceId)
                                }
                            },
                            onRemove = {
                                if (device.canRevoke) {
                                    removalTarget = device
                                }
                            },
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    }
                }
            }
        }
    }

    removalTarget?.let { device ->
        AlertDialog(
            onDismissRequest = { removalTarget = null },
            modifier = Modifier.adaptiveDialogWidth(),
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            icon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
            title = { Text("Remove ${device.deviceName}?", fontWeight = FontWeight.Bold) },
            text = {
                Text("This device will lose access to encrypted conversations until it is registered and paired again.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        removalTarget = null
                        viewModel.removeDevice(device.deviceId)
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { removalTarget = null },
                    shape = CircleShape,
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    state.pendingRecoveryNotice?.let { notice ->
        AlertDialog(
            onDismissRequest = {},
            modifier = Modifier
                .adaptiveDialogWidth()
                .testTag("device_revocation_recovery_dialog"),
            shape = RoundedCornerShape(28.dp),
            title = { Text("Save Replacement Recovery Material", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        when {
                            notice.canAcknowledge ->
                                "The device was revoked. Your previous recovery code no longer works. Save this replacement."
                            notice.replacementRecoveryCode != null ->
                                "The replacement code was not durably saved. Generate a fresh code before acknowledging."
                            else ->
                                "The one-time replacement was not retained. Generate and save a fresh recovery code before acknowledging."
                        },
                    )
                    notice.replacementRecoveryCode?.let { code ->
                        SelectionContainer {
                            Text(
                                code,
                                modifier = Modifier.testTag("device_revocation_recovery_code"),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                    if (notice.rekeyedPasskeyCount > 0) {
                        Text(
                            "${notice.rekeyedPasskeyCount} virtual passkey recovery registration(s) were rotated. This count is advisory; review current recovery methods before registering another passkey.",
                        )
                    }
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(
                    onClick = if (notice.canAcknowledge) {
                        { viewModel.acknowledgeRecoveryNotice(notice) }
                    } else {
                        viewModel::generateReplacementRecoveryCode
                    },
                    enabled = !state.isAcknowledgingRecovery && !state.isGeneratingRecoveryCode,
                    modifier = Modifier.testTag(
                        if (notice.canAcknowledge) {
                            "device_revocation_acknowledge"
                        } else {
                            "device_revocation_generate_replacement"
                        },
                    ),
                    shape = CircleShape,
                ) {
                    Text(
                        when {
                            state.isGeneratingRecoveryCode -> "Generating…"
                            state.isAcknowledgingRecovery -> "Saving…"
                            notice.canAcknowledge -> "I Saved This Code"
                            else -> "Generate Replacement Code"
                        },
                    )
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceRow(
    device: DeviceManagementDevice,
    isApproving: Boolean,
    isRemoving: Boolean,
    onApprove: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Outlined.Devices,
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = if (device.isCurrentDevice) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = device.deviceName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (device.isCurrentDevice) {
                    DeviceBadgePill(
                        label = "This Device",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        testTag = "this_device_badge_${device.deviceId}",
                    )
                }
                val (statusLabel, statusContainer, statusContent) = when (device.status) {
                    OwnDeviceLifecycleState.ACTIVE -> Triple(
                        "Active",
                        MaterialTheme.colorScheme.secondaryContainer,
                        MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    OwnDeviceLifecycleState.DORMANT -> Triple(
                        "Dormant",
                        MaterialTheme.colorScheme.surfaceContainerHighest,
                        MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OwnDeviceLifecycleState.PENDING_APPROVAL -> Triple(
                        "Pending Approval",
                        MaterialTheme.colorScheme.tertiaryContainer,
                        MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    OwnDeviceLifecycleState.UNKNOWN -> Triple(
                        "Status unavailable",
                        MaterialTheme.colorScheme.surfaceContainerHighest,
                        MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OwnDeviceLifecycleState.REVOKED -> Triple(
                        "Revoked",
                        MaterialTheme.colorScheme.errorContainer,
                        MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
                DeviceBadgePill(
                    label = statusLabel,
                    containerColor = statusContainer,
                    contentColor = statusContent,
                )
            }
            Text(
                text = device.mlsDid.ifBlank { device.deviceId },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val activitySubtitle = when {
                !device.dormantAt.isNullOrBlank() && device.status == OwnDeviceLifecycleState.DORMANT ->
                    "Dormant since ${device.dormantAt}"
                !device.lastActiveAt.isNullOrBlank() ->
                    "Last active ${device.lastActiveAt}"
                !device.registeredAt.isNullOrBlank() ->
                    "Registered ${device.registeredAt}"
                else -> null
            }
            if (activitySubtitle != null) {
                Text(
                    text = activitySubtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (device.canApprove) {
            TextButton(
                onClick = onApprove,
                enabled = !isApproving && !isRemoving,
                shape = CircleShape,
                modifier = Modifier.testTag("approve_device_${device.deviceId}"),
            ) {
                if (isApproving) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text("Approve")
                }
            }
        }
        if (device.canRevoke) {
            IconButton(
                onClick = onRemove,
                enabled = !isRemoving,
            ) {
                if (isRemoving) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Outlined.Delete, contentDescription = "Remove device")
                }
            }
        }
    }
}

@Composable
private fun DeviceBadgePill(
    label: String,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    testTag: String? = null,
) {
    Surface(
        color = containerColor,
        shape = CircleShape,
        modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun EmptyDeviceState(
    error: String?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Devices,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
            )
            Text(
                text = error ?: "No registered devices",
                style = MaterialTheme.typography.bodyMedium,
                color = if (error == null) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
            TextButton(onClick = onRetry, shape = CircleShape) {
                Text("Refresh")
            }
        }
    }
}

@Composable
private fun ErrorRow(
    error: String,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = error,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        TextButton(onClick = onDismiss, shape = CircleShape) {
            Text("Dismiss")
        }
    }
}
