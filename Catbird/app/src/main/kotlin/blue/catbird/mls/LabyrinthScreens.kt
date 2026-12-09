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
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import dagger.hilt.android.lifecycle.HiltViewModel
import blue.catbird.di.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LabyrinthUiFeedback(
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
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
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
        viewModelScope.launch(ioDispatcher) {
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
                it.copy(statusBanner = "Encrypted chat turned off.", errorMessage = null)
            }
            _ownDevices.value = emptyList()
        }
    }

    fun refreshEligibility() {
        val did = sdkManager.currentDidOrNull()
        if (did == null) {
            _feedback.update { it.copy(errorMessage = "Sign in before checking encrypted chat support.") }
            return
        }
        _feedback.update { it.copy(statusBanner = "Checking server support…", errorMessage = null) }
        viewModelScope.launch(ioDispatcher) {
            runCatching { authRepository.refreshMLSEligibility(did) }
                .onSuccess {
                    val eligible = sdkManager.spacesStatusFlow.value.eligible
                    _feedback.update {
                        it.copy(
                            statusBanner = if (eligible) {
                                "Encrypted chat enabled."
                            } else {
                                "Server check complete. See details below."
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
                            errorMessage = err.message ?: "Could not check server support. Retry when connected.",
                        )
                    }
                }
        }
    }

    fun enableBackup() {
        viewModelScope.launch(ioDispatcher) {
            runCatching {
                sdkManager.enableLabyrinthBackup()
            }.onSuccess {
                _feedback.update { it.copy(statusBanner = "Encrypted message backup enabled.", errorMessage = null) }
                refreshDevices()
            }.onFailure { err ->
                _feedback.update { it.copy(errorMessage = err.message ?: "Could not enable message backup") }
            }
        }
    }

    fun enrollPasskeyPrf(activityContext: Context) {
        viewModelScope.launch {
            _feedback.update { it.copy(isPasskeyBusy = true, errorMessage = null) }
            try {
                val accountDid = sdkManager.currentDidOrNull()
                    ?: throw IllegalStateException("Sign in to an account before setting up passkey backup.")
                val material = passkeyBridge.registerPasskeyWithPrf(
                    activityContext = activityContext,
                    accountDid = accountDid,
                    displayName = accountDid,
                )
                withContext(ioDispatcher) { sdkManager.registerPasskeyPrf(material.credentialId, material.prfOutput32, accountDid) }
                _feedback.update {
                    it.copy(
                        isPasskeyBusy = false,
                        statusBanner = "Automatic passkey backup is ready.",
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
                        errorMessage = err.message ?: "Passkey backup setup failed",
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
                    ?: throw IllegalStateException("Sign in to an account before restoring with a passkey.")
                val material = passkeyBridge.authenticatePasskeyWithPrf(
                    activityContext = activityContext,
                    accountDid = accountDid,
                )
                withContext(ioDispatcher) { sdkManager.restoreWithPasskeyPrf(material.credentialId, material.prfOutput32, accountDid) }
                _feedback.update {
                    it.copy(
                        isPasskeyBusy = false,
                        statusBanner = "Restored encrypted message history with your passkey.",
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
                        errorMessage = err.message ?: "Passkey restore failed",
                    )
                }
            }
        }
    }

    fun generateRecoveryCode() {
        viewModelScope.launch(ioDispatcher) {
            runCatching { sdkManager.setupRecoveryCode() }
                .onSuccess { code ->
                    _feedback.update {
                        it.copy(
                            statusBanner = if (code != null) "Recovery code generated. Save it somewhere safe." else "Encrypted chat is not active.",
                            errorMessage = null,
                        )
                    }
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "Could not generate recovery code") }
                }
        }
    }

    fun acknowledgeRecoveryNotice(notice: PendingLabyrinthRecoveryNotice) {
        viewModelScope.launch(ioDispatcher) {
            runCatching { sdkManager.acknowledgeRecoveryAttention(notice) }
                .onSuccess {
                    _feedback.update {
                        it.copy(
                            statusBanner = "Recovery code confirmed.",
                            errorMessage = null,
                        )
                    }
                }
                .onFailure { err ->
                    _feedback.update {
                        it.copy(
                            errorMessage = err.message
                                ?: "Could not confirm recovery code. The replacement remains available.",
                        )
                    }
                }
        }
    }

    fun restoreFromRecoveryCode(code: String) {
        val accountDid = sdkManager.currentDidOrNull() ?: return
        viewModelScope.launch(ioDispatcher) {
            runCatching { sdkManager.restoreWithRecoveryCode(code.trim(), accountDid) }
                .onSuccess {
                    _feedback.update {
                        it.copy(
                            statusBanner = "Restored encrypted message history.",
                            errorMessage = null,
                        )
                    }
                    refreshDevices()
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "Could not restore from recovery code") }
                }
        }
    }

    fun startOtcOffer() {
        viewModelScope.launch(ioDispatcher) {
            runCatching { sdkManager.initiateOtcPairing() }
                .onSuccess { offer ->
                    _feedback.update {
                        it.copy(
                            otcFormattedOffer = offer.formattedCode,
                            statusBanner = "Share this 6-digit pairing code with your new device.",
                            errorMessage = null,
                        )
                    }
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "Could not create pairing code") }
                }
        }
    }

    fun completeOtcPairing(code: String) {
        viewModelScope.launch(ioDispatcher) {
            runCatching { sdkManager.completeOtcPairing(code.trim()) }
                .onSuccess {
                    _feedback.update {
                        it.copy(
                            statusBanner = "Device linked successfully.",
                            errorMessage = null,
                        )
                    }
                    refreshDevices()
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "Could not finish linking device") }
                }
        }
    }

    fun startLiveOtcSession(code: String) {
        viewModelScope.launch(ioDispatcher) {
            runCatching { sdkManager.startOtcPairing(code.trim()) }
                .onSuccess { session ->
                    _feedback.update {
                        it.copy(
                            liveOtcSessionId = session.sessionIdHex,
                            statusBanner = "Pairing request started. Approve it on your trusted device.",
                            errorMessage = null,
                        )
                    }
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "Could not start pairing session") }
                }
        }
    }

    fun respondLiveOtcSession(sessionIdHex: String, code: String?) {
        viewModelScope.launch(ioDispatcher) {
            runCatching { sdkManager.respondOtcPairing(sessionIdHex.trim(), code?.trim()) }
                .onSuccess {
                    _feedback.update {
                        it.copy(
                            statusBanner = "Pairing request approved. Finish linking on your new device.",
                            errorMessage = null,
                        )
                    }
                    refreshDevices()
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "Could not approve pairing session") }
                }
        }
    }

    fun approveDevice(deviceId: String) {
        viewModelScope.launch(ioDispatcher) {
            runCatching { sdkManager.approveDevice(deviceId) }
                .onSuccess {
                    _feedback.update {
                        it.copy(
                            statusBanner = "Device approved.",
                            errorMessage = null,
                        )
                    }
                    refreshDevices()
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "Could not approve device") }
                }
        }
    }

    fun verifyAndReindexConversation(conversationId: String) {
        viewModelScope.launch(ioDispatcher) {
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
                    errorMessage = "Cannot remove this device here. Sign out from Account Settings to retire this device.",
                )
            }
            return
        }
        viewModelScope.launch(ioDispatcher) {
            runCatching { sdkManager.revokeDeviceUnified(deviceId) }
                .onSuccess {
                    _feedback.update {
                        it.copy(
                            statusBanner = "Device removed.",
                            errorMessage = null,
                        )
                    }
                    refreshDevices()
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "Could not remove device") }
                }
        }
    }
}

