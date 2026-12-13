package blue.catbird.mls

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.di.IoDispatcher
import blue.catbird.util.InAppBrowser
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class LabyrinthUiFeedback(
    val otcFormattedOffer: String? = null,
    val liveOtcSessionId: String? = null,
    val statusBanner: String? = null,
    val errorMessage: String? = null,
    val isPasskeyBusy: Boolean = false,
    val isStartingOffer: Boolean = false,
    val isStartingLiveSession: Boolean = false,
    val isRespondingOtc: Boolean = false,
    val isCompletingOtc: Boolean = false,
    val isEnablingBackup: Boolean = false,
    val isGeneratingRecoveryCode: Boolean = false,
    val isRestoringRecoveryCode: Boolean = false,
    val isVerifyingHistory: Boolean = false,
)

/**
 * Encodes and parses structured pairing handoff payloads exchanged between
 * a new device and a trusted device via share sheet or clipboard, while
 * preserving raw session-ID hex fallback compatibility.
 */
object PairingPayloadCodec {
    private const val SCHEME_PREFIX = "catbird-pair://v1?"
    private val HEX_REGEX = Regex("^[0-9a-fA-F]{8,128}$")

    data class ParsedPayload(
        val sessionIdHex: String,
        val code: String? = null,
    )

    fun encode(
        sessionIdHex: String,
        code: String? = null,
    ): String {
        val cleanSession = sessionIdHex.trim()
        val cleanCode = code?.filter { it.isDigit() }?.takeIf { it.isNotEmpty() }
        return buildString {
            append(SCHEME_PREFIX)
            append("session=")
            append(cleanSession)
            if (cleanCode != null) {
                append("&code=")
                append(cleanCode)
            }
        }
    }

    fun decode(raw: String?): ParsedPayload? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith(SCHEME_PREFIX)) {
            val query = trimmed.removePrefix(SCHEME_PREFIX)
            var session: String? = null
            var code: String? = null
            query.split('&').forEach { pair ->
                val idx = pair.indexOf('=')
                if (idx > 0) {
                    val key = pair.substring(0, idx).trim()
                    val value = pair.substring(idx + 1).trim()
                    when (key) {
                        "session" -> session = value
                        "code" -> code = value.takeIf { it.isNotBlank() }
                    }
                }
            }
            val validSession = session?.takeIf { HEX_REGEX.matches(it) } ?: return null
            return ParsedPayload(sessionIdHex = validSession, code = code)
        }
        return if (HEX_REGEX.matches(trimmed)) {
            ParsedPayload(sessionIdHex = trimmed, code = null)
        } else {
            null
        }
    }
}

