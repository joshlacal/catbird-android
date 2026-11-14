package blue.catbird.mls

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LabyrinthUiFeedback(
    val generatedRecoveryCode: String? = null,
    val otcFormattedOffer: String? = null,
    val statusBanner: String? = null,
    val errorMessage: String? = null,
    val isPasskeyBusy: Boolean = false,
)

@HiltViewModel
class LabyrinthViewModel @Inject constructor(
    private val sdkManager: MlsSdkManager,
) : ViewModel() {

    internal var passkeyBridge: PasskeyPrfBridge = LabyrinthPasskeyManager

    val mlsEnabled: StateFlow<Boolean> = sdkManager.mlsEnabledFlow
    val spacesStatus: StateFlow<SpacesEligibilityStatus> = sdkManager.spacesStatusFlow
    val backupStatus: StateFlow<LabyrinthBackupStatus> = sdkManager.labyrinthStatusFlow

    private val _ownDevices = MutableStateFlow<List<OwnDeviceSummary>>(emptyList())
    val ownDevices: StateFlow<List<OwnDeviceSummary>> = _ownDevices.asStateFlow()

    private val _feedback = MutableStateFlow(LabyrinthUiFeedback())
    val feedback: StateFlow<LabyrinthUiFeedback> = _feedback.asStateFlow()

    fun refreshDevices() {
        viewModelScope.launch {
            runCatching {
                sdkManager.refreshLabyrinthStatus()
                sdkManager.fetchOwnDeviceInventory()
            }.onSuccess { devices ->
                _ownDevices.value = devices
            }
        }
    }

    fun setMlsOptIn(enabled: Boolean) {
        sdkManager.setMlsChatEnabled(enabled)
        _feedback.update {
            it.copy(
                statusBanner = if (enabled) "Encrypted Spaces Chat enabled." else "Encrypted Spaces Chat turned off.",
                errorMessage = null,
            )
        }
        if (enabled) {
            refreshDevices()
        } else {
            _ownDevices.value = emptyList()
        }
    }

    fun enableBackup(mailboxSpaceUri: String) {
        viewModelScope.launch {
            runCatching {
                val uri = mailboxSpaceUri.trim().ifBlank { "at://self/com.atproto.space.mailbox/labyrinth" }
                sdkManager.enableLabyrinthBackup(uri)
            }.onSuccess {
                _feedback.update { it.copy(statusBanner = "Labyrinth encrypted backup enabled.", errorMessage = null) }
                refreshDevices()
            }.onFailure { err ->
                _feedback.update { it.copy(errorMessage = err.message ?: "Failed to enable Labyrinth backup") }
            }
        }
    }

    fun enrollPasskeyPrf(activityContext: Context) {
        viewModelScope.launch {
            _feedback.update { it.copy(isPasskeyBusy = true, errorMessage = null) }
            try {
                val accountDid = sdkManager.currentDidOrNull()
                    ?: throw IllegalStateException("Sign in to an account before registering a Passkey backup.")
                val material = passkeyBridge.registerPasskeyWithPrf(
                    activityContext = activityContext,
                    accountDid = accountDid,
                    displayName = accountDid,
                )
                sdkManager.registerPasskeyPrf(material.credentialId, material.prfOutput32)
                _feedback.update {
                    it.copy(
                        isPasskeyBusy = false,
                        statusBanner = "Passkey PRF automatic backup configured.",
                        errorMessage = null,
                    )
                }
                refreshDevices()
            } catch (e: CancellationException) {
                _feedback.update { it.copy(isPasskeyBusy = false) }
                throw e
            } catch (err: Throwable) {
                _feedback.update {
                    it.copy(
                        isPasskeyBusy = false,
                        errorMessage = err.message ?: "Passkey PRF registration failed",
                    )
                }
            }
        }
    }

    fun restoreFromPasskeyPrf(activityContext: Context) {
        viewModelScope.launch {
            _feedback.update { it.copy(isPasskeyBusy = true, errorMessage = null) }
            try {
                val accountDid = sdkManager.currentDidOrNull()
                    ?: throw IllegalStateException("Sign in to an account before restoring with a Passkey.")
                val material = passkeyBridge.authenticatePasskeyWithPrf(
                    activityContext = activityContext,
                    accountDid = accountDid,
                )
                val status = sdkManager.restoreWithPasskeyPrf(material.credentialId, material.prfOutput32)
                _feedback.update {
                    it.copy(
                        isPasskeyBusy = false,
                        statusBanner = "Restored encrypted history with Passkey (Labyrinth epoch ${status.epochSeq}).",
                        errorMessage = null,
                    )
                }
                refreshDevices()
            } catch (e: CancellationException) {
                _feedback.update { it.copy(isPasskeyBusy = false) }
                throw e
            } catch (err: Throwable) {
                _feedback.update {
                    it.copy(
                        isPasskeyBusy = false,
                        errorMessage = err.message ?: "Passkey PRF restore failed",
                    )
                }
            }
        }
    }

    fun generateRecoveryCode() {
        viewModelScope.launch {
            runCatching { sdkManager.setupRecoveryCode() }
                .onSuccess { code ->
                    _feedback.update {
                        it.copy(
                            generatedRecoveryCode = code,
                            statusBanner = if (code != null) "40-character recovery code generated." else "MLS client not active.",
                            errorMessage = null,
                        )
                    }
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "Recovery code setup failed") }
                }
        }
    }

    fun restoreFromRecoveryCode(code: String) {
        viewModelScope.launch {
            runCatching { sdkManager.restoreWithRecoveryCode(code.trim()) }
                .onSuccess { status ->
                    _feedback.update {
                        it.copy(
                            statusBanner = "Restored encrypted history (Labyrinth epoch ${status.epochSeq}).",
                            errorMessage = null,
                        )
                    }
                    refreshDevices()
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "Recovery code restore failed") }
                }
        }
    }

    fun startOtcOffer() {
        viewModelScope.launch {
            runCatching { sdkManager.initiateOtcPairing() }
                .onSuccess { offer ->
                    _feedback.update {
                        it.copy(
                            otcFormattedOffer = offer.formattedCode,
                            statusBanner = "Share this 6-digit hybrid PQ OTC code with your new device.",
                            errorMessage = null,
                        )
                    }
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "Failed to start OTC pairing") }
                }
        }
    }

    fun completeOtcPairing(code: String) {
        viewModelScope.launch {
            runCatching { sdkManager.completeOtcPairing(code.trim()) }
                .onSuccess { completion ->
                    _feedback.update {
                        it.copy(
                            statusBanner = "Paired via ML-KEM-768 OTC (epoch ${completion.newEpochSeq}).",
                            errorMessage = null,
                        )
                    }
                    refreshDevices()
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "OTC pairing failed") }
                }
        }
    }

    fun revokeDevice(deviceId: String) {
        val selfDeviceId = sdkManager.peekCurrentDeviceId()
        val isSelf = _ownDevices.value.firstOrNull { it.deviceId == deviceId }?.isCurrentDevice == true ||
            (!selfDeviceId.isNullOrBlank() && selfDeviceId.equals(deviceId.trim(), ignoreCase = true))
        if (isSelf) {
            _feedback.update {
                it.copy(
                    errorMessage = "Cannot revoke this device here. Sign out from Account Settings to retire this device.",
                )
            }
            return
        }
        viewModelScope.launch {
            runCatching { sdkManager.revokeLabyrinthDevice(deviceId) }
                .onSuccess { epoch ->
                    _feedback.update {
                        it.copy(
                            statusBanner = "Revoked device $deviceId (Labyrinth epoch $epoch).",
                            errorMessage = null,
                        )
                    }
                    refreshDevices()
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "Failed to revoke device") }
                }
        }
    }
}

