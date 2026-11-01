package blue.catbird.mls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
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
)

@HiltViewModel
class LabyrinthViewModel @Inject constructor(
    private val sdkManager: MlsSdkManager,
) : ViewModel() {

    val mlsEnabled: StateFlow<Boolean> = sdkManager.mlsEnabledFlow
    val spacesStatus: StateFlow<SpacesEligibilityStatus> = sdkManager.spacesStatusFlow
    val backupStatus: StateFlow<LabyrinthBackupStatus> = sdkManager.labyrinthStatusFlow

    private val _feedback = MutableStateFlow(LabyrinthUiFeedback())
    val feedback: StateFlow<LabyrinthUiFeedback> = _feedback.asStateFlow()

    fun setMlsOptIn(enabled: Boolean) {
        sdkManager.setMlsChatEnabled(enabled)
        _feedback.update {
            it.copy(
                statusBanner = if (enabled) "Encrypted Spaces Chat enabled." else "Encrypted Spaces Chat turned off.",
                errorMessage = null,
            )
        }
    }

    fun enableBackup(mailboxSpaceUri: String) {
        viewModelScope.launch {
            runCatching {
                val uri = mailboxSpaceUri.trim().ifBlank { "at://self/com.atproto.space.mailbox/labyrinth" }
                sdkManager.enableLabyrinthBackup(uri)
            }.onSuccess {
                _feedback.update { it.copy(statusBanner = "Labyrinth encrypted backup enabled.", errorMessage = null) }
            }.onFailure { err ->
                _feedback.update { it.copy(errorMessage = err.message ?: "Failed to enable Labyrinth backup") }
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
                }
                .onFailure { err ->
                    _feedback.update { it.copy(errorMessage = err.message ?: "OTC pairing failed") }
                }
        }
    }

    fun revokeDevice(deviceId: String) {
        viewModelScope.launch {
            runCatching { sdkManager.revokeLabyrinthDevice(deviceId) }
                .onSuccess { epoch ->
                    _feedback.update {
                        it.copy(
                            statusBanner = "Revoked device $deviceId (Labyrinth epoch $epoch).",
                            errorMessage = null,
                        )
                    }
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
            OutlinedButton(onClick = onOpenLabyrinthSettings) {
                Text(if (!mlsEnabled) "Manage Spaces & Backup" else "View Spaces Status")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabyrinthBackupScreen(
    onBack: () -> Unit,
    viewModel: LabyrinthViewModel = hiltViewModel(),
) {
    val mlsEnabled by viewModel.mlsEnabled.collectAsState()
    val spacesStatus by viewModel.spacesStatus.collectAsState()
    val backupStatus by viewModel.backupStatus.collectAsState()
    val feedback by viewModel.feedback.collectAsState()

    var mailboxUriInput by remember { mutableStateOf("") }
    var recoveryCodeInput by remember { mutableStateOf("") }
    var otcCodeInput by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Spaces & Labyrinth Backup") },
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
            Card(modifier = Modifier.fillMaxWidth()) {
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

            Card(modifier = Modifier.fillMaxWidth()) {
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
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(msg, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }

            feedback.errorMessage?.let { err ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        err,
                        modifier = Modifier.padding(12.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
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
                        singleLine = true,
                    )
                    Button(
                        onClick = { viewModel.enableBackup(mailboxUriInput) },
                        enabled = mlsEnabled && spacesStatus.eligible,
                    ) {
                        Text("Enable Labyrinth Backup")
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("40-Character GF(32) Recovery Code", style = MaterialTheme.typography.titleMedium)
                    Button(
                        onClick = viewModel::generateRecoveryCode,
                        enabled = mlsEnabled && spacesStatus.eligible,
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
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = { viewModel.restoreFromRecoveryCode(recoveryCodeInput) },
                        enabled = mlsEnabled && recoveryCodeInput.isNotBlank(),
                    ) {
                        Text("Restore History from Code")
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("6-Digit Hybrid PQ OTC Device Pairing", style = MaterialTheme.typography.titleMedium)
                    Button(
                        onClick = viewModel::startOtcOffer,
                        enabled = mlsEnabled && spacesStatus.eligible,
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
                        singleLine = true,
                    )
                    OutlinedButton(
                        onClick = { viewModel.completeOtcPairing(otcCodeInput) },
                        enabled = mlsEnabled && otcCodeInput.isNotBlank(),
                    ) {
                        Text("Pair Device")
                    }
                }
            }

            if (backupStatus.activeDeviceIds.isNotEmpty()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Active Labyrinth Devices", style = MaterialTheme.typography.titleMedium)
                        backupStatus.activeDeviceIds.forEach { deviceId ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(deviceId, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                                OutlinedButton(onClick = { viewModel.revokeDevice(deviceId) }) {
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
