package blue.catbird.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.mls.EncryptedChatCopy
import blue.catbird.mls.LabyrinthBackupStatus
import blue.catbird.mls.LabyrinthEligibilityCard
import blue.catbird.mls.LabyrinthRecoveryAttentionCard
import blue.catbird.mls.LabyrinthUiFeedback
import blue.catbird.mls.LabyrinthViewModel
import blue.catbird.mls.OwnDeviceLifecycleState
import blue.catbird.mls.OwnDeviceSecurityAlert
import blue.catbird.mls.OwnDeviceSecurityBanner
import blue.catbird.mls.PairingPayloadCodec
import blue.catbird.mls.PasskeyBundleView
import blue.catbird.mls.PendingLabyrinthRecoveryNotice
import blue.catbird.mls.PendingOtcSessionInfo
import blue.catbird.mls.QrRendezvousCoordinator
import blue.catbird.mls.SpacesEligibilityStatus
import blue.catbird.security.BiometricPromptHelper
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import blue.catbird.util.QrCodeGenerator
import kotlinx.coroutines.launch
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
    showBackButton: Boolean = true,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val deviceState by deviceViewModel.uiState.collectAsStateWithLifecycle()
    val mlsEnabled by labyrinthViewModel.mlsEnabled.collectAsStateWithLifecycle()
    val spacesStatus by labyrinthViewModel.spacesStatus.collectAsStateWithLifecycle()
    val backupStatus by labyrinthViewModel.backupStatus.collectAsStateWithLifecycle()
    val ownDevices by labyrinthViewModel.ownDevices.collectAsStateWithLifecycle()
    val labyrinthSecurityAlerts by labyrinthViewModel.ownDeviceSecurityAlerts.collectAsStateWithLifecycle()
    val labyrinthWitnessAnomaly by labyrinthViewModel.witnessAnomaly.collectAsStateWithLifecycle()
    val compatiblePasskeyBundles by labyrinthViewModel.compatiblePasskeyBundles.collectAsStateWithLifecycle()
    val pendingOtcSessions by labyrinthViewModel.pendingOtcSessions.collectAsStateWithLifecycle()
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
    var showQrScanner by rememberSaveable { mutableStateOf(false) }
    var qrCheckCodeInput by rememberSaveable { mutableStateOf("") }
    var qrApprovalLocalError by remember { mutableStateOf<String?>(null) }
    var verifyConvoIdInput by rememberSaveable { mutableStateOf("") }
    var showAdvancedDiagnostics by rememberSaveable { mutableStateOf(false) }

    var deviceRemovalTarget by remember { mutableStateOf<DeviceManagementDevice?>(null) }
    var recoveryRemovalTarget by remember { mutableStateOf<DeviceManagementRecoveryMethod?>(null) }

    fun refreshSelectedTab() {
        if (!spacesStatus.eligible) return
        when (selectedTab) {
            EncryptedDevicesHubTab.DEVICES -> Unit
            EncryptedDevicesHubTab.PAIR_DEVICE -> labyrinthViewModel.refreshPendingOtcSessions()
            EncryptedDevicesHubTab.RECOVERY_BACKUP -> {
                deviceViewModel.refreshRecoveryMethods()
                labyrinthViewModel.refreshPasskeyBundles()
            }
        }
    }

    // Inventory drives the security banner on every tab. Only the visible tab
    // needs its extra archive reads, including when opening Recovery directly.
    LaunchedEffect(mlsEnabled) {
        if (mlsEnabled) deviceViewModel.refresh()
    }
    LaunchedEffect(mlsEnabled, spacesStatus.eligible, selectedTab) {
        if (mlsEnabled) refreshSelectedTab()
    }

    LaunchedEffect(feedback.scannedBaselinePairing) {
        feedback.scannedBaselinePairing?.let { parsed ->
            otcSessionIdInput = parsed.sessionIdHex
            if (!parsed.code.isNullOrBlank()) {
                trustedCodeConfirmInput = parsed.code
            }
            pastedPayloadStatus = "Pairing QR code scanned and ready to approve."
            labyrinthViewModel.clearScannedBaselinePairing()
        }
    }

    val combinedSecurityAlerts =
        remember(deviceState.securityAlerts, deviceState.devices, labyrinthSecurityAlerts) {
            val byId = LinkedHashMap<String, OwnDeviceSecurityAlert>()
            labyrinthSecurityAlerts.forEach { byId[it.deviceId] = it }
            deviceState.securityAlerts.forEach { byId[it.deviceId] = it }
            deviceState.devices
                .filter { it.requiresSecurityAttention }
                .forEach { dev ->
                    byId[dev.deviceId] =
                        OwnDeviceSecurityAlert(
                            deviceId = dev.deviceId,
                            deviceName = dev.deviceName,
                            status = dev.status,
                            unrecognized = dev.unrecognized,
                        )
                }
            byId.values.toList()
        }
    val combinedWitnessAnomaly = deviceState.witnessAnomaly ?: labyrinthWitnessAnomaly

    val activeRecoveryNotice = deviceState.pendingRecoveryNotice ?: labyrinthRecoveryNotice
    val currentPendingApproval =
        deviceState.devices.any {
            it.isCurrentDevice && it.status == OwnDeviceLifecycleState.PENDING_APPROVAL
        } ||
            ownDevices.any {
                it.isCurrentDevice && it.status == OwnDeviceLifecycleState.PENDING_APPROVAL
            }
    val cardShape = RoundedCornerShape(24.dp)

    SettingsScreenScaffold(
        title = stringResource(R.string.settings_detail_encrypted_devices_backup),
        onBack = onBack,
        showBackButton = showBackButton,
        titleMaxLines = 1,
        titleOverflow = TextOverflow.Ellipsis,
        actions = {
            IconButton(
                onClick = {
                    deviceViewModel.refresh()
                    refreshSelectedTab()
                },
                enabled =
                    mlsEnabled &&
                        !deviceState.isLoading &&
                        !(selectedTab == EncryptedDevicesHubTab.RECOVERY_BACKUP && deviceState.isLoadingRecoveryMethods),
            ) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Refresh devices and backup")
            }
        },
    ) { innerPadding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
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
                    Text(stringResource(R.string.settings_row_devices_mls), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                SegmentedButton(
                    selected = selectedTab == EncryptedDevicesHubTab.PAIR_DEVICE,
                    onClick = { selectedTab = EncryptedDevicesHubTab.PAIR_DEVICE },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
                    modifier = Modifier.testTag("hub_tab_pair"),
                ) {
                    Text(stringResource(R.string.settings_detail_pair_device), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                SegmentedButton(
                    selected = selectedTab == EncryptedDevicesHubTab.RECOVERY_BACKUP,
                    onClick = { selectedTab = EncryptedDevicesHubTab.RECOVERY_BACKUP },
                    shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
                    modifier = Modifier.testTag("hub_tab_recovery"),
                ) {
                    Text(stringResource(R.string.settings_detail_recovery), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            // Persistent, non-dismissible S4 security banner across all hub tabs
            OwnDeviceSecurityBanner(
                alerts = combinedSecurityAlerts,
                witnessAnomaly = combinedWitnessAnomaly,
                onReviewAndRevoke = { selectedTab = EncryptedDevicesHubTab.DEVICES },
            )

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
                            stringResource(R.string.settings_detail_this_device_is_waiting_for_approval),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        Text(
                            stringResource(R.string.settings_detail_switch_to_pair_device_to_enter),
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
                                Text(stringResource(R.string.entry_dismiss_notice))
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
                        pendingOtcSessions = pendingOtcSessions,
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
                        onOpenQrScanner = { showQrScanner = true },
                        onPastePayload = {
                            val clipText = readClipboardText(context)
                            if (!clipText.isNullOrBlank() && clipText.trim().startsWith("{")) {
                                labyrinthViewModel.handleScannedQrOnTrustedDevice(clipText)
                            } else {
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
                            }
                        },
                        onSelectPendingSession = { session ->
                            otcSessionIdInput = session.sessionIdHex
                            pastedPayloadStatus = "Selected pending device request. Enter 6-digit code if prompted and approve."
                        },
                        showManualSessionFallback = showManualSessionFallback,
                        onToggleManualSessionFallback = { showManualSessionFallback = !showManualSessionFallback },
                        cardShape = cardShape,
                        onStartOffer = labyrinthViewModel::startOtcOffer,
                        onStartQrOtcPairing = {
                            labyrinthViewModel.startQrOtcPairing(onPaired = { deviceViewModel.refresh() })
                        },
                        onCancelQrOtcPairing = labyrinthViewModel::cancelQrOtcPairing,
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
                        compatiblePasskeyBundles = compatiblePasskeyBundles,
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

    if (showQrScanner) {
        QrCodeScannerDialog(
            onScanned = { raw ->
                showQrScanner = false
                labyrinthViewModel.handleScannedQrOnTrustedDevice(raw)
            },
            onDismiss = { showQrScanner = false },
        )
    }

    // P2 QR Approval Confirmation: requires BOTH BiometricPrompt AND matching 2-digit check code
    feedback.pendingQrApproval?.let { pendingSession ->
        AlertDialog(
            onDismissRequest = {
                qrCheckCodeInput = ""
                qrApprovalLocalError = null
                labyrinthViewModel.abortPendingQrApproval()
            },
            modifier =
                Modifier
                    .adaptiveDialogWidth()
                    .testTag("qr_approval_confirm_dialog"),
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            icon = { Icon(Icons.Default.Fingerprint, contentDescription = null) },
            title = { Text(stringResource(R.string.settings_detail_approve, pendingSession.deviceLabel), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        stringResource(R.string.settings_detail_enter_the_2_digit_check_code, pendingSession.deviceLabel),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = qrCheckCodeInput,
                        onValueChange = { next ->
                            qrCheckCodeInput = QrRendezvousCoordinator.normalizeCheckCode(next)
                            qrApprovalLocalError = null
                        },
                        label = { Text(stringResource(R.string.settings_detail_2_digit_check_code)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(16.dp),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag("qr_approval_check_code_input"),
                    )
                    qrApprovalLocalError?.let { localErr ->
                        Text(
                            text = localErr,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val activity = context.findFragmentActivity()
                        if (activity == null) {
                            qrApprovalLocalError =
                                "Biometric verification requires an active screen-lock activity."
                            return@Button
                        }
                        val codeToSubmit = qrCheckCodeInput
                        coroutineScope.launch {
                            val authResult =
                                BiometricPromptHelper.authenticate(
                                    activity = activity,
                                    title = "Approve ${pendingSession.deviceLabel}",
                                    subtitle = "Confirm your identity to link this new device",
                                )
                            when (authResult) {
                                BiometricPromptHelper.AuthResult.Success -> {
                                    qrCheckCodeInput = ""
                                    qrApprovalLocalError = null
                                    labyrinthViewModel.confirmPendingQrApproval(
                                        enteredCheckCode = codeToSubmit,
                                        biometricVerified = true,
                                        onApproved = { deviceViewModel.refresh() },
                                    )
                                }
                                BiometricPromptHelper.AuthResult.Cancelled -> {
                                    qrApprovalLocalError = "Verification cancelled."
                                }
                                BiometricPromptHelper.AuthResult.Failed -> {
                                    qrApprovalLocalError = "Verification did not match. Try again."
                                }
                                is BiometricPromptHelper.AuthResult.Error -> {
                                    qrApprovalLocalError = authResult.errString.toString()
                                }
                            }
                        }
                    },
                    enabled = qrCheckCodeInput.length == 2 && !feedback.isConfirmingQrApproval,
                    shape = CircleShape,
                    modifier = Modifier.testTag("qr_approval_confirm_button"),
                ) {
                    if (feedback.isConfirmingQrApproval) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.settings_detail_verify_approve))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        qrCheckCodeInput = ""
                        qrApprovalLocalError = null
                        labyrinthViewModel.abortPendingQrApproval()
                    },
                    shape = CircleShape,
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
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
            title = { Text(stringResource(R.string.settings_detail_remove, device.deviceName), fontWeight = FontWeight.Bold) },
            text = {
                Text(stringResource(R.string.settings_detail_this_device_will_lose_access_to))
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
                    Text(stringResource(R.string.common_remove))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { deviceRemovalTarget = null },
                    shape = CircleShape,
                ) {
                    Text(stringResource(R.string.common_cancel))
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
            title = { Text(stringResource(R.string.settings_detail_remove, label), fontWeight = FontWeight.Bold) },
            text = {
                Text(stringResource(R.string.settings_detail_you_won_t_be_able_to, label))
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
                    Text(stringResource(R.string.common_remove))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { recoveryRemovalTarget = null },
                    shape = CircleShape,
                ) {
                    Text(stringResource(R.string.common_cancel))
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
            title = { Text(stringResource(R.string.settings_detail_save_replacement_recovery_code), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        when {
                            notice.canAcknowledge ->
                                stringResource(R.string.settings_detail_the_device_was_removed_your_previous)
                            notice.replacementRecoveryCode != null ->
                                stringResource(R.string.settings_detail_the_replacement_code_was_not_saved)
                            else ->
                                stringResource(R.string.settings_detail_the_one_time_replacement_code_was)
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
                            stringResource(R.string.settings_detail_passkey_backup_s_were_rotated_review, notice.rekeyedPasskeyCount),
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
                            deviceState.isGeneratingRecoveryCode -> stringResource(R.string.settings_detail_generating)
                            deviceState.isAcknowledgingRecovery -> stringResource(R.string.live_saving)
                            notice.canAcknowledge -> stringResource(R.string.settings_detail_i_saved_this_code)
                            else -> stringResource(R.string.settings_detail_generate_replacement_code)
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
                    Text(stringResource(R.string.settings_detail_registered_devices), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.settings_detail_devices_approved_to_read_and_send),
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
                                    stringResource(R.string.settings_detail_turn_on_encrypted_chat_in_the)
                                } else {
                                    stringResource(R.string.settings_detail_no_registered_devices_found)
                                },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!mlsEnabled) {
                                Button(onClick = onOpenBackupSettings, shape = CircleShape) {
                                    Text(stringResource(R.string.settings_detail_open_encrypted_chat_settings))
                                }
                            } else {
                                OutlinedButton(onClick = onRefresh, shape = CircleShape) {
                                    Text(stringResource(R.string.streamplace_refresh))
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
                    Text(stringResource(R.string.settings_detail_pair_a_new_device))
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
                        OwnDeviceLifecycleState.PDS_ONLY ->
                            Triple(
                                "Unlinked record",
                                MaterialTheme.colorScheme.errorContainer,
                                MaterialTheme.colorScheme.onErrorContainer,
                            )
                        OwnDeviceLifecycleState.WITNESS_ANOMALY ->
                            Triple(
                                "Directory mismatch",
                                MaterialTheme.colorScheme.errorContainer,
                                MaterialTheme.colorScheme.onErrorContainer,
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
                if (device.unrecognized && !device.isCurrentDevice) {
                    HubBadgePill(
                        label = "Unrecognized",
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                        testTag = "unrecognized_device_badge_${device.deviceId}",
                    )
                }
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
                    Text(stringResource(R.string.settings_detail_approve_2))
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
    pendingOtcSessions: List<PendingOtcSessionInfo>,
    otcCodeInput: String,
    onOtcCodeChange: (String) -> Unit,
    trustedCodeConfirmInput: String,
    onTrustedCodeConfirmChange: (String) -> Unit,
    otcSessionIdInput: String,
    onOtcSessionIdChange: (String) -> Unit,
    pastedPayloadStatus: String?,
    onOpenQrScanner: () -> Unit,
    onPastePayload: () -> Unit,
    onSelectPendingSession: (PendingOtcSessionInfo) -> Unit,
    showManualSessionFallback: Boolean,
    onToggleManualSessionFallback: () -> Unit,
    cardShape: RoundedCornerShape,
    onStartOffer: () -> Unit,
    onStartQrOtcPairing: () -> Unit,
    onCancelQrOtcPairing: () -> Unit,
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
            Text(stringResource(R.string.settings_detail_which_device_is_this), style = MaterialTheme.typography.titleMedium)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = role == PairingRole.TRUSTED_DEVICE,
                    onClick = { onRoleChange(PairingRole.TRUSTED_DEVICE) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    modifier = Modifier.testTag("pair_role_trusted"),
                ) {
                    Text(stringResource(R.string.settings_detail_trusted_device), maxLines = 1)
                }
                SegmentedButton(
                    selected = role == PairingRole.NEW_DEVICE,
                    onClick = { onRoleChange(PairingRole.NEW_DEVICE) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    modifier = Modifier.testTag("pair_role_new"),
                ) {
                    Text(stringResource(R.string.settings_detail_new_device), maxLines = 1)
                }
            }

            if (role == PairingRole.TRUSTED_DEVICE) {
                Text(
                    stringResource(R.string.settings_detail_scan_the_qr_code_on_your),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onOpenQrScanner,
                    enabled = !feedback.isPreparingQrApproval && !feedback.isConfirmingQrApproval,
                    shape = CircleShape,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("scan_new_device_qr_button"),
                ) {
                    if (feedback.isPreparingQrApproval) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.settings_detail_scan_new_device_qr_code))
                }

                if (pendingOtcSessions.isNotEmpty()) {
                    HorizontalDivider()
                    Text(
                        stringResource(R.string.settings_detail_pending_device_requests_waiting_for_approval),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    pendingOtcSessions.forEach { pending ->
                        OutlinedButton(
                            onClick = { onSelectPendingSession(pending) },
                            shape = CircleShape,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.settings_detail_select_request, pending.sessionIdHex.take(10)))
                        }
                    }
                }

                HorizontalDivider()

                Text(
                    stringResource(R.string.settings_detail_no_camera_show_a_6_digit),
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
                    Text(stringResource(R.string.settings_detail_show_6_digit_pairing_code))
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
                            Text(stringResource(R.string.settings_detail_copy_code))
                        }
                        OutlinedButton(
                            onClick = { shareText(context, "Catbird pairing code: $formatted", "Share pairing code") },
                            shape = CircleShape,
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.settings_detail_share_code))
                        }
                    }
                }

                HorizontalDivider()

                Text(
                    stringResource(R.string.settings_detail_step_2_paste_the_pairing_request),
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
                        Text(stringResource(R.string.settings_detail_paste_pairing_request))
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
                        Text(stringResource(R.string.settings_detail_approve_pairing_session))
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
                        text = stringResource(R.string.settings_detail_enter_pairing_code_or_id_manually),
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
                        label = { Text(stringResource(R.string.settings_detail_new_device_request_id)) },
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
                        label = { Text(stringResource(R.string.settings_detail_6_digit_code_optional)) },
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
                    stringResource(R.string.settings_detail_recommended_show_a_pairing_qr_code),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onStartQrOtcPairing,
                    enabled = mlsEnabled && !feedback.isStartingLiveSession && !feedback.isPollingQrOtc,
                    shape = CircleShape,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("show_pairing_qr_button"),
                ) {
                    Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_detail_show_pairing_qr_code))
                }

                feedback.generatedQrPairingUri?.let { qrUri ->
                    val qrBitmap =
                        remember(qrUri) {
                            runCatching { QrCodeGenerator.generate(qrUri, sizePx = 560) }.getOrNull()
                        }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (qrBitmap != null) {
                            Box(
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(Color.White)
                                        .padding(12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    bitmap = qrBitmap.asImageBitmap(),
                                    contentDescription = "Device pairing QR code",
                                    filterQuality = FilterQuality.None,
                                    modifier =
                                        Modifier
                                            .size(200.dp)
                                            .testTag("pairing_qr_image"),
                                )
                            }
                        }
                        feedback.generatedQrFormattedCode?.let { formatted ->
                            SelectionContainer {
                                Text(
                                    text = formatted,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.headlineSmall,
                                    modifier = Modifier.testTag("pairing_qr_fallback_code"),
                                )
                            }
                        }
                        if (feedback.isPollingQrOtc) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text(
                                    text = stringResource(R.string.settings_detail_waiting_for_approval_from_your_trusted),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = onCancelQrOtcPairing,
                            shape = CircleShape,
                            modifier = Modifier.testTag("cancel_pairing_qr_button"),
                        ) {
                            Text(stringResource(R.string.settings_detail_cancel_qr_pairing))
                        }
                    }
                }

                HorizontalDivider()

                Text(
                    stringResource(R.string.settings_detail_no_camera_enter_the_6_digit),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = otcCodeInput,
                    onValueChange = onOtcCodeChange,
                    label = { Text(stringResource(R.string.settings_detail_enter_6_digit_pairing_code)) },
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
                    Text(stringResource(R.string.settings_detail_start_pairing_session))
                }

                feedback.liveOtcSessionId?.let { sessionId ->
                    val payload =
                        remember(sessionId, otcCodeInput) {
                            PairingPayloadCodec.encode(sessionId, otcCodeInput)
                        }
                    HorizontalDivider()
                    Text(
                        stringResource(R.string.settings_detail_step_2_send_this_pairing_request),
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
                            Text(stringResource(R.string.settings_detail_share_pairing_request))
                        }
                        OutlinedButton(
                            onClick = { copyTextToClipboard(context, "Pairing Request", payload) },
                            shape = CircleShape,
                            modifier = Modifier.testTag("copy_pairing_payload_button"),
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.settings_detail_copy_request))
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
                    stringResource(R.string.settings_detail_step_3_after_approving_on_your),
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
                    Text(stringResource(R.string.settings_detail_complete_pairing))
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
    compatiblePasskeyBundles: List<PasskeyBundleView>?,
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
    EncryptedChatOptInCard(
        mlsEnabled = mlsEnabled,
        cardShape = cardShape,
        onSetMlsOptIn = onSetMlsOptIn,
    )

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
            Text(stringResource(R.string.settings_detail_message_backup), style = MaterialTheme.typography.titleMedium)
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
                val recoveryLabel =
                    when {
                        backupStatus.recoveryNeedsAttention ->
                            stringResource(R.string.settings_detail_recovery_needs_replacement)
                        backupStatus.hasRecoveryCode && backupStatus.hasPasskeyPrf ->
                            stringResource(R.string.settings_detail_recovery_code_and_passkey)
                        backupStatus.hasRecoveryCode ->
                            stringResource(R.string.settings_detail_recovery_code_short)
                        backupStatus.hasPasskeyPrf ->
                            stringResource(R.string.settings_detail_recovery_passkey_short)
                        else ->
                            stringResource(R.string.settings_detail_recovery_not_set_up)
                    }
                Text(
                    stringResource(
                        R.string.settings_detail_backup_status_recovery_format,
                        backupStatusLabel,
                        recoveryLabel,
                    ),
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
                    Text(
                        if (backupStatus.archiveEstablished) {
                            stringResource(
                                R.string.settings_detail_backup_active,
                            )
                        } else {
                            stringResource(R.string.settings_detail_enable_message_backup)
                        },
                    )
                }
            }

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_detail_passkey_backup), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.settings_detail_choose_a_passkey_that_syncs_across),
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
                        Text(stringResource(R.string.settings_detail_set_up_passkey_backup))
                    }
                    OutlinedButton(
                        onClick = onRestorePasskey,
                        enabled =
                            mlsEnabled &&
                                !backupStatus.recoveryNeedsAttention &&
                                !feedback.isPasskeyBusy &&
                                (compatiblePasskeyBundles == null || compatiblePasskeyBundles.isNotEmpty() || !backupStatus.hasPasskeyPrf),
                        shape = CircleShape,
                    ) {
                        Text(stringResource(R.string.settings_detail_restore_with_passkey))
                    }
                }
                if (compatiblePasskeyBundles != null && compatiblePasskeyBundles.isEmpty() && backupStatus.hasPasskeyPrf) {
                    Text(
                        text =
                            stringResource(R.string.settings_detail_your_saved_passkey_backup_belongs_to),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("passkey_rpid_mismatch_notice"),
                    )
                }
            }

            HorizontalDivider()

            Column(
                modifier = Modifier.testTag("labyrinth_recovery_card"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(R.string.settings_detail_recovery_code), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.settings_detail_generate_a_recovery_code_to_keep),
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
                    Text(stringResource(R.string.settings_detail_generate_recovery_code))
                }
                activeRecoveryNotice?.replacementRecoveryCode?.let { code ->
                    SelectionContainer {
                        Text(code, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                OutlinedTextField(
                    value = recoveryCodeInput,
                    onValueChange = onRecoveryCodeChange,
                    label = { Text(stringResource(R.string.settings_detail_enter_recovery_code)) },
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
                    Text(stringResource(R.string.settings_detail_restore_history_from_code))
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
            Text(stringResource(R.string.settings_detail_saved_recovery_methods), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.settings_detail_review_active_or_outdated_passkeys_and),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (deviceState.isLoadingRecoveryMethods) {
                CircularProgressIndicator(modifier = Modifier.testTag("recovery_methods_loading"))
            } else if (deviceState.recoveryMethodsFailed) {
                Text(
                    text = stringResource(R.string.settings_detail_recovery_methods_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else if (deviceState.recoveryMethods.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_detail_no_saved_recovery_methods_yet),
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
                    Text(stringResource(R.string.settings_detail_advanced_diagnostics), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.settings_detail_history_re_indexing_and_technical_backup),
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
                Text(stringResource(R.string.settings_detail_history_verification_re_index), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.settings_detail_verify_stored_encrypted_conversation_history_batches),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = verifyConvoIdInput,
                    onValueChange = onVerifyConvoIdChange,
                    label = { Text(stringResource(R.string.settings_detail_conversation_id)) },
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
                    Text(stringResource(R.string.settings_detail_verify_re_index))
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

private tailrec fun Context.findFragmentActivity(): FragmentActivity? =
    when (this) {
        is FragmentActivity -> this
        is ContextWrapper -> baseContext.findFragmentActivity()
        else -> null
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