/**
 * `I15`: Non-blocking capability gate banner explaining ATProto Spaces requirement
 * while keeping standard Bluesky DMs active in Unified Chat.
 */
@Composable
fun SpacesRequiredBanner(
    status: SpacesEligibilityStatus,
    mlsEnabled: Boolean,
    onOpenLabyrinthSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (mlsEnabled && status.eligible) return

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = if (!mlsEnabled) "Encrypted Spaces Chat is Off" else "ATProto Spaces Required for Encrypted Chat",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (!mlsEnabled) {
                    "Standard Bluesky DMs remain active. Enable Encrypted Spaces Chat in Labyrinth Settings when your PDS supports ATProto Spaces."
                } else {
                    status.userMessage
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onOpenLabyrinthSettings,
                shape = CircleShape,
            ) {
                Text(if (!mlsEnabled) "Manage Spaces & Backup" else "View Spaces Status")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LabyrinthBackupScreen(
    onBack: () -> Unit,
    viewModel: LabyrinthViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val mlsEnabled by viewModel.mlsEnabled.collectAsState()
    val spacesStatus by viewModel.spacesStatus.collectAsState()
    val backupStatus by viewModel.backupStatus.collectAsState()
    val ownDevices by viewModel.ownDevices.collectAsState()
    val feedback by viewModel.feedback.collectAsState()

    var mailboxUriInput by remember { mutableStateOf("") }
    var recoveryCodeInput by remember { mutableStateOf("") }
    var otcCodeInput by remember { mutableStateOf("") }

    LaunchedEffect(mlsEnabled) {
        if (mlsEnabled) {
            viewModel.refreshDevices()
        }
    }

    val cardShape = RoundedCornerShape(24.dp)
    val currentPendingApproval = ownDevices.any {
        it.isCurrentDevice && it.status == OwnDeviceLifecycleState.PENDING_APPROVAL
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Spaces & Labyrinth Backup", style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (currentPendingApproval) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape,
                    colors = CardDefaults.cardColors(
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
                            "Enter a 6-digit pairing code from an already-trusted device, or restore with your Passkey or 40-character recovery code below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Encrypted Spaces Chat (MLS)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Off by default. Bluesky DMs always remain active.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(
                        checked = mlsEnabled,
                        onCheckedChange = viewModel::setMlsOptIn,
                    )
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("ATProto Spaces Eligibility", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = if (spacesStatus.eligible) "Eligible" else "Unavailable (Bluesky DMs active)",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Text(spacesStatus.userMessage, style = MaterialTheme.typography.bodySmall)
                }
            }

            feedback.statusBanner?.let { msg ->
                Card(
                    shape = cardShape,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(msg, modifier = Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }

            feedback.errorMessage?.let { err ->
                Card(
                    shape = cardShape,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        err,
                        modifier = Modifier.padding(14.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Passkey Automatic Backup (WebAuthn PRF)", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Protect and restore your encrypted chat history using your Google Password Manager or hardware security key passkey.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { viewModel.enrollPasskeyPrf(context) },
                            enabled = mlsEnabled && spacesStatus.eligible && !feedback.isPasskeyBusy,
                            shape = CircleShape,
                        ) {
                            Text("Set Up Passkey Backup")
                        }
                        OutlinedButton(
                            onClick = { viewModel.restoreFromPasskeyPrf(context) },
                            enabled = mlsEnabled && !feedback.isPasskeyBusy,
                            shape = CircleShape,
                        ) {
                            Text("Restore with Passkey")
                        }
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Labyrinth Encrypted History Backup", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Status: ${if (backupStatus.backupEnabled) "Enabled" else "Disabled"} · Epoch ${backupStatus.epochSeq}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = mailboxUriInput,
                        onValueChange = { mailboxUriInput = it },
                        label = { Text("Mailbox Space URI (optional)") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        singleLine = true,
                    )
                    Button(
                        onClick = { viewModel.enableBackup(mailboxUriInput) },
                        enabled = mlsEnabled && spacesStatus.eligible,
                        shape = CircleShape,
                    ) {
                        Text("Enable Labyrinth Backup")
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("40-Character GF(32) Recovery Code", style = MaterialTheme.typography.titleMedium)
                    Button(
                        onClick = viewModel::generateRecoveryCode,
                        enabled = mlsEnabled && spacesStatus.eligible,
                        shape = CircleShape,
                    ) {
                        Text("Generate Recovery Code")
                    }
                    feedback.generatedRecoveryCode?.let { code ->
                        SelectionContainer {
                            Text(
                                text = code,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                    OutlinedTextField(
                        value = recoveryCodeInput,
                        onValueChange = { recoveryCodeInput = it },
                        label = { Text("Enter 40-char Recovery Code") },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = { viewModel.restoreFromRecoveryCode(recoveryCodeInput) },
                        enabled = mlsEnabled && recoveryCodeInput.isNotBlank(),
                        shape = CircleShape,
                    ) {
                        Text("Restore History from Code")
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("6-Digit Hybrid PQ OTC Device Pairing", style = MaterialTheme.typography.titleMedium)
                    Button(
                        onClick = viewModel::startOtcOffer,
                        enabled = mlsEnabled && spacesStatus.eligible,
                        shape = CircleShape,
                    ) {
                        Text("Show 6-Digit Pairing Code")
                    }
                    feedback.otcFormattedOffer?.let { formatted ->
                        Text(
                            text = formatted,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.headlineSmall,
                        )
                    }
                    OutlinedTextField(
                        value = otcCodeInput,
                        onValueChange = { otcCodeInput = it },
                        label = { Text("Enter Peer 6-Digit OTC Code") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        singleLine = true,
                    )
                    OutlinedButton(
                        onClick = { viewModel.completeOtcPairing(otcCodeInput) },
                        enabled = mlsEnabled && otcCodeInput.isNotBlank(),
                        shape = CircleShape,
                    ) {
                        Text("Pair Device")
                    }
                }
            }

            if (ownDevices.isNotEmpty() || backupStatus.activeDeviceIds.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Registered Devices", style = MaterialTheme.typography.titleMedium)
                        val displayRows = if (ownDevices.isNotEmpty()) {
                            ownDevices
                        } else {
                            backupStatus.activeDeviceIds.map { id ->
                                OwnDeviceSummary(
                                    deviceId = id,
                                    deviceName = null,
                                    status = OwnDeviceLifecycleState.ACTIVE,
                                    isCurrentDevice = false,
                                    createdAt = null,
                                    lastActiveAt = null,
                                    dormantAt = null,
                                    availablePackageCount = 0,
                                )
                            }
                        }
                        displayRows.forEach { device ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = device.deviceName?.takeIf { it.isNotBlank() }
                                                ?: "Device ${device.deviceId.takeLast(6)}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        if (device.isCurrentDevice) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                shape = CircleShape,
                                            ) {
                                                Text(
                                                    "This Device",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                        val statusText = when (device.status) {
                                            OwnDeviceLifecycleState.ACTIVE -> "Active"
                                            OwnDeviceLifecycleState.DORMANT -> "Dormant"
                                            OwnDeviceLifecycleState.PENDING_APPROVAL -> "Pending Approval"
                                            OwnDeviceLifecycleState.REVOKED -> "Revoked"
                                        }
                                        Surface(
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                            shape = CircleShape,
                                        ) {
                                            Text(
                                                statusText,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                    Text(
                                        device.deviceId,
                                        fontFamily = FontFamily.Monospace,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (!device.isCurrentDevice && device.status != OwnDeviceLifecycleState.REVOKED) {
                                    OutlinedButton(
                                        onClick = { viewModel.revokeDevice(device.deviceId) },
                                        shape = CircleShape,
                                    ) {
                                        Text("Revoke")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
