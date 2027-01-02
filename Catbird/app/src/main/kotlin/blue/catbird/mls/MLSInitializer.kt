package blue.catbird.mls

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.di.IoDispatcher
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
 * Clean-slate lifecycle observer driving `I9` foreground/background transitions
 * (`resumeFromBackground()` / `prepareForBackground()`) and `ctl #2` opt-in gated
 * SDK startup.
 */
@Singleton
class MLSInitializer
    @Inject
    constructor(
        private val authRepository: AuthRepository,
        private val sdkManager: MlsSdkManager,
        @ApplicationContext private val appContext: Context,
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : DefaultLifecycleObserver {
        private val transitionScope = CoroutineScope(SupervisorJob() + ioDispatcher)
        private var transitionJob: Job? = null
        private var scope: CoroutineScope? = null
        private var authObserverJob: Job? = null

        @Volatile
        private var isRunning = false

        override fun onStart(owner: LifecycleOwner) {
            if (isRunning) return
            isRunning = true
            sdkManager.onAppForegroundChanged(true)

            val previousTransition = transitionJob
            transitionJob =
                transitionScope.launch {
                    previousTransition?.join()
                    sdkManager.ensurePreCutoverWipeOnce()
                    if (isRunning) {
                        sdkManager.onAppForegroundChanged(true)
                        if (sdkManager.isMlsChatEnabled()) {
                            sdkManager.resumeFromBackground()
                        }
                    }
                }

            val newScope = CoroutineScope(SupervisorJob() + ioDispatcher)
            scope = newScope

            authObserverJob =
                newScope.launch {
                    authRepository.authState.collect { state ->
                        when (state) {
                            is AuthState.Authenticated -> {
                                if (!MlsSdkManager.canonicalDidEquals(sdkManager.currentDidOrNull(), state.did)) {
                                    authRepository.refreshMLSEligibility(state.did)
                                }
                            }
                            is AuthState.Unauthenticated -> {
                                MLSSyncWorker.cancelPeriodicSync(appContext)
                                sdkManager.closeActiveClient()
                                Timber.i("MLS shutdown complete (user logged out)")
                            }
                            else -> Unit
                        }
                    }
                }
        }

        override fun onStop(owner: LifecycleOwner) {
            if (!isRunning) return
            isRunning = false

            val jobToCancel = authObserverJob
            val scopeToCancel = scope
            authObserverJob = null
            scope = null
            jobToCancel?.cancel()

            val previousTransition = transitionJob
            transitionJob =
                transitionScope.launch {
                    previousTransition?.join()
                    jobToCancel?.join()
                    scopeToCancel?.cancel()
                    if (!isRunning) {
                        sdkManager.onAppForegroundChanged(false)
                    }
                    sdkManager.prepareForBackground()
                }
        }
    }
