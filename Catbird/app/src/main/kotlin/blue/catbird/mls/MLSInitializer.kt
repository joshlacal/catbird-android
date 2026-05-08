package blue.catbird.mls

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.di.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spec §2: MLS Initialization Flow.
 *
 * Observes authentication state and drives the MLS startup sequence:
 * 1. Create MLS context + register device (ensureDeviceRegistered)
 * 2. Replenish key packages if needed
 * 3. Start the periodic sync loop
 * 4. Run an initial full sync
 *
 * Lifecycle-aware: starts on activity resume, stops on activity stop.
 * On logout (auth → Unauthenticated), shuts down MLS and cleans up.
 */
@Singleton
class MLSInitializer @Inject constructor(
    private val authRepository: AuthRepository,
    private val deviceManager: MLSDeviceManager,
    private val keyPackageManager: MLSKeyPackageManager,
    private val syncEngine: MLSSyncEngine,
    private val eventStream: MLSEventStream,
    private val mlsClient: MLSClient,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : DefaultLifecycleObserver {

    private var scope: CoroutineScope? = null
    private var authObserverJob: Job? = null
    private var isRunning = false

    override fun onStart(owner: LifecycleOwner) {
        if (isRunning) return
        isRunning = true

        // P0-1: scope must NOT be Main. MLS work spawned by syncEngine /
        // eventStream / the auth collector below performs HTTP, Room, and
        // synchronous JNI round-trips through MLSPlatformLayer. Putting
        // those on Main caused 500 ms+ frame freezes and 6+ second cold
        // starts on low-end devices (see android-perf-2026-04-27 plan §2.1).
        val newScope = CoroutineScope(SupervisorJob() + ioDispatcher)
        scope = newScope

        authObserverJob = newScope.launch {
            authRepository.authState.collect { state ->
                when (state) {
                    is AuthState.Authenticated -> initializeMLS(state.did, newScope)
                    is AuthState.Unauthenticated -> shutdownMLS()
                    else -> { /* Loading, OAuth, Failed — no action */ }
                }
            }
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        if (!isRunning) return
        isRunning = false

        syncEngine.stop()
        eventStream.stop()
        authObserverJob?.cancel()
        authObserverJob = null
        scope?.cancel()
        scope = null
    }

    private fun initializeMLS(userDid: String, scope: CoroutineScope) {
        if (mlsClient.isInitialized) {
            // Already initialized — just ensure sync and event stream are running
            syncEngine.start(scope)
            eventStream.start(scope)
            return
        }

        scope.launch {
            try {
                Timber.i("MLS init: starting for ${userDid.take(16)}...")

                // Step 1: Create context + register device
                deviceManager.ensureDeviceRegistered(userDid)
                Timber.i("MLS init: device registered")

                // Step 2: Replenish key packages
                keyPackageManager.replenishIfNeeded()
                Timber.i("MLS init: key packages checked")

                // Step 2.5: Verify key packages are actually published on the
                // server before allowing any sync (and therefore any
                // force_rejoin) to fire. Rejoining via External Commit while
                // the device has 0 published key packages produces a "ghost"
                // leaf node that peers can't communicate with — that's the
                // failure mode that previously poisoned shared groups for
                // other clients (iOS auto-reset cascade).
                if (!verifyKeyPackagesPublished()) {
                    Timber.e(
                        "MLS init aborted: device has 0 key packages on server " +
                            "after replenish. Sync/rejoin will NOT be started. " +
                            "User should re-register the device."
                    )
                    return@launch
                }

                // Step 3: Start sync loop
                syncEngine.start(scope)
                Timber.i("MLS init: sync loop started")

                // Step 4: Start realtime event stream. Runs in parallel with
                // the polling sync — events trigger immediate sync kicks
                // (syncEngine.triggerSync) so incoming messages surface in
                // ~100ms instead of waiting for the next poll tick. See
                // docs/plans/2026-04-19-mls-event-stream.md.
                eventStream.start(scope)
                Timber.i("MLS init: event stream started")

                // Step 5: Initial full sync
                syncEngine.syncWithServer(fullSync = true)
                Timber.i("MLS init: initial full sync complete")
            } catch (e: DeviceLimitReachedException) {
                Timber.e(e, "MLS init failed: device limit reached")
                // UI will show error via conversation state
            } catch (e: Exception) {
                Timber.e(e, "MLS init failed")
                // Non-fatal — sync loop will retry
            }
        }
    }

    private fun shutdownMLS() {
        syncEngine.stop()
        eventStream.stop()
        mlsClient.shutdown()
        Timber.i("MLS shutdown complete (user logged out)")
    }

    /**
     * Returns true if the device's user has at least one key package on the
     * server. Polls the server up to 3 times with a 1-second delay; the
     * orchestrator publishes key packages asynchronously during
     * `replenishIfNeeded`, so the initial query may race ahead of the
     * publish HTTP roundtrip.
     */
    private suspend fun verifyKeyPackagesPublished(): Boolean = withContext(ioDispatcher) {
        repeat(3) { attempt ->
            val count = mlsClient.getServerKeyPackageCount()
            if (count > 0u) {
                Timber.i("MLS init: verified $count key packages published (attempt ${attempt + 1})")
                return@withContext true
            }
            Timber.w("MLS init: 0 key packages on server, attempt ${attempt + 1}/3")
            if (attempt < 2) delay(1_000L)
        }
        false
    }
}
