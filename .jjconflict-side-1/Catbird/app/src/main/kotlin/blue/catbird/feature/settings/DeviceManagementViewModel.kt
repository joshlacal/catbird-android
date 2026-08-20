package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.di.IoDispatcher
import blue.catbird.data.auth.SessionManager
import blue.catbird.mls.FfiDeviceInfo
import blue.catbird.mls.MLSPlatformLayer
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
)

data class DeviceManagementUiState(
    val isLoading: Boolean = false,
    val devices: List<DeviceManagementDevice> = emptyList(),
    val removingDeviceId: String? = null,
    val error: String? = null,
)

interface DeviceManagementGateway {
    suspend fun listDevices(): Result<List<DeviceManagementDevice>>
    suspend fun removeDevice(deviceId: String): Result<Unit>
}

@Singleton
class MlsDeviceManagementGateway @Inject constructor(
    private val mlsPlatformLayer: MLSPlatformLayer,
    private val sessionManager: SessionManager,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : DeviceManagementGateway {

    override suspend fun listDevices(): Result<List<DeviceManagementDevice>> =
        withContext(ioDispatcher) {
            runCatching {
                val actorDid = requireNotNull(sessionManager.getSession()?.did) {
                    "Account session is unavailable"
                }
                val actorDeviceId = mlsPlatformLayer.getDeviceUuid(actorDid)
                    ?.takeIf { it.isNotBlank() }
                    ?: error("MLS device is not enrolled")
                mlsPlatformLayer.listDevices(actorDeviceId).map { it.toDeviceManagementDevice() }
            }.onFailure {
                Timber.e(it, "DeviceManagement: listDevices failed")
            }
        }

    override suspend fun removeDevice(deviceId: String): Result<Unit> =
        withContext(ioDispatcher) {
            runCatching {
                mlsPlatformLayer.removeDevice(deviceId)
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

    fun removeDevice(deviceId: String) {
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

private fun FfiDeviceInfo.toDeviceManagementDevice(): DeviceManagementDevice {
    val fallbackName = when {
        deviceUuid.isNotBlank() -> "Device ${deviceUuid.takeLast(6)}"
        deviceId.isNotBlank() -> "Device ${deviceId.takeLast(6)}"
        else -> "Registered device"
    }
    return DeviceManagementDevice(
        deviceId = deviceId,
        deviceName = fallbackName,
        mlsDid = mlsDid,
        registeredAt = createdAt,
    )
}
