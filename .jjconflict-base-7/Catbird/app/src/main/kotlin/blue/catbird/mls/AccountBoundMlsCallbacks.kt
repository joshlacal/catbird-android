package blue.catbird.mls

import kotlinx.coroutines.asContextElement
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import kotlin.coroutines.CoroutineContext

/** Captures the creating runtime, including same-account logout/relogin generations. */
internal class MlsCallbackAccountFence(val owner: String, private val requireCurrent: () -> Unit) {
    fun check() = requireCurrent()
}

internal object MlsCallbackAccountContext {
    private val active = ThreadLocal<MlsCallbackAccountFence?>()
    fun capture(): MlsCallbackAccountFence? = active.get()
    fun coroutineContext(): CoroutineContext = active.asContextElement(active.get())
    fun check(owner: String?) {
        active.get()?.let { fence ->
            fence.check()
            check(owner == fence.owner) { "MLS callback account changed" }
        }
    }
    fun <T> withFence(fence: MlsCallbackAccountFence, action: () -> T): T {
        val previous = active.get()
        active.set(fence)
        return try { action() } finally { active.set(previous) }
    }
}

/** Generated interfaces remain untouched; every delegated call carries the creating runtime fence. */
internal fun <T : Any> accountBoundMlsCallback(type: Class<T>, delegate: T, fence: MlsCallbackAccountFence): T {
    val proxy = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { instance, method, args ->
        if (method.declaringClass == Any::class.java) {
            when (method.name) {
                "hashCode" -> System.identityHashCode(instance)
                "equals" -> instance === args?.firstOrNull()
                "toString" -> "AccountBoundMlsCallback(${type.simpleName})"
                else -> error("Unexpected Object method")
            }
        } else MlsCallbackAccountContext.withFence(fence) {
            fence.check()
            val result = try { method.invoke(delegate, *(args ?: emptyArray())) }
                catch (error: InvocationTargetException) { throw error.targetException }
            fence.check()
            result
        }
    }
    return type.cast(proxy)
}
