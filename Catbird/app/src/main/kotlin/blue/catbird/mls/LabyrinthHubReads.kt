package blue.catbird.mls

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Tab-specific archive reads owned by the encrypted devices screen's view model. */
internal class LabyrinthHubReads(
    private val sdkManager: MlsSdkManager,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
) {
    private val _compatiblePasskeyBundles = MutableStateFlow<List<PasskeyBundleView>?>(null)
    val compatiblePasskeyBundles: StateFlow<List<PasskeyBundleView>?> = _compatiblePasskeyBundles.asStateFlow()

    private val _pendingOtcSessions = MutableStateFlow<List<PendingOtcSessionInfo>>(emptyList())
    val pendingOtcSessions: StateFlow<List<PendingOtcSessionInfo>> = _pendingOtcSessions.asStateFlow()

    fun refreshDevices() {
        scope.launch(ioDispatcher) {
            // This also refreshes Labyrinth status and the shared inventory flow.
            runCatching { sdkManager.fetchOwnDeviceInventory() }
        }
    }

    fun refreshAfterRecoveryChange() {
        refreshDevices()
        refreshPasskeyBundles()
    }

    fun refreshPasskeyBundles() {
        scope.launch(ioDispatcher) {
            val client = sdkManager.clientOrNull() ?: return@launch
            runCatching {
                sdkManager.listPasskeyBundlesForRpId(LabyrinthPasskeyManager.RP_ID)
            }.onSuccess { bundles ->
                if (sdkManager.clientOrNull() === client) _compatiblePasskeyBundles.value = bundles
            }
        }
    }

    fun refreshPendingOtcSessions() {
        scope.launch(ioDispatcher) {
            val client = sdkManager.clientOrNull() ?: return@launch
            runCatching {
                sdkManager.listPendingOtcSessions()
            }.onSuccess { sessions ->
                if (sdkManager.clientOrNull() === client) _pendingOtcSessions.value = sessions
            }
        }
    }

    fun refreshAfterPairing(onLinked: (() -> Unit)?) {
        // The hub callback fetches the same inventory through its device gateway.
        onLinked?.invoke() ?: refreshDevices()
        refreshPendingOtcSessions()
    }

    fun clear() {
        _compatiblePasskeyBundles.value = null
        _pendingOtcSessions.value = emptyList()
    }
}
