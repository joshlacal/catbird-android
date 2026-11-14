package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.di.IoDispatcher
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.OwnDeviceLifecycleState
import dagger.hilt.android.lifecycle.HiltViewModel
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
    val availablePackageCount: Int = 0,
    val canRevoke: Boolean = !isCurrentDevice && status != OwnDeviceLifecycleState.REVOKED,
    val canApprove: Boolean = !isCurrentDevice && status == OwnDeviceLifecycleState.PENDING_APPROVAL,
)

data class DeviceManagementUiState(
    val isLoading: Boolean = false,
    val devices: List<DeviceManagementDevice> = emptyList(),
    val removingDeviceId: String? = null,
    val approvingDeviceId: String? = null,
    val error: String? = null,
)

interface DeviceManagementGateway {
    suspend fun listDevices(): Result<List<DeviceManagementDevice>>
    suspend fun approveDevice(deviceId: String): Result<Unit>
    suspend fun removeDevice(deviceId: String): Result<Unit>
}

@Singleton
class MlsDeviceManagementGateway @Inject constructor(
    private val sdkManager: MlsSdkManager,
    private val sessionManager: SessionManager,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : DeviceManagementGateway {

    override suspend fun listDevices(): Result<List<DeviceManagementDevice>> =
        withContext(ioDispatcher) {
            runCatching {
                sdkManager.refreshLabyrinthStatus()
                val did = MlsSdkManager.stripDidFragment(sessionManager.getSession()?.did.orEmpty())
                sdkManager.fetchOwnDeviceInventory().map { summary ->
                    DeviceManagementDevice(
                        deviceId = summary.deviceId,
                        deviceName = summary.deviceName?.takeIf { it.isNotBlank() }
                            ?: "Device ${summary.deviceId.takeLast(6)}",
                        mlsDid = if (did.isNotBlank()) "$did#${summary.deviceId}" else summary.deviceId,
                        registeredAt = summary.createdAt,
                        isCurrentDevice = summary.isCurrentDevice,
                        status = summary.status,
                        lastActiveAt = summary.lastActiveAt,
                        dormantAt = summary.dormantAt,
                        availablePackageCount = summary.availablePackageCount,
                        canRevoke = !summary.isCurrentDevice && summary.status != OwnDeviceLifecycleState.REVOKED,
                        canApprove = !summary.isCurrentDevice && summary.status == OwnDeviceLifecycleState.PENDING_APPROVAL,
                    )
                }
            }.onFailure {
                Timber.e(it, "DeviceManagement: listDevices failed")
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

    override suspend fun removeDevice(deviceId: String): Result<Unit> =
        withContext(ioDispatcher) {
            runCatching {
                sdkManager.revokeDeviceUnified(deviceId)
                Unit
            }.onFailure {
                Timber.e(it, "DeviceManagement: removeDevice failed")
            }
        }
}

@HiltViewModel
class DeviceManagementViewModel @Inject constructor(
    private val gateway: DeviceManagementGateway,
) : ViewModel() {
    private val _uiState = MutableStateFlow(DeviceManagementUiState())
    val uiState: StateFlow<DeviceManagementUiState> = _uiState.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            gateway.listDevices()
                .onSuccess { devices ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            devices = devices,
                            error = null,
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = error.message ?: "Unable to load devices",
                        )
                    }
                }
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
            gateway.approveDevice(deviceId)
                .onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            devices = state.devices.map { dev ->
                                if (dev.deviceId == deviceId) {
                                    dev.copy(
                                        status = OwnDeviceLifecycleState.ACTIVE,
                                        canApprove = false,
                                    )
                                } else {
                                    dev
                                }
                            },
                            approvingDeviceId = null,
                            error = null,
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            approvingDeviceId = null,
                            error = error.message ?: "Unable to approve device",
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
            gateway.removeDevice(deviceId)
                .onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            devices = state.devices.filterNot { it.deviceId == deviceId },
                            removingDeviceId = null,
                            error = null,
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            removingDeviceId = null,
                            error = error.message ?: "Unable to remove device",
                        )
                    }
                }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }
}
