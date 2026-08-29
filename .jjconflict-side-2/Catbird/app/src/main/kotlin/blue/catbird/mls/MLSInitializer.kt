package blue.catbird.mls

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.di.IoDispatcher
import blue.catbird.workers.MLSPushTokenSyncWorker
import blue.catbird.workers.MLSSyncWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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
    private val sessionLifecycle: MLSSessionLifecycle,
    private val syncEngine: MLSSyncEngine,
    private val eventStream: MLSEventStream,
    private val mlsClient: MLSClient,
    @ApplicationContext private val appContext: Context,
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
        val sessionRevision = MLSStorageCoordinator.currentRevision(userDid)
        scope.launch {
            try {
                if (!mlsClient.isInitialized) {
                    val ready = sessionLifecycle.initializeForAuthenticatedUser(userDid, sessionRevision)
                    if (!ready) {
                        Timber.e("MLS init aborted: login-time MLS session did not become ready")
                        return@launch
                    }
                }

                val serverKeyPackageCount = mlsClient.getServerKeyPackageCount()
                if (serverKeyPackageCount == 0u) {
                    Timber.e(
                        "MLS init aborted: device has 0 key packages on server. " +
                            "Sync/rejoin will NOT be started."
                    )
                    return@launch
                }

                syncEngine.start(scope)
                Timber.i("MLS init: sync loop started")

                // Realtime event stream runs in parallel with
                // the polling sync — events trigger immediate sync kicks
                // (syncEngine.triggerSync) so incoming messages surface in
                // ~100ms instead of waiting for the next poll tick. See
                // docs/plans/2026-04-19-mls-event-stream.md.
                eventStream.start(scope)
                Timber.i("MLS init: event stream started")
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
        MLSSyncWorker.cancelPeriodicSync(appContext)
        MLSPushTokenSyncWorker.cancelSync(appContext)
        syncEngine.stop()
        eventStream.stop()
        mlsClient.shutdown()
        Timber.i("MLS shutdown complete (user logged out)")
    }

}
