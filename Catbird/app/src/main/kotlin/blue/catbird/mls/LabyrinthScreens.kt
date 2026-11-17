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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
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
    val liveOtcSessionId: String? = null,
    val statusBanner: String? = null,
    val errorMessage: String? = null,
    val isPasskeyBusy: Boolean = false,
)

@HiltViewModel
class LabyrinthViewModel @Inject constructor(
    private val sdkManager: MlsSdkManager,
    private val authRepository: AuthRepository,
) : ViewModel() {

    internal var passkeyBridge: PasskeyPrfBridge = LabyrinthPasskeyManager

    val mlsEnabled: StateFlow<Boolean> = sdkManager.mlsEnabledFlow
    val spacesStatus: StateFlow<SpacesEligibilityStatus> = sdkManager.spacesStatusFlow
    val backupStatus: StateFlow<LabyrinthBackupStatus> = sdkManager.labyrinthStatusFlow
    val pendingRecoveryNotice: StateFlow<PendingLabyrinthRecoveryNotice?> =
        sdkManager.pendingRecoveryNoticeFlow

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
        if (enabled) {
            refreshEligibility()
        } else {
            _feedback.update {
                it.copy(statusBanner = "Encrypted Spaces Chat turned off.", errorMessage = null)
            }
            _ownDevices.value = emptyList()
        }
    }

    fun refreshEligibility() {
        val did = sdkManager.currentDidOrNull()
        if (did == null) {
            _feedback.update { it.copy(errorMessage = "Sign in before checking ATProto Spaces eligibility.") }
            return
        }
        _feedback.update { it.copy(statusBanner = "Checking ATProto Spaces eligibility…", errorMessage = null) }
        viewModelScope.launch {
            runCatching { authRepository.refreshMLSEligibility(did) }
                .onSuccess {
                    val eligible = sdkManager.spacesStatusFlow.value.eligible
                    _feedback.update {
                        it.copy(
                            statusBanner = if (eligible) {
                                "Encrypted Spaces Chat enabled."
                            } else {
                                "Eligibility check complete. Follow the status guidance below."
                            },
                            errorMessage = null,
                        )
                    }
                    if (eligible) refreshDevices()
                }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    _feedback.update {
                        it.copy(
                            statusBanner = null,
                            errorMessage = err.message ?: "Could not check ATProto Spaces eligibility. Retry when connected.",
                        )
                    }
                }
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

    fun acknowledgeRecoveryNotice() {
        viewModelScope.launch {
            runCatching { sdkManager.acknowledgeRecoveryAttention() }
                .onSuccess {
                    _feedback.update {
                        it.copy(
                            generatedRecoveryCode = null,
                            statusBanner = "Recovery material acknowledged.",
                            errorMessage = null,
                        )
                    }
                }
                .onFailure { err ->
                    _feedback.update {
                        it.copy(
                            errorMessage = err.message
                                ?: "Could not acknowledge recovery material. The replacement remains available.",
                        )
                    }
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

    fun startLiveOtcSession(code: String) {
        viewModelScope.launch {
            runCatching { sdkManager.startOtcPairing(code.trim()) }
                .onSuccess { session ->
                    _feedback.update {
                        it.copy(
                            liveOtcSessionId = session.sessionIdHex,
                            statusBanner = "Started live OTC session ${session.sessionIdHex.take(12)}…",
                            errorMessage = null,
                        )
                    }
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "Failed to initiate live OTC session") }
                }
        }
    }

    fun respondLiveOtcSession(sessionIdHex: String, code: String?) {
        viewModelScope.launch {
            runCatching { sdkManager.respondOtcPairing(sessionIdHex.trim(), code?.trim()) }
                .onSuccess {
                    _feedback.update {
                        it.copy(
                            statusBanner = "Completed live OTC response for session ${sessionIdHex.take(12)}…",
                            errorMessage = null,
                        )
                    }
                    refreshDevices()
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "Failed to respond to live OTC session") }
                }
        }
    }

    fun approveDevice(deviceId: String) {
        viewModelScope.launch {
            runCatching { sdkManager.approveDevice(deviceId) }
                .onSuccess {
                    _feedback.update {
                        it.copy(
                            statusBanner = "Approved device $deviceId.",
                            errorMessage = null,
                        )
                    }
                    refreshDevices()
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "Failed to approve device") }
                }
        }
    }

    fun verifyAndReindexConversation(conversationId: String) {
        viewModelScope.launch {
            runCatching { sdkManager.verifyAndReindexHistory(conversationId.trim()) }
                .onSuccess { reindexed ->
                    _feedback.update {
                        it.copy(
                            statusBanner = "Verified and reindexed $reindexed message(s).",
                            errorMessage = null,
                        )
                    }
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "History verification failed") }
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
            runCatching { sdkManager.revokeDeviceUnified(deviceId) }
                .onSuccess { report ->
                    _feedback.update {
                        it.copy(
                            generatedRecoveryCode = report.rekeyedRecoveryCode ?: it.generatedRecoveryCode,
                            statusBanner = "Revoked device $deviceId (epoch ${report.newEpochSeq ?: 0uL}).",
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

@Composable
internal fun LabyrinthRecoveryAttentionCard(
    status: LabyrinthBackupStatus,
    notice: PendingLabyrinthRecoveryNotice?,
    onGenerateReplacement: () -> Unit,
    onAcknowledge: () -> Unit,
    canGenerateReplacement: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!status.recoveryNeedsAttention && notice?.recoveryNeedsAttention != true) return
    val replacementCode = notice?.replacementRecoveryCode
    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("labyrinth_recovery_attention"),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Save Your Replacement Recovery Material",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Text(
                when {
                    notice?.canAcknowledge == true ->
                        "Your previous recovery code no longer works. Save this replacement before acknowledging."
                    replacementCode != null ->
                        "The replacement code is not durably saved. Generate a new one before acknowledging."
                    else ->
                        "The one-time replacement was not retained. Generate and save a fresh recovery code before acknowledging."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            replacementCode?.let { code ->
                SelectionContainer {
                    Text(
                        code,
                        modifier = Modifier.testTag("labyrinth_replacement_recovery_code"),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
            if ((notice?.rekeyedPasskeyCount ?: 0) > 0) {
                Text(
                    "${notice!!.rekeyedPasskeyCount} virtual passkey recovery registration(s) were rotated. This count is advisory; review current recovery methods before registering another passkey.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
            if (notice?.canAcknowledge != true) {
                Button(
                    onClick = onGenerateReplacement,
                    enabled = canGenerateReplacement,
                    modifier = Modifier.testTag("generate_replacement_recovery_code"),
                    shape = CircleShape,
                ) {
                    Text("Generate Replacement Code")
                }
            }
            Button(
                onClick = onAcknowledge,
                enabled = notice?.canAcknowledge == true,
                modifier = Modifier.testTag("acknowledge_recovery_attention"),
                shape = CircleShape,
            ) {
                Text("I Saved This Code")
            }
        }
    }
}

@Composable
internal fun LabyrinthEligibilityCard(
    status: SpacesEligibilityStatus,
    mlsEnabled: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth().testTag("labyrinth_eligibility_card"),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("ATProto Spaces Eligibility", style = MaterialTheme.typography.titleMedium)
            Text(
                text = if (status.eligible) "Eligible" else "Unavailable (Bluesky DMs active)",
                style = MaterialTheme.typography.labelLarge,
            )
            Text(status.userMessage, style = MaterialTheme.typography.bodySmall)
            if (mlsEnabled && !status.eligible) {
                OutlinedButton(onClick = onRetry, shape = CircleShape) {
                    Text("Retry Eligibility Check")
                }
            }
        }
    }
}

@Composable
internal fun LabyrinthBackupStatusCard(
    status: LabyrinthBackupStatus,
    mailboxUri: String,
    onMailboxUriChange: (String) -> Unit,
    onEnable: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth().testTag("labyrinth_backup_card"),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Labyrinth Encrypted History Backup", style = MaterialTheme.typography.titleMedium)
            Text(
                "Status: ${if (status.backupEnabled) "Enabled" else "Disabled"} · Epoch ${status.epochSeq}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "Recovery: ${
                    when {
                        status.recoveryNeedsAttention -> "Needs replacement code"
                        status.hasRecoveryCode && status.hasPasskeyPrf -> "Ready · Code and passkey"
                        status.hasRecoveryCode -> "Ready · Recovery code"
                        status.hasPasskeyPrf -> "Ready · Passkey"
                        else -> "Not configured"
                    }
                }",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                value = mailboxUri,
                onValueChange = onMailboxUriChange,
                label = { Text("Mailbox Space URI (optional)") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                singleLine = true,
            )
            Button(onClick = onEnable, enabled = enabled, shape = CircleShape) {
                Text("Enable Labyrinth Backup")
            }
        }
    }
}

@Composable
internal fun LabyrinthRecoveryCodeCard(
    generatedCode: String?,
    recoveryCode: String,
    onRecoveryCodeChange: (String) -> Unit,
    onGenerate: () -> Unit,
    onRestore: () -> Unit,
    canGenerate: Boolean,
    canRestore: Boolean,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth().testTag("labyrinth_recovery_card"),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("40-Character GF(32) Recovery Code", style = MaterialTheme.typography.titleMedium)
            Button(onClick = onGenerate, enabled = canGenerate, shape = CircleShape) {
                Text("Generate Recovery Code")
            }
            generatedCode?.let { code ->
                SelectionContainer {
                    Text(code, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyLarge)
                }
            }
            OutlinedTextField(
                value = recoveryCode,
                onValueChange = onRecoveryCodeChange,
                label = { Text("Enter 40-char Recovery Code") },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(onClick = onRestore, enabled = canRestore, shape = CircleShape) {
                Text("Restore History from Code")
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
    val pendingRecoveryNotice by viewModel.pendingRecoveryNotice.collectAsState()

    var mailboxUriInput by remember { mutableStateOf("") }
    var recoveryCodeInput by remember { mutableStateOf("") }
    var otcCodeInput by remember { mutableStateOf("") }
    var otcSessionIdInput by remember { mutableStateOf("") }
    var verifyConvoIdInput by remember { mutableStateOf("") }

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

            LabyrinthRecoveryAttentionCard(
                status = backupStatus,
                notice = pendingRecoveryNotice,
                onGenerateReplacement = viewModel::generateRecoveryCode,
                onAcknowledge = viewModel::acknowledgeRecoveryNotice,
                canGenerateReplacement = mlsEnabled && spacesStatus.eligible,
            )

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

            LabyrinthEligibilityCard(
                status = spacesStatus,
                mlsEnabled = mlsEnabled,
                onRetry = viewModel::refreshEligibility,
            )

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
                            enabled = mlsEnabled &&
                                spacesStatus.eligible &&
                                !backupStatus.recoveryNeedsAttention &&
                                !feedback.isPasskeyBusy,
                            shape = CircleShape,
                        ) {
                            Text("Set Up Passkey Backup")
                        }
                        OutlinedButton(
                            onClick = { viewModel.restoreFromPasskeyPrf(context) },
                            enabled = mlsEnabled &&
                                !backupStatus.recoveryNeedsAttention &&
                                !feedback.isPasskeyBusy,
                            shape = CircleShape,
                        ) {
                            Text("Restore with Passkey")
                        }
                    }
                }
            }

            LabyrinthBackupStatusCard(
                status = backupStatus,
                mailboxUri = mailboxUriInput,
                onMailboxUriChange = { mailboxUriInput = it },
                onEnable = { viewModel.enableBackup(mailboxUriInput) },
                enabled = mlsEnabled && spacesStatus.eligible,
            )

            LabyrinthRecoveryCodeCard(
                generatedCode = pendingRecoveryNotice?.replacementRecoveryCode ?: feedback.generatedRecoveryCode,
                recoveryCode = recoveryCodeInput,
                onRecoveryCodeChange = { recoveryCodeInput = it },
                onGenerate = viewModel::generateRecoveryCode,
                onRestore = { viewModel.restoreFromRecoveryCode(recoveryCodeInput) },
                canGenerate = mlsEnabled && spacesStatus.eligible,
                canRestore = mlsEnabled &&
                    !backupStatus.recoveryNeedsAttention &&
                    recoveryCodeInput.isNotBlank(),
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("6-Digit Hybrid PQ OTC Device Pairing", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Trusted device: show a 6-digit code and approve the new device's session ID. New device: start a pairing session with that 6-digit code, then complete pairing once approved.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(
                        onClick = viewModel::startOtcOffer,
                        enabled = mlsEnabled && spacesStatus.eligible,
                        shape = CircleShape,
                        modifier = Modifier.testTag("start_otc_offer_button"),
                    ) {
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
                    }
                    OutlinedTextField(
                        value = otcCodeInput,
                        onValueChange = { otcCodeInput = it },
                        label = { Text("Enter 6-Digit OTC Code") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("otc_code_input"),
                        shape = RoundedCornerShape(16.dp),
                        singleLine = true,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { viewModel.startLiveOtcSession(otcCodeInput) },
                            enabled = mlsEnabled && otcCodeInput.isNotBlank(),
                            shape = CircleShape,
                            modifier = Modifier.testTag("start_live_otc_button"),
                        ) {
                            Text("Start Pairing Session")
                        }
                        OutlinedButton(
                            onClick = { viewModel.completeOtcPairing(otcCodeInput) },
                            enabled = mlsEnabled && otcCodeInput.isNotBlank() && !feedback.liveOtcSessionId.isNullOrBlank(),
                            shape = CircleShape,
                            modifier = Modifier.testTag("complete_live_otc_button"),
                        ) {
                            Text("Complete Pairing")
                        }
                    }
                    feedback.liveOtcSessionId?.let { sessionId ->
                        SelectionContainer {
                            Text(
                                text = sessionId,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.testTag("live_otc_session_id"),
                            )
                        }
                    }
                    OutlinedTextField(
                        value = otcSessionIdInput,
                        onValueChange = { otcSessionIdInput = it },
                        label = { Text("Enter New Device Session ID") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("otc_session_id_input"),
                        shape = RoundedCornerShape(16.dp),
                        singleLine = true,
                    )
                    OutlinedButton(
                        onClick = {
                            viewModel.respondLiveOtcSession(
                                sessionIdHex = otcSessionIdInput,
                                code = otcCodeInput.takeIf { it.isNotBlank() },
                            )
                        },
                        enabled = mlsEnabled && spacesStatus.eligible && otcSessionIdInput.isNotBlank(),
                        shape = CircleShape,
                        modifier = Modifier.testTag("respond_live_otc_button"),
                    ) {
                        Text("Approve Pairing Session")
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("History Verification & Re-Index", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Cryptographically verify conversation Space history batches and rebuild the local message index.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = verifyConvoIdInput,
                        onValueChange = { verifyConvoIdInput = it },
                        label = { Text("Conversation ID") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("verify_reindex_convo_input"),
                        shape = RoundedCornerShape(16.dp),
                        singleLine = true,
                    )
                    Button(
                        onClick = { viewModel.verifyAndReindexConversation(verifyConvoIdInput) },
                        enabled = mlsEnabled && verifyConvoIdInput.isNotBlank(),
                        shape = CircleShape,
                        modifier = Modifier.testTag("verify_reindex_button"),
                    ) {
                        Text("Verify & Re-Index")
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
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (!device.isCurrentDevice && device.status == OwnDeviceLifecycleState.PENDING_APPROVAL) {
                                        Button(
                                            onClick = { viewModel.approveDevice(device.deviceId) },
                                            shape = CircleShape,
                                        ) {
                                            Text("Approve")
                                        }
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
}
