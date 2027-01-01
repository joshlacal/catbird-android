package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.OwnDeviceLifecycleState
import blue.catbird.mls.OwnDeviceSecurityAlert
import blue.catbird.mls.PendingLabyrinthRecoveryNotice
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

data class DeviceManagementDevice(
    val deviceId: String,
    val deviceName: String,
    val mlsDid: String,
    val registeredAt: String?,
    val isCurrentDevice: Boolean = false,
    val status: OwnDeviceLifecycleState = OwnDeviceLifecycleState.ACTIVE,
    val lastActiveAt: String? = null,
    val dormantAt: String? = null,
    val unrecognized: Boolean = false,
    val canRevoke: Boolean = !isCurrentDevice && status != OwnDeviceLifecycleState.REVOKED && status != OwnDeviceLifecycleState.UNKNOWN,
    val canApprove: Boolean = !isCurrentDevice && status == OwnDeviceLifecycleState.PENDING_APPROVAL,
) {
    val requiresSecurityAttention: Boolean
        get() =
            !isCurrentDevice &&
                (
                    unrecognized ||
                        status == OwnDeviceLifecycleState.PDS_ONLY ||
                        status == OwnDeviceLifecycleState.WITNESS_ANOMALY ||
                        status == OwnDeviceLifecycleState.PENDING_APPROVAL
                )
}

data class DeviceManagementRecoveryMethod(
    val vdeviceIdHex: String,
    val mechanism: String,
    val createdAtMs: Long,
    val lastUsedAtMs: Long? = null,
    val staleNow: Boolean = false,
    val revoked: Boolean = false,
    val canRemove: Boolean = !revoked,
)

data class DeviceManagementUiState(
    val isLoading: Boolean = false,
    val isLoadingRecoveryMethods: Boolean = false,
    val recoveryMethodsFailed: Boolean = false,
    val devices: List<DeviceManagementDevice> = emptyList(),
    val recoveryMethods: List<DeviceManagementRecoveryMethod> = emptyList(),
    val securityAlerts: List<OwnDeviceSecurityAlert> = emptyList(),
    val witnessAnomaly: String? = null,
    val removingDeviceId: String? = null,
    val removingRecoveryMethodId: String? = null,
    val approvingDeviceId: String? = null,
    val pendingRecoveryNotice: PendingLabyrinthRecoveryNotice? = null,
    val isGeneratingRecoveryCode: Boolean = false,
    val isAcknowledgingRecovery: Boolean = false,
    val error: String? = null,
)

interface DeviceManagementGateway {
    val deviceSessionRevision: StateFlow<Long>
        get() = MutableStateFlow(0L)

    suspend fun listDevices(): Result<List<DeviceManagementDevice>>

    suspend fun listRecoveryMethods(): Result<List<DeviceManagementRecoveryMethod>> = Result.success(emptyList())

    suspend fun approveDevice(deviceId: String): Result<Unit>

    suspend fun removeDevice(deviceId: String): Result<PendingLabyrinthRecoveryNotice?>

    suspend fun removeRecoveryMethod(vdeviceIdHex: String): Result<PendingLabyrinthRecoveryNotice?> =
        Result.failure(UnsupportedOperationException("Recovery method removal not configured"))

    val recoveryNoticeFlow: StateFlow<PendingLabyrinthRecoveryNotice?>

    val securityAlertsFlow: StateFlow<List<OwnDeviceSecurityAlert>>
        get() = MutableStateFlow(emptyList())

    val witnessAnomalyFlow: StateFlow<String?>
        get() = MutableStateFlow(null)

    suspend fun generateReplacementRecoveryCode(): Result<PendingLabyrinthRecoveryNotice>

    suspend fun acknowledgeRecoveryNotice(expected: PendingLabyrinthRecoveryNotice): Result<Unit>
}