@HiltViewModel
class LabyrinthViewModel
    @Inject
    constructor(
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

        fun requestPermissionsUpgrade(activityContext: Context) {
            val missing =
                (sdkManager.spacesStatusFlow.value.reason as? SpacesUnavailableReason.MissingOAuthScopes)?.missingScopes
                    ?: MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES
            viewModelScope.launch {
                val result = authRepository.beginGatewayScopeUpgrade(missing)
                result
                    .onSuccess { authUrl ->
                        InAppBrowser.openUrl(activityContext, authUrl, useInApp = true)
                    }.onFailure { err ->
                        _feedback.update {
                            it.copy(errorMessage = err.message ?: "Could not start permission request.")
                        }
                    }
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
                                statusBanner =
                                    if (eligible) {
                                        "Encrypted chat enabled."
                                    } else {
                                        "Server check complete. See details below."
                                    },
                                errorMessage = null,
                            )
                        }
                        if (eligible) refreshDevices()
                    }.onFailure { err ->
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
                _feedback.update { it.copy(isEnablingBackup = true, errorMessage = null) }
                try {
                    sdkManager.enableLabyrinthBackup()
                    _feedback.update {
                        it.copy(
                            isEnablingBackup = false,
                            statusBanner = "Encrypted message backup enabled.",
                            errorMessage = null,
                        )
                    }
                    refreshDevices()
                } catch (e: CancellationException) {
                    _feedback.update { it.copy(isEnablingBackup = false) }
                    throw e
                } catch (err: Throwable) {
                    _feedback.update {
                        it.copy(
                            isEnablingBackup = false,
                            errorMessage = err.message ?: "Could not enable message backup",
                        )
                    }
                }
            }
        }

        fun enrollPasskeyPrf(activityContext: Context) {
            viewModelScope.launch {
                _feedback.update { it.copy(isPasskeyBusy = true, errorMessage = null) }
                try {
                    val accountDid =
                        sdkManager.currentDidOrNull()
                            ?: throw IllegalStateException("Sign in to an account before setting up passkey backup.")
                    val material =
                        passkeyBridge.registerPasskeyWithPrf(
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
                    val accountDid =
                        sdkManager.currentDidOrNull()
                            ?: throw IllegalStateException("Sign in to an account before restoring with a passkey.")
                    val material =
                        passkeyBridge.authenticatePasskeyWithPrf(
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
                _feedback.update { it.copy(isGeneratingRecoveryCode = true, errorMessage = null) }
                try {
                    val code = sdkManager.setupRecoveryCode()
                    _feedback.update {
                        it.copy(
                            isGeneratingRecoveryCode = false,
                            statusBanner =
                                if (code !=
                                    null
                                ) {
                                    "Recovery code generated. Save it somewhere safe."
                                } else {
                                    "Encrypted chat is not active."
                                },
                            errorMessage = null,
                        )
                    }
                } catch (e: CancellationException) {
                    _feedback.update { it.copy(isGeneratingRecoveryCode = false) }
                    throw e
                } catch (err: Throwable) {
                    _feedback.update {
                        it.copy(
                            isGeneratingRecoveryCode = false,
                            errorMessage = err.message ?: "Could not generate recovery code",
                        )
                    }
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
                    }.onFailure { err ->
                        _feedback.update {
                            it.copy(
                                errorMessage =
                                    err.message
                                        ?: "Could not confirm recovery code. The replacement remains available.",
                            )
                        }
                    }
            }
        }

        fun restoreFromRecoveryCode(code: String) {
            val accountDid = sdkManager.currentDidOrNull() ?: return
            viewModelScope.launch(ioDispatcher) {
                _feedback.update { it.copy(isRestoringRecoveryCode = true, errorMessage = null) }
                try {
                    sdkManager.restoreWithRecoveryCode(code.trim(), accountDid)
                    _feedback.update {
                        it.copy(
                            isRestoringRecoveryCode = false,
                            statusBanner = "Restored encrypted message history.",
                            errorMessage = null,
                        )
                    }
                    refreshDevices()
                } catch (e: CancellationException) {
                    _feedback.update { it.copy(isRestoringRecoveryCode = false) }
                    throw e
                } catch (err: Throwable) {
                    _feedback.update {
                        it.copy(
                            isRestoringRecoveryCode = false,
                            errorMessage = err.message ?: "Could not restore from recovery code",
                        )
                    }
                }
            }
        }

        fun startOtcOffer() {
            viewModelScope.launch(ioDispatcher) {
                _feedback.update { it.copy(isStartingOffer = true, errorMessage = null) }
                try {
                    val offer = sdkManager.initiateOtcPairing()
                    _feedback.update {
                        it.copy(
                            isStartingOffer = false,
                            otcFormattedOffer = offer.formattedCode,
                            statusBanner = "Share this 6-digit pairing code with your new device.",
                            errorMessage = null,
                        )
                    }
                } catch (e: CancellationException) {
                    _feedback.update { it.copy(isStartingOffer = false) }
                    throw e
                } catch (err: Throwable) {
                    _feedback.update {
                        it.copy(
                            isStartingOffer = false,
                            errorMessage = err.message ?: "Could not create pairing code",
                        )
                    }
                }
            }
        }

        fun completeOtcPairing(
            code: String,
            onPaired: (() -> Unit)? = null,
        ) {
            viewModelScope.launch(ioDispatcher) {
                _feedback.update { it.copy(isCompletingOtc = true, errorMessage = null) }
                try {
                    sdkManager.completeOtcPairing(code.trim())
                    _feedback.update {
                        it.copy(
                            isCompletingOtc = false,
                            statusBanner = "Device linked successfully.",
                            errorMessage = null,
                        )
                    }
                    refreshDevices()
                    onPaired?.invoke()
                } catch (e: CancellationException) {
                    _feedback.update { it.copy(isCompletingOtc = false) }
                    throw e
                } catch (err: Throwable) {
                    _feedback.update {
                        it.copy(
                            isCompletingOtc = false,
                            errorMessage = err.message ?: "Could not finish linking device",
                        )
                    }
                }
            }
        }

        fun startLiveOtcSession(code: String) {
            viewModelScope.launch(ioDispatcher) {
                _feedback.update { it.copy(isStartingLiveSession = true, errorMessage = null) }
                try {
                    val session = sdkManager.startOtcPairing(code.trim())
                    _feedback.update {
                        it.copy(
                            isStartingLiveSession = false,
                            liveOtcSessionId = session.sessionIdHex,
                            statusBanner = "Pairing request started. Share it with your trusted device to approve.",
                            errorMessage = null,
                        )
                    }
                } catch (e: CancellationException) {
                    _feedback.update { it.copy(isStartingLiveSession = false) }
                    throw e
                } catch (err: Throwable) {
                    _feedback.update {
                        it.copy(
                            isStartingLiveSession = false,
                            errorMessage = err.message ?: "Could not start pairing session",
                        )
                    }
                }
            }
        }

        fun respondLiveOtcSession(
            sessionIdHex: String,
            code: String?,
            onApproved: (() -> Unit)? = null,
        ) {
            viewModelScope.launch(ioDispatcher) {
                _feedback.update { it.copy(isRespondingOtc = true, errorMessage = null) }
                try {
                    sdkManager.respondOtcPairing(sessionIdHex.trim(), code?.trim())
                    _feedback.update {
                        it.copy(
                            isRespondingOtc = false,
                            statusBanner = "Pairing request approved. Finish linking on your new device.",
                            errorMessage = null,
                        )
                    }
                    refreshDevices()
                    onApproved?.invoke()
                } catch (e: CancellationException) {
                    _feedback.update { it.copy(isRespondingOtc = false) }
                    throw e
                } catch (err: Throwable) {
                    _feedback.update {
                        it.copy(
                            isRespondingOtc = false,
                            errorMessage = err.message ?: "Could not approve pairing session",
                        )
                    }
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
                    }.onFailure { err ->
                        _feedback.update { it.copy(errorMessage = err.message ?: "Could not approve device") }
                    }
            }
        }

        fun verifyAndReindexConversation(conversationId: String) {
            viewModelScope.launch(ioDispatcher) {
                _feedback.update { it.copy(isVerifyingHistory = true, errorMessage = null) }
                try {
                    val reindexed = sdkManager.verifyAndReindexHistory(conversationId.trim())
                    _feedback.update {
                        it.copy(
                            isVerifyingHistory = false,
                            statusBanner = "Verified and reindexed $reindexed message(s).",
                            errorMessage = null,
                        )
                    }
                } catch (e: CancellationException) {
                    _feedback.update { it.copy(isVerifyingHistory = false) }
                    throw e
                } catch (err: Throwable) {
                    _feedback.update {
                        it.copy(
                            isVerifyingHistory = false,
                            errorMessage = err.message ?: "History verification failed",
                        )
                    }
                }
            }
        }

        fun revokeDevice(deviceId: String) {
            val selfDeviceId = sdkManager.peekCurrentDeviceId()
            val isSelf =
                _ownDevices.value.firstOrNull { it.deviceId == deviceId }?.isCurrentDevice == true ||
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
                    }.onFailure { err ->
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
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("spaces_required_banner"),
        shape = RoundedCornerShape(24.dp),
        colors =
            CardDefaults.cardColors(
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
        modifier =
            modifier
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LabyrinthEligibilityCard(
    status: SpacesEligibilityStatus,
    mlsEnabled: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onGrantPermissions: (() -> Unit)? = null,
) {
    val missingScopes = status.reason is SpacesUnavailableReason.MissingOAuthScopes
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
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (missingScopes && onGrantPermissions != null) {
                        Button(onClick = onGrantPermissions, shape = CircleShape) {
                            Text("Grant Permissions")
                        }
                    }
                    OutlinedButton(onClick = onRetry, shape = CircleShape) {
                        Text("Check Again")
                    }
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
                when {
                    status.archiveEstablished -> "Status: Enabled"
                    status.backupEnabled -> "Status: Awaiting backup setup or recovery"
                    else -> "Status: Off"
                },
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
            Button(onClick = onEnable, enabled = enabled && !status.archiveEstablished, shape = CircleShape) {
                Text(if (status.archiveEstablished) "Backup Active" else "Enable Message Backup")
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

/**
 * Entry point for Settings -> Chat -> Encrypted Chat & Backup and the inbox banner.
 * Opens the unified Encrypted Devices & Backup hub directly on the Recovery & Backup tab.
 */
@Composable
fun LabyrinthBackupScreen(
    onBack: () -> Unit,
    viewModel: LabyrinthViewModel = hiltViewModel(),
    deviceViewModel: blue.catbird.feature.settings.DeviceManagementViewModel = hiltViewModel(),
) {
    blue.catbird.feature.settings.EncryptedDevicesAndBackupHub(
        initialTab = blue.catbird.feature.settings.EncryptedDevicesHubTab.RECOVERY_BACKUP,
        onBack = onBack,
        deviceViewModel = deviceViewModel,
        labyrinthViewModel = viewModel,
    )
}
