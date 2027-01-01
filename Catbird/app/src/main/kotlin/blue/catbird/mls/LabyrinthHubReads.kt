package blue.catbird.mls

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Tab-specific archive reads owned by the encrypted devices screen's view model. */
internal class LabyrinthHubReads(
    private val sdkManager: MlsSdkManager,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
) {
    private val session = sdkManager.deviceSessionRevision
    private val passkeys =
        TabRead<List<PasskeyBundleView>?>(null) {
            sdkManager.listPasskeyBundlesForRpId(LabyrinthPasskeyManager.RP_ID)
        }
    private val pairings = TabRead(emptyList()) { sdkManager.listPendingOtcSessions() }
    val compatiblePasskeyBundles = passkeys.items
    val pendingOtcSessions = pairings.items

    // The view model scope serializes publication and cancellation on Main. Only
    // the native read runs on IO, where it may finish even after a client closes.
    private inner class TabRead<T>(
        private val empty: T,
        private val load: () -> T,
    ) {
        private var owner = session.value
        private var job: Job? = null
        private val value = MutableStateFlow(empty)
        val items = value.asStateFlow()

        init {
            scope.launch {
                session.collect {
                    if (owner != session.value) clear()
                }
            }
        }

        fun refresh() {
            val expected = session.value
            scope.launch {
                if (expected != session.value) return@launch
                clear()
                owner = expected
                job =
                    launch {
                        val result =
                            withContext(ioDispatcher) {
                                runCatching {
                                    if (expected == session.value && sdkManager.clientOrNull() != null) load() else empty
                                }
                            }
                        val error = result.exceptionOrNull()
                        if (error is CancellationException) throw error
                        if (expected == session.value) value.value = result.getOrDefault(empty)
                    }
            }
        }

        fun clear() {
            job?.cancel()
            job = null
            value.value = empty
        }
    }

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

    fun refreshPasskeyBundles() = passkeys.refresh()

    fun refreshPendingOtcSessions() = pairings.refresh()

    fun refreshAfterPairing(onLinked: (() -> Unit)?) {
        // The hub callback fetches the same inventory through its device gateway.
        onLinked?.invoke() ?: refreshDevices()
        refreshPendingOtcSessions()
    }

    fun clear() {
        scope.launch {
            passkeys.clear()
            pairings.clear()
        }
    }
}