@Singleton
class MlsDeviceManagementGateway
    @Inject
    constructor(
        private val sdkManager: MlsSdkManager,
        private val sessionManager: SessionManager,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : DeviceManagementGateway {
        override val deviceSessionRevision = sdkManager.deviceSessionRevision

        override suspend fun listDevices(): Result<List<DeviceManagementDevice>> =
            withContext(ioDispatcher) {
                runCatching {
                    val did = MlsSdkManager.stripDidFragment(sessionManager.getSession()?.did.orEmpty())
                    sdkManager.fetchOwnDeviceInventory().map { summary ->
                        DeviceManagementDevice(
                            deviceId = summary.deviceId,
                            deviceName =
                                summary.deviceName?.takeIf { it.isNotBlank() }
                                    ?: "Device ${summary.deviceId.takeLast(6)}",
                            mlsDid = if (did.isNotBlank()) "$did#${summary.deviceId}" else summary.deviceId,
                            registeredAt = summary.createdAt,
                            isCurrentDevice = summary.isCurrentDevice,
                            status = summary.status,
                            lastActiveAt = summary.lastActiveAt,
                            dormantAt = summary.dormantAt,
                            unrecognized = summary.unrecognized,
                            canRevoke = summary.canRevoke,
                            canApprove = !summary.isCurrentDevice && summary.status == OwnDeviceLifecycleState.PENDING_APPROVAL,
                        )
                    }
                }.onFailure {
                    Timber.e(it, "DeviceManagement: listDevices failed")
                }
            }

        override suspend fun listRecoveryMethods(): Result<List<DeviceManagementRecoveryMethod>> =
            withContext(ioDispatcher) {
                runCatching {
                    val client = sdkManager.clientOrNull()
                    val methods = sdkManager.listRecoveryMethods()
                    check(sdkManager.clientOrNull() === client) { "Account changed while loading recovery methods" }
                    methods.map { method ->
                        DeviceManagementRecoveryMethod(
                            vdeviceIdHex = method.vdeviceId.joinToString("") { "%02x".format(it) },
                            mechanism = method.mechanism,
                            createdAtMs = method.createdAtMs.toLong(),
                            lastUsedAtMs = method.lastUsedAtMs?.toLong(),
                            staleNow = method.staleNow,
                            revoked = method.revoked,
                            canRemove = !method.revoked,
                        )
                    }
                }.onFailure {
                    Timber.e(it, "DeviceManagement: listRecoveryMethods failed")
                }
            }

        override suspend fun approveDevice(deviceId: String): Result<Unit> =
            withContext(ioDispatcher) {
                runCatching {
                    sdkManager.approveDevice(deviceId)
                }.onFailure {
                    Timber.e(it, "DeviceManagement: approveDevice failed")
                }
            }

        override suspend fun removeDevice(deviceId: String): Result<PendingLabyrinthRecoveryNotice?> =
            withContext(ioDispatcher) {
                runCatching {
                    sdkManager.revokeDeviceUnified(deviceId)
                    sdkManager.pendingRecoveryNoticeFlow.value
                }.onFailure {
                    Timber.e(it, "DeviceManagement: removeDevice failed")
                }
            }

        override suspend fun removeRecoveryMethod(vdeviceIdHex: String): Result<PendingLabyrinthRecoveryNotice?> =
            withContext(ioDispatcher) {
                runCatching {
                    sdkManager.removeRecoveryMethodHex(vdeviceIdHex)
                    sdkManager.pendingRecoveryNoticeFlow.value
                }.onFailure {
                    Timber.e(it, "DeviceManagement: removeRecoveryMethod failed")
                }
            }

        override val recoveryNoticeFlow: StateFlow<PendingLabyrinthRecoveryNotice?> = sdkManager.pendingRecoveryNoticeFlow

        override val securityAlertsFlow: StateFlow<List<OwnDeviceSecurityAlert>> = sdkManager.ownDeviceSecurityAlertsFlow

        override val witnessAnomalyFlow: StateFlow<String?> = sdkManager.witnessAnomalyFlow

        override suspend fun generateReplacementRecoveryCode(): Result<PendingLabyrinthRecoveryNotice> =
            withContext(ioDispatcher) {
                runCatching {
                    checkNotNull(sdkManager.setupRecoveryCode()) {
                        "MLS client must be active before generating a replacement recovery code"
                    }
                    checkNotNull(sdkManager.pendingRecoveryNoticeFlow.value) {
                        "Replacement recovery code was not retained"
                    }
                }.onFailure {
                    Timber.e(it, "DeviceManagement: generateReplacementRecoveryCode failed")
                }
            }

        override suspend fun acknowledgeRecoveryNotice(expected: PendingLabyrinthRecoveryNotice): Result<Unit> =
            withContext(ioDispatcher) {
                runCatching {
                    sdkManager.acknowledgeRecoveryAttention(expected)
                    Unit
                }.onFailure {
                    Timber.e(it, "DeviceManagement: acknowledgeRecoveryNotice failed")
                }
            }
    }

@HiltViewModel
class DeviceManagementViewModel
    @Inject
    constructor(
        private val gateway: DeviceManagementGateway,
    ) : ViewModel() {
        private val _uiState =
            MutableStateFlow(
                DeviceManagementUiState(
                    pendingRecoveryNotice = gateway.recoveryNoticeFlow.value,
                    securityAlerts = gateway.securityAlertsFlow.value,
                    witnessAnomaly = gateway.witnessAnomalyFlow.value,
                ),
            )
        val uiState: StateFlow<DeviceManagementUiState> = _uiState.asStateFlow()

        internal val deviceSessionRevision = gateway.deviceSessionRevision
        private var displayedSession = deviceSessionRevision.value

        private fun resetIfSessionChanged() {
            val current = deviceSessionRevision.value
            if (displayedSession != current) {
                displayedSession = current
                _uiState.value =
                    DeviceManagementUiState(
                        pendingRecoveryNotice = gateway.recoveryNoticeFlow.value,
                        securityAlerts = gateway.securityAlertsFlow.value,
                        witnessAnomaly = gateway.witnessAnomalyFlow.value,
                    )
            }
        }

        init {
            viewModelScope.launch {
                deviceSessionRevision.collect { resetIfSessionChanged() }
            }
            viewModelScope.launch {
                gateway.recoveryNoticeFlow.collect { notice ->
                    _uiState.update { it.copy(pendingRecoveryNotice = notice) }
                }
            }
            viewModelScope.launch {
                gateway.securityAlertsFlow.collect { alerts ->
                    _uiState.update { it.copy(securityAlerts = alerts) }
                }
            }
            viewModelScope.launch {
                gateway.witnessAnomalyFlow.collect { anomaly ->
                    _uiState.update { it.copy(witnessAnomaly = anomaly) }
                }
            }
        }

        fun refresh() {
            val session = deviceSessionRevision.value
            viewModelScope.launch {
                if (session != deviceSessionRevision.value) return@launch
                resetIfSessionChanged()
                if (_uiState.value.isLoading) return@launch
                _uiState.update { it.copy(isLoading = true, error = null) }
                val result = runCatching { gateway.listDevices().getOrThrow() }
                if (session != deviceSessionRevision.value) return@launch
                result
                    .onSuccess { devices ->
                        _uiState.update { state ->
                            state.copy(
                                isLoading = false,
                                devices = devices,
                                securityAlerts = deriveSecurityAlerts(devices, gateway.securityAlertsFlow.value),
                                error = null,
                                pendingRecoveryNotice = gateway.recoveryNoticeFlow.value,
                            )
                        }
                    }.onFailure { error ->
                        _uiState.update { it.copy(isLoading = false, devices = emptyList()) }
                        if (error is CancellationException) throw error
                        Timber.e(error, "Failed to load devices")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = error,
                                fallbackTitle = "Couldn't load devices",
                                fallbackMessage = "We couldn't load your devices right now. Please try again.",
                            )
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                error = mapped.message,
                            )
                        }
                    }
            }
        }

        // Listing recovery methods acquires the native archive lock. Keep this read
        // independent of the device inventory and the security alerts it supplies.
        fun refreshRecoveryMethods() {
            val session = deviceSessionRevision.value
            viewModelScope.launch {
                if (session != deviceSessionRevision.value) return@launch
                resetIfSessionChanged()
                val current = _uiState.value
                if (current.isLoadingRecoveryMethods || current.removingRecoveryMethodId != null) return@launch
                _uiState.update { it.copy(isLoadingRecoveryMethods = true, recoveryMethodsFailed = false, recoveryMethods = emptyList()) }
                val result = runCatching { gateway.listRecoveryMethods().getOrThrow() }
                if (session != deviceSessionRevision.value) return@launch
                val error = result.exceptionOrNull()
                _uiState.update {
                    it.copy(
                        isLoadingRecoveryMethods = false,
                        recoveryMethodsFailed = error != null && error !is CancellationException,
                        recoveryMethods = result.getOrNull().orEmpty(),
                    )
                }
                if (error is CancellationException) throw error
            }
        }

        fun approveDevice(deviceId: String) {
            val target = _uiState.value.devices.firstOrNull { it.deviceId == deviceId }
            if (target?.isCurrentDevice == true) {
                _uiState.update {
                    it.copy(
                        approvingDeviceId = null,
                        error = "Cannot approve this device from itself.",
                    )
                }
                return
            }
            viewModelScope.launch {
                _uiState.update { it.copy(approvingDeviceId = deviceId, error = null) }
                gateway
                    .approveDevice(deviceId)
                    .onSuccess {
                        _uiState.update { state ->
                            val updatedDevices =
                                state.devices.map { dev ->
                                    if (dev.deviceId == deviceId) {
                                        dev.copy(
                                            status = OwnDeviceLifecycleState.ACTIVE,
                                            unrecognized = false,
                                            canApprove = false,
                                        )
                                    } else {
                                        dev
                                    }
                                }
                            state.copy(
                                devices = updatedDevices,
                                securityAlerts =
                                    state.securityAlerts.filterNot {
                                        it.deviceId.equals(deviceId, ignoreCase = true)
                                    },
                                approvingDeviceId = null,
                                error = null,
                            )
                        }
                    }.onFailure { error ->
                        Timber.e(error, "Failed to approve device $deviceId")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = error,
                                fallbackTitle = "Couldn't approve device",
                                fallbackMessage = "We couldn't approve this device right now. Please try again.",
                            )
                        _uiState.update {
                            it.copy(
                                approvingDeviceId = null,
                                error = mapped.message,
                            )
                        }
                    }
            }
        }

        fun removeDevice(deviceId: String) {
            val target = _uiState.value.devices.firstOrNull { it.deviceId == deviceId }
            if (target?.isCurrentDevice == true) {
                _uiState.update {
                    it.copy(
                        removingDeviceId = null,
                        error = "Cannot remove this device here. Sign out from Account Settings to retire this device.",
                    )
                }
                return
            }
            viewModelScope.launch {
                _uiState.update { it.copy(removingDeviceId = deviceId, error = null) }
                gateway
                    .removeDevice(deviceId)
                    .onSuccess {
                        _uiState.update { state ->
                            state.copy(
                                devices = state.devices.filterNot { it.deviceId == deviceId },
                                securityAlerts =
                                    state.securityAlerts.filterNot {
                                        it.deviceId.equals(deviceId, ignoreCase = true)
                                    },
                                removingDeviceId = null,
                                pendingRecoveryNotice = gateway.recoveryNoticeFlow.value,
                                error = null,
                            )
                        }
                    }.onFailure { error ->
                        Timber.e(error, "Failed to remove device $deviceId")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = error,
                                fallbackTitle = "Couldn't remove device",
                                fallbackMessage = "We couldn't remove this device right now. Please try again.",
                            )
                        _uiState.update {
                            it.copy(
                                removingDeviceId = null,
                                pendingRecoveryNotice = gateway.recoveryNoticeFlow.value,
                                error = mapped.message,
                            )
                        }
                    }
            }
        }

        fun removeRecoveryMethod(vdeviceIdHex: String) {
            val normalized = vdeviceIdHex.trim().lowercase()
            viewModelScope.launch {
                _uiState.update { it.copy(removingRecoveryMethodId = normalized, error = null) }
                gateway
                    .removeRecoveryMethod(normalized)
                    .onSuccess {
                        _uiState.update { state ->
                            state.copy(
                                recoveryMethods =
                                    state.recoveryMethods.filterNot {
                                        it.vdeviceIdHex.equals(normalized, ignoreCase = true)
                                    },
                                removingRecoveryMethodId = null,
                                pendingRecoveryNotice = gateway.recoveryNoticeFlow.value,
                                error = null,
                            )
                        }
                    }.onFailure { error ->
                        Timber.e(error, "Failed to remove recovery method $normalized")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = error,
                                fallbackTitle = "Couldn't remove recovery method",
                                fallbackMessage = "We couldn't remove this recovery method right now. Please try again.",
                            )
                        _uiState.update {
                            it.copy(
                                removingRecoveryMethodId = null,
                                pendingRecoveryNotice = gateway.recoveryNoticeFlow.value,
                                error = mapped.message,
                            )
                        }
                    }
            }
        }

        fun generateReplacementRecoveryCode() {
            viewModelScope.launch {
                _uiState.update { it.copy(isGeneratingRecoveryCode = true, error = null) }
                gateway
                    .generateReplacementRecoveryCode()
                    .onSuccess {
                        _uiState.update {
                            it.copy(
                                pendingRecoveryNotice = gateway.recoveryNoticeFlow.value,
                                isGeneratingRecoveryCode = false,
                                error = null,
                            )
                        }
                    }.onFailure { error ->
                        Timber.e(error, "Failed to generate replacement recovery code")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = error,
                                fallbackTitle = "Couldn't generate recovery code",
                                fallbackMessage = "Unable to generate and securely save a replacement recovery code.",
                            )
                        _uiState.update {
                            it.copy(
                                pendingRecoveryNotice = gateway.recoveryNoticeFlow.value,
                                isGeneratingRecoveryCode = false,
                                error = mapped.message,
                            )
                        }
                    }
            }
        }

        fun acknowledgeRecoveryNotice(expected: PendingLabyrinthRecoveryNotice) {
            if (!expected.canAcknowledge || expected != gateway.recoveryNoticeFlow.value) {
                _uiState.update {
                    it.copy(
                        error = "Generate and securely save a fresh recovery code before acknowledging.",
                    )
                }
                return
            }
            viewModelScope.launch {
                _uiState.update { it.copy(isAcknowledgingRecovery = true, error = null) }
                gateway
                    .acknowledgeRecoveryNotice(expected)
                    .onSuccess {
                        _uiState.update {
                            it.copy(
                                pendingRecoveryNotice = null,
                                isAcknowledgingRecovery = false,
                                error = null,
                            )
                        }
                    }.onFailure { error ->
                        Timber.e(error, "Failed to acknowledge recovery notice")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = error,
                                fallbackTitle = "Couldn't acknowledge recovery code",
                                fallbackMessage = "Unable to acknowledge recovery material; it remains securely stored.",
                            )
                        _uiState.update {
                            it.copy(
                                isAcknowledgingRecovery = false,
                                error = mapped.message,
                            )
                        }
                    }
            }
        }

        fun clearError() {
            _uiState.update { it.copy(error = null) }
        }

        private fun deriveSecurityAlerts(
            devices: List<DeviceManagementDevice>,
            sdkAlerts: List<OwnDeviceSecurityAlert>,
        ): List<OwnDeviceSecurityAlert> {
            val byId = LinkedHashMap<String, OwnDeviceSecurityAlert>()
            sdkAlerts.forEach { byId[it.deviceId] = it }
            devices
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
            return byId.values.toList()
        }
    }
