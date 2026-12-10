package blue.catbird.data.lifecycle

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import blue.catbird.di.ApplicationScope
import blue.catbird.di.MainDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether the app process is in the foreground (any activity started).
 *
 * Background-throttled singletons read this instead of registering their own
 * [ProcessLifecycleOwner] observers: observer registration must happen on the main
 * thread, and doing it from an IO/Default dispatcher throws and silently disables
 * any background backoff.
 */
interface AppForegroundState {
    val isForegrounded: StateFlow<Boolean>
}

/** In-memory implementation for JVM tests and as a safe default. */
class MutableAppForegroundState(
    initial: Boolean = true,
) : AppForegroundState {
    private val state = MutableStateFlow(initial)
    override val isForegrounded: StateFlow<Boolean> = state.asStateFlow()

    fun set(foregrounded: Boolean) {
        state.value = foregrounded
    }
}

/**
 * Process-wide [AppForegroundState] backed by [ProcessLifecycleOwner]. Registers its one
 * observer on [MainDispatcher]; [lifecycleProvider] exists so tests can pass a
 * main-thread-enforcing LifecycleRegistry.
 */
@Singleton
class ProcessAppForegroundState internal constructor(
    scope: CoroutineScope,
    mainDispatcher: CoroutineDispatcher,
    lifecycleProvider: () -> Lifecycle,
) : AppForegroundState {
    @Inject
    constructor(
        @ApplicationScope scope: CoroutineScope,
        @MainDispatcher mainDispatcher: CoroutineDispatcher,
    ) : this(scope, mainDispatcher, { ProcessLifecycleOwner.get().lifecycle })

    private val state = MutableStateFlow(true)
    override val isForegrounded: StateFlow<Boolean> = state.asStateFlow()

    init {
        scope.launch(mainDispatcher) {
            try {
                lifecycleProvider().addObserver(
                    object : DefaultLifecycleObserver {
                        override fun onStart(owner: LifecycleOwner) {
                            state.value = true
                        }

                        override fun onStop(owner: LifecycleOwner) {
                            state.value = false
                        }
                    },
                )
            } catch (e: IllegalStateException) {
                Timber.w(e, "AppForegroundState: lifecycle observer registration failed")
            }
        }
    }
}
