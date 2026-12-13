package blue.catbird.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.mls.EncryptedChatCopy
import blue.catbird.mls.LabyrinthBackupStatus
import blue.catbird.mls.LabyrinthEligibilityCard
import blue.catbird.mls.LabyrinthRecoveryAttentionCard
import blue.catbird.mls.LabyrinthUiFeedback
import blue.catbird.mls.LabyrinthViewModel
import blue.catbird.mls.OwnDeviceLifecycleState
import blue.catbird.mls.PairingPayloadCodec
import blue.catbird.mls.PendingLabyrinthRecoveryNotice
import blue.catbird.mls.SpacesEligibilityStatus
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import java.text.DateFormat
import java.util.Date

enum class EncryptedDevicesHubTab {
    DEVICES,
    PAIR_DEVICE,
    RECOVERY_BACKUP,
}

private enum class PairingRole {
    TRUSTED_DEVICE,
    NEW_DEVICE,
}

/**
 * Unified hub consolidating encrypted device management, role-separated device pairing,
 * message backup, and recovery method administration into a single destination.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EncryptedDevicesAndBackupHub(
    initialTab: EncryptedDevicesHubTab,
    onBack: () -> Unit,
    deviceViewModel: DeviceManagementViewModel,
    labyrinthViewModel: LabyrinthViewModel,
) {
    val context = LocalContext.current
    val deviceState by deviceViewModel.uiState.collectAsStateWithLifecycle()
    val mlsEnabled by labyrinthViewModel.mlsEnabled.collectAsStateWithLifecycle()
    val spacesStatus by labyrinthViewModel.spacesStatus.collectAsStateWithLifecycle()
    val backupStatus by labyrinthViewModel.backupStatus.collectAsStateWithLifecycle()
    val ownDevices by labyrinthViewModel.ownDevices.collectAsStateWithLifecycle()
    val feedback by labyrinthViewModel.feedback.collectAsStateWithLifecycle()
    val labyrinthRecoveryNotice by labyrinthViewModel.pendingRecoveryNotice.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable(initialTab) { mutableStateOf(initialTab) }
    var pairingRole by rememberSaveable { mutableStateOf(PairingRole.TRUSTED_DEVICE) }

    var recoveryCodeInput by rememberSaveable { mutableStateOf("") }
    var otcCodeInput by rememberSaveable { mutableStateOf("") }
    var trustedCodeConfirmInput by rememberSaveable { mutableStateOf("") }
    var otcSessionIdInput by rememberSaveable { mutableStateOf("") }
    var pastedPayloadStatus by remember { mutableStateOf<String?>(null) }
    var showManualSessionFallback by rememberSaveable { mutableStateOf(false) }
    var verifyConvoIdInput by rememberSaveable { mutableStateOf("") }
    var showAdvancedDiagnostics by rememberSaveable { mutableStateOf(false) }

    var deviceRemovalTarget by remember { mutableStateOf<DeviceManagementDevice?>(null) }
    var recoveryRemovalTarget by remember { mutableStateOf<DeviceManagementRecoveryMethod?>(null) }

    LaunchedEffect(mlsEnabled) {
        if (mlsEnabled) {
            labyrinthViewModel.refreshDevices()
            deviceViewModel.refresh()
        }
    }

    val activeRecoveryNotice = deviceState.pendingRecoveryNotice ?: labyrinthRecoveryNotice
    val currentPendingApproval =
        deviceState.devices.any {
            it.isCurrentDevice && it.status == OwnDeviceLifecycleState.PENDING_APPROVAL
        } ||
            ownDevices.any {
                it.isCurrentDevice && it.status == OwnDeviceLifecycleState.PENDING_APPROVAL
            }
    val cardShape = RoundedCornerShape(24.dp)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Encrypted Devices & Backup",
                        style = expressiveTopAppBarTitleStyle(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            deviceViewModel.refresh()
                            labyrinthViewModel.refreshDevices()
                        },
                        enabled = !deviceState.isLoading,
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh devices and backup")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Three-tab hub selector
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = selectedTab == EncryptedDevicesHubTab.DEVICES,
                    onClick = { selectedTab = EncryptedDevicesHubTab.DEVICES },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3),
                    modifier = Modifier.testTag("hub_tab_devices"),
                ) {
                    Text("Devices", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                SegmentedButton(
                    selected = selectedTab == EncryptedDevicesHubTab.PAIR_DEVICE,
                    onClick = { selectedTab = EncryptedDevicesHubTab.PAIR_DEVICE },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
                    modifier = Modifier.testTag("hub_tab_pair"),
                ) {
                    Text("Pair Device", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                SegmentedButton(
                    selected = selectedTab == EncryptedDevicesHubTab.RECOVERY_BACKUP,
                    onClick = { selectedTab = EncryptedDevicesHubTab.RECOVERY_BACKUP },
                    shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
                    modifier = Modifier.testTag("hub_tab_recovery"),
                ) {
                    Text("Recovery", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            if (currentPendingApproval) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape,
                    colors =
                        CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        ),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            "This Device Is Waiting for Approval",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        Text(
                            "Switch to Pair Device to enter a 6-digit code from a trusted device, or restore with your passkey or recovery code.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }
            }

            // Synchronized recovery attention callout across all three tabs
            LabyrinthRecoveryAttentionCard(
                status = backupStatus,
                notice = activeRecoveryNotice,
                onGenerateReplacement = labyrinthViewModel::generateRecoveryCode,
                onAcknowledge = labyrinthViewModel::acknowledgeRecoveryNotice,
                canGenerateReplacement = mlsEnabled && spacesStatus.eligible,
            )

            feedback.statusBanner?.let { msg ->
                Card(
                    shape = cardShape,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = msg,
                        modifier = Modifier.padding(14.dp),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            (feedback.errorMessage ?: deviceState.error)?.let { err ->
                Card(
                    shape = cardShape,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = err,
                            modifier = Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (deviceState.error != null) {
                            TextButton(onClick = deviceViewModel::clearError, shape = CircleShape) {
                                Text("Dismiss")
                            }
                        }
                    }
                }
            }

            when (selectedTab) {
                EncryptedDevicesHubTab.DEVICES -> {
                    DevicesTabContent(
                        deviceState = deviceState,
                        mlsEnabled = mlsEnabled,
                        cardShape = cardShape,
                        onPairNewDevice = { selectedTab = EncryptedDevicesHubTab.PAIR_DEVICE },
                        onOpenBackupSettings = { selectedTab = EncryptedDevicesHubTab.RECOVERY_BACKUP },
                        onRefresh = deviceViewModel::refresh,
                        onApproveDevice = deviceViewModel::approveDevice,
                        onRequestRemoveDevice = { deviceRemovalTarget = it },
                    )
                }

                EncryptedDevicesHubTab.PAIR_DEVICE -> {
                    PairDeviceTabContent(
                        context = context,
                        role = pairingRole,
                        onRoleChange = { pairingRole = it },
                        mlsEnabled = mlsEnabled,
                        spacesEligible = spacesStatus.eligible,
                        feedback = feedback,
                        otcCodeInput = otcCodeInput,
                        onOtcCodeChange = { otcCodeInput = it },
                        trustedCodeConfirmInput = trustedCodeConfirmInput,
                        onTrustedCodeConfirmChange = { trustedCodeConfirmInput = it },
                        otcSessionIdInput = otcSessionIdInput,
                        onOtcSessionIdChange = {
                            otcSessionIdInput = it
                            pastedPayloadStatus = null
                        },
                        pastedPayloadStatus = pastedPayloadStatus,
                        onPastePayload = {
                            val clipText = readClipboardText(context)
                            val parsed = PairingPayloadCodec.decode(clipText)
                            if (parsed != null) {
                                otcSessionIdInput = parsed.sessionIdHex
                                if (!parsed.code.isNullOrBlank()) {
                                    trustedCodeConfirmInput = parsed.code
                                }
                                pastedPayloadStatus = "Pairing request pasted and ready to approve."
                            } else {
                                pastedPayloadStatus = "No valid pairing request found on clipboard."
                            }
                        },
                        showManualSessionFallback = showManualSessionFallback,
                        onToggleManualSessionFallback = { showManualSessionFallback = !showManualSessionFallback },
                        cardShape = cardShape,
                        onStartOffer = labyrinthViewModel::startOtcOffer,
                        onStartLiveSession = { labyrinthViewModel.startLiveOtcSession(otcCodeInput) },
                        onRespondLiveSession = {
                            labyrinthViewModel.respondLiveOtcSession(
                                sessionIdHex = otcSessionIdInput,
                                code =
                                    trustedCodeConfirmInput.takeIf { it.isNotBlank() }
                                        ?: otcCodeInput.takeIf { it.isNotBlank() },
                                onApproved = { deviceViewModel.refresh() },
                            )
                        },
                        onCompletePairing = {
                            labyrinthViewModel.completeOtcPairing(
                                code = otcCodeInput,
                                onPaired = { deviceViewModel.refresh() },
                            )
                        },
                    )
                }

                EncryptedDevicesHubTab.RECOVERY_BACKUP -> {
                    RecoveryAndBackupTabContent(
                        context = context,
                        mlsEnabled = mlsEnabled,
                        spacesStatus = spacesStatus,
                        backupStatus = backupStatus,
                        feedback = feedback,
                        deviceState = deviceState,
                        activeRecoveryNotice = activeRecoveryNotice,
                        recoveryCodeInput = recoveryCodeInput,
                        onRecoveryCodeChange = { recoveryCodeInput = it },
                        verifyConvoIdInput = verifyConvoIdInput,
                        onVerifyConvoIdChange = { verifyConvoIdInput = it },
                        showAdvancedDiagnostics = showAdvancedDiagnostics,
                        onToggleAdvancedDiagnostics = { showAdvancedDiagnostics = !showAdvancedDiagnostics },
                        cardShape = cardShape,
                        onSetMlsOptIn = labyrinthViewModel::setMlsOptIn,
                        onRefreshEligibility = labyrinthViewModel::refreshEligibility,
                        onGrantPermissions = { labyrinthViewModel.requestPermissionsUpgrade(context) },
                        onEnableBackup = labyrinthViewModel::enableBackup,
                        onEnrollPasskey = { labyrinthViewModel.enrollPasskeyPrf(context) },
                        onRestorePasskey = { labyrinthViewModel.restoreFromPasskeyPrf(context) },
                        onGenerateRecoveryCode = labyrinthViewModel::generateRecoveryCode,
                        onRestoreRecoveryCode = { labyrinthViewModel.restoreFromRecoveryCode(recoveryCodeInput) },
                        onRequestRemoveRecoveryMethod = { recoveryRemovalTarget = it },
                        onVerifyAndReindex = { labyrinthViewModel.verifyAndReindexConversation(verifyConvoIdInput) },
                    )
                }
            }
        }
    }

    // Confirmation dialog for device revocation (sole revocation flow across the app)
    deviceRemovalTarget?.let { device ->
        AlertDialog(
            onDismissRequest = { deviceRemovalTarget = null },
            modifier =
                Modifier
                    .adaptiveDialogWidth()
                    .testTag("confirm_remove_device_dialog"),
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
                        deviceRemovalTarget = null
                        deviceViewModel.removeDevice(device.deviceId)
                    },
                    shape = CircleShape,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    modifier = Modifier.testTag("confirm_remove_device_button"),
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { deviceRemovalTarget = null },
                    shape = CircleShape,
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    // Confirmation dialog for recovery method removal
    recoveryRemovalTarget?.let { method ->
        val label = EncryptedChatCopy.recoveryMethodLabel(method.mechanism)
        AlertDialog(
            onDismissRequest = { recoveryRemovalTarget = null },
            modifier =
                Modifier
                    .adaptiveDialogWidth()
                    .testTag("confirm_remove_recovery_dialog"),
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            icon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
            title = { Text("Remove $label?", fontWeight = FontWeight.Bold) },
            text = {
                Text("You won't be able to use this $label to restore encrypted message history anymore.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        recoveryRemovalTarget = null
                        deviceViewModel.removeRecoveryMethod(method.vdeviceIdHex)
                    },
                    shape = CircleShape,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    modifier = Modifier.testTag("confirm_remove_recovery_button"),
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { recoveryRemovalTarget = null },
                    shape = CircleShape,
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    // Mandatory replacement recovery modal when triggered by revocation/rotation
    deviceState.pendingRecoveryNotice?.let { notice ->
        AlertDialog(
            onDismissRequest = {},
            modifier =
                Modifier
                    .adaptiveDialogWidth()
                    .testTag("device_revocation_recovery_dialog"),
            shape = RoundedCornerShape(28.dp),
            title = { Text("Save Replacement Recovery Code", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        when {
                            notice.canAcknowledge ->
                                "The device was removed. Your previous recovery code no longer works. Save this replacement."
                            notice.replacementRecoveryCode != null ->
                                "The replacement code was not saved safely. Generate a fresh code before continuing."
                            else ->
                                "The one-time replacement code was not retained. Generate and save a fresh recovery code before continuing."
                        },
                    )
                    notice.replacementRecoveryCode?.let { code ->
                        SelectionContainer {
                            Text(
                                code,
                                modifier = Modifier.testTag("device_revocation_recovery_code"),
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                    if (notice.rekeyedPasskeyCount > 0) {
                        Text(
                            "${notice.rekeyedPasskeyCount} passkey backup(s) were rotated. Review your current recovery methods in the Recovery tab before adding another passkey.",
                        )
                    }
                    deviceState.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(
                    onClick =
                        if (notice.canAcknowledge) {
                            { deviceViewModel.acknowledgeRecoveryNotice(notice) }
                        } else {
                            deviceViewModel::generateReplacementRecoveryCode
                        },
                    enabled = !deviceState.isAcknowledgingRecovery && !deviceState.isGeneratingRecoveryCode,
                    modifier =
                        Modifier.testTag(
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
                            deviceState.isGeneratingRecoveryCode -> "Generating…"
                            deviceState.isAcknowledgingRecovery -> "Saving…"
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
private fun DevicesTabContent(
    deviceState: DeviceManagementUiState,
    mlsEnabled: Boolean,
    cardShape: RoundedCornerShape,
    onPairNewDevice: () -> Unit,
    onOpenBackupSettings: () -> Unit,
    onRefresh: () -> Unit,
    onApproveDevice: (String) -> Unit,
    onRequestRemoveDevice: (DeviceManagementDevice) -> Unit,
) {
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("registered_devices_card"),
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Registered Devices", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Devices approved to read and send your encrypted chats.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            when {
                deviceState.isLoading && deviceState.devices.isEmpty() -> {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
                deviceState.devices.isEmpty() -> {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Devices,
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        )
                        Text(
                            text =
                                if (!mlsEnabled) {
                                    "Turn on Encrypted Chat in the Recovery tab to register devices."
                                } else {
                                    "No registered devices found."
                                },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!mlsEnabled) {
                                Button(onClick = onOpenBackupSettings, shape = CircleShape) {
                                    Text("Open Encrypted Chat Settings")
                                }
                            } else {
                                OutlinedButton(onClick = onRefresh, shape = CircleShape) {
                                    Text("Refresh")
                                }
                            }
                        }
                    }
                }
                else -> {
                    deviceState.devices.forEachIndexed { index, device ->
                        if (index > 0) {
                            HorizontalDivider()
                        }
                        HubDeviceRow(
                            device = device,
                            isApproving = deviceState.approvingDeviceId == device.deviceId,
                            isRemoving = deviceState.removingDeviceId == device.deviceId,
                            onApprove = {
                                if (device.canApprove) onApproveDevice(device.deviceId)
                            },
                            onRemove = {
                                if (device.canRevoke) onRequestRemoveDevice(device)
                            },
                        )
                    }
                }
            }

            if (mlsEnabled) {
                HorizontalDivider()
                Button(
                    onClick = onPairNewDevice,
                    shape = CircleShape,
                    modifier = Modifier.testTag("devices_pair_new_button"),
                ) {
                    Text("Pair a New Device")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HubDeviceRow(
    device: DeviceManagementDevice,
    isApproving: Boolean,
    isRemoving: Boolean,
    onApprove: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp)
                .testTag("device_row_${device.deviceId}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Outlined.Devices,
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint =
                if (device.isCurrentDevice) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                    HubBadgePill(
                        label = "This Device",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        testTag = "this_device_badge_${device.deviceId}",
                    )
                }
                val (statusLabel, statusContainer, statusContent) =
                    when (device.status) {
                        OwnDeviceLifecycleState.ACTIVE ->
                            Triple(
                                "Active",
                                MaterialTheme.colorScheme.secondaryContainer,
                                MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        OwnDeviceLifecycleState.DORMANT ->
                            Triple(
                                "Dormant",
                                MaterialTheme.colorScheme.surfaceContainerHighest,
                                MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        OwnDeviceLifecycleState.PENDING_APPROVAL ->
                            Triple(
                                "Pending Approval",
                                MaterialTheme.colorScheme.tertiaryContainer,
                                MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        OwnDeviceLifecycleState.UNKNOWN ->
                            Triple(
                                "Status unavailable",
                                MaterialTheme.colorScheme.surfaceContainerHighest,
                                MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        OwnDeviceLifecycleState.REVOKED ->
                            Triple(
                                "Revoked",
                                MaterialTheme.colorScheme.errorContainer,
                                MaterialTheme.colorScheme.onErrorContainer,
                            )
                    }
                HubBadgePill(
                    label = statusLabel,
                    containerColor = statusContainer,
                    contentColor = statusContent,
                )
            }
            val activitySubtitle =
                when {
                    !device.dormantAt.isNullOrBlank() && device.status == OwnDeviceLifecycleState.DORMANT ->
                        "Inactive since ${device.dormantAt}"
                    !device.lastActiveAt.isNullOrBlank() ->
                        "Last active ${device.lastActiveAt}"
                    !device.registeredAt.isNullOrBlank() ->
                        "Added ${device.registeredAt}"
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
                enabled = !isRemoving && !isApproving,
                modifier = Modifier.testTag("remove_device_${device.deviceId}"),
            ) {
                if (isRemoving) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Outlined.Delete, contentDescription = "Remove ${device.deviceName}")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PairDeviceTabContent(
    context: Context,
    role: PairingRole,
    onRoleChange: (PairingRole) -> Unit,
    mlsEnabled: Boolean,
    spacesEligible: Boolean,
    feedback: LabyrinthUiFeedback,
    otcCodeInput: String,
    onOtcCodeChange: (String) -> Unit,
    trustedCodeConfirmInput: String,
    onTrustedCodeConfirmChange: (String) -> Unit,
    otcSessionIdInput: String,
    onOtcSessionIdChange: (String) -> Unit,
    pastedPayloadStatus: String?,
    onPastePayload: () -> Unit,
    showManualSessionFallback: Boolean,
    onToggleManualSessionFallback: () -> Unit,
    cardShape: RoundedCornerShape,
    onStartOffer: () -> Unit,
    onStartLiveSession: () -> Unit,
    onRespondLiveSession: () -> Unit,
    onCompletePairing: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Which device is this?", style = MaterialTheme.typography.titleMedium)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = role == PairingRole.TRUSTED_DEVICE,
                    onClick = { onRoleChange(PairingRole.TRUSTED_DEVICE) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    modifier = Modifier.testTag("pair_role_trusted"),
                ) {
                    Text("Trusted Device", maxLines = 1)
                }
                SegmentedButton(
                    selected = role == PairingRole.NEW_DEVICE,
                    onClick = { onRoleChange(PairingRole.NEW_DEVICE) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    modifier = Modifier.testTag("pair_role_new"),
                ) {
                    Text("New Device", maxLines = 1)
                }
            }

            if (role == PairingRole.TRUSTED_DEVICE) {
                Text(
                    "Step 1: Show a 6-digit pairing code and enter it on your new device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onStartOffer,
                    enabled = mlsEnabled && spacesEligible && !feedback.isStartingOffer,
                    shape = CircleShape,
                    modifier = Modifier.testTag("start_otc_offer_button"),
                ) {
                    if (feedback.isStartingOffer) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text("Show 6-Digit Pairing Code")
                }
                feedback.otcFormattedOffer?.let { formatted ->
                    SelectionContainer {
                        Text(
                            text = formatted,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.testTag("otc_formatted_offer"),
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { copyTextToClipboard(context, "Pairing Code", formatted) },
                            shape = CircleShape,
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copy Code")
                        }
                        OutlinedButton(
                            onClick = { shareText(context, "Catbird pairing code: $formatted", "Share pairing code") },
                            shape = CircleShape,
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Share Code")
                        }
                    }
                }

                HorizontalDivider()

                Text(
                    "Step 2: Paste the pairing request sent from your new device and approve it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onPastePayload,
                        enabled = mlsEnabled && spacesEligible && !feedback.isRespondingOtc,
                        shape = CircleShape,
                        modifier = Modifier.testTag("paste_pairing_payload_button"),
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Paste Pairing Request")
                    }
                    Button(
                        onClick = onRespondLiveSession,
                        enabled = mlsEnabled && spacesEligible && otcSessionIdInput.isNotBlank() && !feedback.isRespondingOtc,
                        shape = CircleShape,
                        modifier = Modifier.testTag("respond_live_otc_button"),
                    ) {
                        if (feedback.isRespondingOtc) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text("Approve Pairing Session")
                    }
                }
                pastedPayloadStatus?.let { status ->
                    Text(
                        text = status,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                // Manual fallback hidden by default behind expandable toggle
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button, onClick = onToggleManualSessionFallback)
                            .padding(vertical = 4.dp)
                            .testTag("manual_session_id_toggle"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Enter pairing code or ID manually",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(
                        imageVector = if (showManualSessionFallback) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (showManualSessionFallback) "Hide manual entry" else "Show manual entry",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }

                if (showManualSessionFallback) {
                    OutlinedTextField(
                        value = otcSessionIdInput,
                        onValueChange = onOtcSessionIdChange,
                        label = { Text("New Device Request ID") },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag("otc_session_id_input"),
                        shape = RoundedCornerShape(16.dp),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = trustedCodeConfirmInput,
                        onValueChange = onTrustedCodeConfirmChange,
                        label = { Text("6-Digit Code (optional)") },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag("trusted_otc_code_input"),
                        shape = RoundedCornerShape(16.dp),
                        singleLine = true,
                    )
                }
            } else {
                Text(
                    "Step 1: Enter the 6-digit pairing code shown on your trusted device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = otcCodeInput,
                    onValueChange = onOtcCodeChange,
                    label = { Text("Enter 6-Digit Pairing Code") },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .testTag("otc_code_input"),
                    shape = RoundedCornerShape(16.dp),
                    singleLine = true,
                )
                Button(
                    onClick = onStartLiveSession,
                    enabled = mlsEnabled && otcCodeInput.isNotBlank() && !feedback.isStartingLiveSession,
                    shape = CircleShape,
                    modifier = Modifier.testTag("start_live_otc_button"),
                ) {
                    if (feedback.isStartingLiveSession) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text("Start Pairing Session")
                }

                feedback.liveOtcSessionId?.let { sessionId ->
                    val payload =
                        remember(sessionId, otcCodeInput) {
                            PairingPayloadCodec.encode(sessionId, otcCodeInput)
                        }
                    HorizontalDivider()
                    Text(
                        "Step 2: Send this pairing request to your trusted device so it can approve access.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { shareText(context, payload, "Share pairing request") },
                            shape = CircleShape,
                            modifier = Modifier.testTag("share_pairing_payload_button"),
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Share Pairing Request")
                        }
                        OutlinedButton(
                            onClick = { copyTextToClipboard(context, "Pairing Request", payload) },
                            shape = CircleShape,
                            modifier = Modifier.testTag("copy_pairing_payload_button"),
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copy Request")
                        }
                    }
                    SelectionContainer {
                        Text(
                            text = sessionId,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("live_otc_session_id"),
                        )
                    }
                }

                HorizontalDivider()

                Text(
                    "Step 3: After approving on your trusted device, finish linking here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onCompletePairing,
                    enabled =
                        mlsEnabled &&
                            otcCodeInput.isNotBlank() &&
                            !feedback.liveOtcSessionId.isNullOrBlank() &&
                            !feedback.isCompletingOtc,
                    shape = CircleShape,
                    modifier = Modifier.testTag("complete_live_otc_button"),
                ) {
                    if (feedback.isCompletingOtc) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text("Complete Pairing")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecoveryAndBackupTabContent(
    context: Context,
    mlsEnabled: Boolean,
    spacesStatus: SpacesEligibilityStatus,
    backupStatus: LabyrinthBackupStatus,
    feedback: LabyrinthUiFeedback,
    deviceState: DeviceManagementUiState,
    activeRecoveryNotice: PendingLabyrinthRecoveryNotice?,
    recoveryCodeInput: String,
    onRecoveryCodeChange: (String) -> Unit,
    verifyConvoIdInput: String,
    onVerifyConvoIdChange: (String) -> Unit,
    showAdvancedDiagnostics: Boolean,
    onToggleAdvancedDiagnostics: () -> Unit,
    cardShape: RoundedCornerShape,
    onSetMlsOptIn: (Boolean) -> Unit,
    onRefreshEligibility: () -> Unit,
    onEnableBackup: () -> Unit,
    onEnrollPasskey: () -> Unit,
    onRestorePasskey: () -> Unit,
    onGenerateRecoveryCode: () -> Unit,
    onRestoreRecoveryCode: () -> Unit,
    onRequestRemoveRecoveryMethod: (DeviceManagementRecoveryMethod) -> Unit,
    onVerifyAndReindex: () -> Unit,
    onGrantPermissions: (() -> Unit)? = null,
) {
    // Opt-in toggle
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Encrypted Chat", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Off by default. Standard Bluesky DMs always remain active.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(
                checked = mlsEnabled,
                onCheckedChange = onSetMlsOptIn,
            )
        }
    }

    LabyrinthEligibilityCard(
        status = spacesStatus,
        mlsEnabled = mlsEnabled,
        onRetry = onRefreshEligibility,
        onGrantPermissions = onGrantPermissions,
    )

    // Unified Message Backup card
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("message_backup_card"),
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Message Backup", style = MaterialTheme.typography.titleMedium)
            Column(
                modifier = Modifier.testTag("labyrinth_backup_card"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val backupStatusLabel =
                    when {
                        backupStatus.archiveEstablished -> "Enabled"
                        backupStatus.backupEnabled -> "Awaiting backup setup or recovery"
                        else -> "Off"
                    }
                Text(
                    "Status: $backupStatusLabel · Recovery: ${
                        when {
                            backupStatus.recoveryNeedsAttention -> "Needs replacement code"
                            backupStatus.hasRecoveryCode && backupStatus.hasPasskeyPrf -> "Code and passkey"
                            backupStatus.hasRecoveryCode -> "Recovery code"
                            backupStatus.hasPasskeyPrf -> "Passkey"
                            else -> "Not set up"
                        }
                    }",
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(
                    onClick = onEnableBackup,
                    enabled =
                        mlsEnabled &&
                            spacesStatus.eligible &&
                            !backupStatus.archiveEstablished &&
                            !feedback.isEnablingBackup,
                    shape = CircleShape,
                ) {
                    if (feedback.isEnablingBackup) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(if (backupStatus.archiveEstablished) "Backup Active" else "Enable Message Backup")
                }
            }

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Passkey Backup", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Choose a passkey that syncs across devices to restore encrypted messages automatically.",
                    style = MaterialTheme.typography.bodySmall,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onEnrollPasskey,
                        enabled =
                            mlsEnabled &&
                                spacesStatus.eligible &&
                                !backupStatus.recoveryNeedsAttention &&
                                !feedback.isPasskeyBusy,
                        shape = CircleShape,
                    ) {
                        if (feedback.isPasskeyBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text("Set Up Passkey Backup")
                    }
                    OutlinedButton(
                        onClick = onRestorePasskey,
                        enabled =
                            mlsEnabled &&
                                !backupStatus.recoveryNeedsAttention &&
                                !feedback.isPasskeyBusy,
                        shape = CircleShape,
                    ) {
                        Text("Restore with Passkey")
                    }
                }
            }

            HorizontalDivider()

            Column(
                modifier = Modifier.testTag("labyrinth_recovery_card"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Recovery Code", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Generate a recovery code to keep offline in case you lose access to your devices.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(
                    onClick = onGenerateRecoveryCode,
                    enabled = mlsEnabled && spacesStatus.eligible && !feedback.isGeneratingRecoveryCode,
                    shape = CircleShape,
                ) {
                    if (feedback.isGeneratingRecoveryCode) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text("Generate Recovery Code")
                }
                activeRecoveryNotice?.replacementRecoveryCode?.let { code ->
                    SelectionContainer {
                        Text(code, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                OutlinedTextField(
                    value = recoveryCodeInput,
                    onValueChange = onRecoveryCodeChange,
                    label = { Text("Enter Recovery Code") },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = onRestoreRecoveryCode,
                    enabled =
                        mlsEnabled &&
                            !backupStatus.recoveryNeedsAttention &&
                            recoveryCodeInput.isNotBlank() &&
                            !feedback.isRestoringRecoveryCode,
                    shape = CircleShape,
                ) {
                    if (feedback.isRestoringRecoveryCode) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text("Restore History from Code")
                }
            }
        }
    }

    // Recovery Methods list (renders DeviceManagementUiState.recoveryMethods with confirmed removal)
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("recovery_methods_card"),
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Saved Recovery Methods", style = MaterialTheme.typography.titleMedium)
            Text(
                "Review active or outdated passkeys and recovery codes registered for this account.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (deviceState.recoveryMethods.isEmpty()) {
                Text(
                    text = "No saved recovery methods yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                deviceState.recoveryMethods.forEachIndexed { index, method ->
                    if (index > 0) {
                        HorizontalDivider()
                    }
                    RecoveryMethodRow(
                        method = method,
                        isRemoving =
                            deviceState.removingRecoveryMethodId.equals(
                                method.vdeviceIdHex,
                                ignoreCase = true,
                            ),
                        onRemove = { onRequestRemoveRecoveryMethod(method) },
                    )
                }
            }
        }
    }

    // Collapsed Advanced & Diagnostics section
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClick = onToggleAdvancedDiagnostics)
                        .testTag("advanced_diagnostics_toggle"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Advanced & Diagnostics", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "History re-indexing and technical backup status.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = if (showAdvancedDiagnostics) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription =
                        if (showAdvancedDiagnostics) {
                            "Collapse Advanced & Diagnostics"
                        } else {
                            "Expand Advanced & Diagnostics"
                        },
                )
            }

            if (showAdvancedDiagnostics) {
                HorizontalDivider()
                Text(
                    text = EncryptedChatCopy.diagnosticSummary(spacesStatus, backupStatus),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("advanced_diagnostics_summary"),
                )
                HorizontalDivider()
                Text("History Verification & Re-Index", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Verify stored encrypted conversation history batches and rebuild the local message index.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = verifyConvoIdInput,
                    onValueChange = onVerifyConvoIdChange,
                    label = { Text("Conversation ID") },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .testTag("verify_reindex_convo_input"),
                    shape = RoundedCornerShape(16.dp),
                    singleLine = true,
                )
                Button(
                    onClick = onVerifyAndReindex,
                    enabled = mlsEnabled && verifyConvoIdInput.isNotBlank() && !feedback.isVerifyingHistory,
                    shape = CircleShape,
                    modifier = Modifier.testTag("verify_reindex_button"),
                ) {
                    if (feedback.isVerifyingHistory) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text("Verify & Re-Index")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecoveryMethodRow(
    method: DeviceManagementRecoveryMethod,
    isRemoving: Boolean,
    onRemove: () -> Unit,
) {
    val dateFormat = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    val createdText =
        remember(method.createdAtMs) {
            if (method.createdAtMs > 0L) dateFormat.format(Date(method.createdAtMs)) else null
        }
    val lastUsedText =
        remember(method.lastUsedAtMs) {
            method.lastUsedAtMs?.takeIf { it > 0L }?.let { dateFormat.format(Date(it)) }
        }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp)
                .testTag("recovery_method_row_${method.vdeviceIdHex}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Default.Key,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = EncryptedChatCopy.recoveryMethodLabel(method.mechanism),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                when {
                    method.revoked ->
                        HubBadgePill(
                            label = "Revoked",
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    method.staleNow ->
                        HubBadgePill(
                            label = "Needs update",
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    else ->
                        HubBadgePill(
                            label = "Active",
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                }
            }
            val metaParts =
                buildList {
                    createdText?.let { add("Added $it") }
                    lastUsedText?.let { add("Last used $it") }
                }
            if (metaParts.isNotEmpty()) {
                Text(
                    text = metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (method.canRemove) {
            IconButton(
                onClick = onRemove,
                enabled = !isRemoving,
                modifier = Modifier.testTag("remove_recovery_method_${method.vdeviceIdHex}"),
            ) {
                if (isRemoving) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = "Remove ${EncryptedChatCopy.recoveryMethodLabel(method.mechanism)}",
                    )
                }
            }
        }
    }
}

@Composable
private fun HubBadgePill(
    label: String,
    containerColor: Color,
    contentColor: Color,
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

private fun copyTextToClipboard(
    context: Context,
    label: String,
    text: String,
) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun readClipboardText(context: Context): String? {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    return manager.primaryClip
        ?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)
        ?.coerceToText(context)
        ?.toString()
}

private fun shareText(
    context: Context,
    text: String,
    chooserTitle: String,
) {
    val intent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
    runCatching {
        context.startActivity(Intent.createChooser(intent, chooserTitle))
    }
}