/**
 * `I15`: Non-blocking, dismissible capability gate banner shown ONLY when the user
 * has opted into encrypted chat on an account server that doesn't support it yet.
 * Hidden completely when encrypted chat is off (default) or already eligible.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpacesRequiredBanner(
    status: SpacesEligibilityStatus,
    mlsEnabled: Boolean,
    onOpenLabyrinthSettings: () -> Unit,
    modifier: Modifier = Modifier,
    isDismissed: Boolean = false,
    onDismiss: (() -> Unit)? = null,
) {
    if (!mlsEnabled || status.eligible || isDismissed) return

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("spaces_required_banner"),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = EncryptedChatCopy.eligibilityHeadline(status),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = EncryptedChatCopy.eligibilityMessage(status),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OutlinedButton(
                    onClick = onOpenLabyrinthSettings,
                    shape = CircleShape,
                ) {
                    Text("Encrypted Chat Settings")
                }
                if (onDismiss != null) {
                    TextButton(
                        onClick = onDismiss,
                        shape = CircleShape,
                        modifier = Modifier.testTag("dismiss_spaces_banner"),
                    ) {
                        Text("Dismiss")
                    }
                }
            }
        }
    }
}

@Composable
internal fun LabyrinthRecoveryAttentionCard(
    status: LabyrinthBackupStatus,
    notice: PendingLabyrinthRecoveryNotice?,
    onGenerateReplacement: () -> Unit,
    onAcknowledge: (PendingLabyrinthRecoveryNotice) -> Unit,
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
                "Save Your New Recovery Code",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Text(
                when {
                    notice?.canAcknowledge == true ->
                        "Your previous recovery code no longer works. Save this replacement before continuing."
                    replacementCode != null ->
                        "The replacement code could not be saved safely. Generate a new one before continuing."
                    else ->
                        "The one-time replacement code was not saved. Generate and save a new recovery code before continuing."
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
                    "${notice!!.rekeyedPasskeyCount} passkey backup(s) were rotated. Review your current recovery methods before adding another passkey.",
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
                onClick = { notice?.let(onAcknowledge) },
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
            Text("Server Support", style = MaterialTheme.typography.titleMedium)
            Text(
                text = EncryptedChatCopy.eligibilityHeadline(status),
                style = MaterialTheme.typography.labelLarge,
            )
            Text(EncryptedChatCopy.eligibilityMessage(status), style = MaterialTheme.typography.bodySmall)
            if (mlsEnabled && !status.eligible) {
                OutlinedButton(onClick = onRetry, shape = CircleShape) {
                    Text("Check Again")
                }
            }
        }
    }
}

@Composable
internal fun LabyrinthBackupStatusCard(
    status: LabyrinthBackupStatus,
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
            Text("Encrypted Message Backup", style = MaterialTheme.typography.titleMedium)
            Text(
                "Status: ${if (status.backupEnabled) "Enabled" else "Off"}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "Recovery: ${
                    when {
                        status.recoveryNeedsAttention -> "Needs replacement code"
                        status.hasRecoveryCode && status.hasPasskeyPrf -> "Ready · Code and passkey"
                        status.hasRecoveryCode -> "Ready · Recovery code"
                        status.hasPasskeyPrf -> "Ready · Passkey"
                        else -> "Not set up"
                    }
                }",
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = onEnable, enabled = enabled, shape = CircleShape) {
                Text(if (status.backupEnabled) "Backup Active" else "Enable Message Backup")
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
            Text("Recovery Code", style = MaterialTheme.typography.titleMedium)
            Text(
                "Create a backup code you can store safely to restore your encrypted messages on a new device.",
                style = MaterialTheme.typography.bodySmall,
            )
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
                label = { Text("Enter Recovery Code") },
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

    var recoveryCodeInput by remember { mutableStateOf("") }
    var otcCodeInput by remember { mutableStateOf("") }
    var otcSessionIdInput by remember { mutableStateOf("") }
    var verifyConvoIdInput by remember { mutableStateOf("") }
    var showAdvancedDiagnostics by rememberSaveable { mutableStateOf(false) }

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
                title = { Text("Encrypted Chat & Backup", style = expressiveTopAppBarTitleStyle()) },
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
                            "Enter a 6-digit pairing code from a trusted device, or restore with your passkey or recovery code below.",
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
                        Text("Encrypted Chat", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Off by default. Standard Bluesky DMs always remain active.",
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

            // Unified Message Backup Card (Backup status + Passkey backup + Recovery code)
            Card(
                modifier = Modifier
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
                        Text(
                            "Status: ${if (backupStatus.backupEnabled) "Enabled" else "Off"} · Recovery: ${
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
                            onClick = viewModel::enableBackup,
                            enabled = mlsEnabled && spacesStatus.eligible,
                            shape = CircleShape,
                        ) {
                            Text(if (backupStatus.backupEnabled) "Backup Active" else "Enable Message Backup")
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
                            onClick = viewModel::generateRecoveryCode,
                            enabled = mlsEnabled && spacesStatus.eligible,
                            shape = CircleShape,
                        ) {
                            Text("Generate Recovery Code")
                        }
                        pendingRecoveryNotice?.replacementRecoveryCode?.let { code ->
                            SelectionContainer {
                                Text(code, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                        OutlinedTextField(
                            value = recoveryCodeInput,
                            onValueChange = { recoveryCodeInput = it },
                            label = { Text("Enter Recovery Code") },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedButton(
                            onClick = { viewModel.restoreFromRecoveryCode(recoveryCodeInput) },
                            enabled = mlsEnabled &&
                                !backupStatus.recoveryNeedsAttention &&
                                recoveryCodeInput.isNotBlank(),
                            shape = CircleShape,
                        ) {
                            Text("Restore History from Code")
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
                    Text("Link a New Device", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Show a 6-digit code on a trusted device, then enter it on your new device to link it.",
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
                        label = { Text("Enter 6-Digit Pairing Code") },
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
                }
            }

            if (ownDevices.isNotEmpty() || backupStatus.activeDeviceIds.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Linked Devices", style = MaterialTheme.typography.titleMedium)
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
                                            Text("Remove")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Collapsed Advanced & Diagnostics section (manual pairing + history re-index + technical status)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) {
                                showAdvancedDiagnostics = !showAdvancedDiagnostics
                            }
                            .testTag("advanced_diagnostics_toggle"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Advanced & Diagnostics", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Manual pairing approval, history re-indexing, and technical status.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(
                            imageVector = if (showAdvancedDiagnostics) {
                                Icons.Default.ExpandLess
                            } else {
                                Icons.Default.ExpandMore
                            },
                            contentDescription = if (showAdvancedDiagnostics) {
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

                        Text("Manual Pairing Session Approval", style = MaterialTheme.typography.titleSmall)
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

                        HorizontalDivider()

                        Text("History Verification & Re-Index", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Verify stored encrypted conversation history batches and rebuild the local message index.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
            }
        }
    }
}
