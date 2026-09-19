package blue.catbird.mls

import kotlinx.coroutines.asContextElement
import kotlin.coroutines.CoroutineContext

/** Captures the creating runtime, including same-account logout/relogin generations. */
internal class MlsCallbackAccountFence(val owner: String, private val requireCurrent: () -> Unit) {
    fun check() {
        try { requireCurrent() }
        catch (_: IllegalStateException) { throw OrchestratorBridgeException.NotAuthenticated() }
    }
}

internal object MlsCallbackAccountContext {
    private val active = ThreadLocal<MlsCallbackAccountFence?>()
    fun capture(): MlsCallbackAccountFence? = active.get()
    fun coroutineContext(fence: MlsCallbackAccountFence? = active.get()): CoroutineContext = active.asContextElement(fence)
    fun check(owner: String?) {
        active.get()?.let { fence ->
            fence.check()
            if (owner != fence.owner) throw OrchestratorBridgeException.NotAuthenticated()
        }
    }
    fun <T> withFence(fence: MlsCallbackAccountFence, action: () -> T): T {
        val previous = active.get()
        active.set(fence)
        return try { action() } finally { active.set(previous) }
    }
}

/** Kotlin forwarding retains the generated typed exception at the UniFFI boundary. */
internal fun <T> boundMlsCallback(fence: MlsCallbackAccountFence, action: () -> T): T =
    MlsCallbackAccountContext.withFence(fence) {
        fence.check()
        val result = action()
        fence.check()
        result
    }

internal fun <T : Any> accountBoundMlsCallback(type: Class<T>, delegate: T, fence: MlsCallbackAccountFence): T {
    val guarded: Any = when (type) {
        OrchestratorStorageCallback::class.java -> AccountBoundOrchestratorStorageCallback(delegate as OrchestratorStorageCallback, fence)
        OrchestratorApiCallback::class.java -> AccountBoundOrchestratorApiCallback(delegate as OrchestratorApiCallback, fence)
        OrchestratorCredentialCallback::class.java -> AccountBoundOrchestratorCredentialCallback(delegate as OrchestratorCredentialCallback, fence)
        else -> error("Unsupported MLS callback interface")
    }
    return requireNotNull(type.cast(guarded))
}
