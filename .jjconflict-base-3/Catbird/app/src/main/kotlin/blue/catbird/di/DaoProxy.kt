package blue.catbird.di

import blue.catbird.data.local.db.MLSDatabase
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.UndeclaredThrowableException
import java.lang.reflect.Proxy

/**
 * Creates a dynamic delegating proxy for a Room DAO interface [T].
 *
 * Every method invocation dynamically evaluates [getDao] against the current [MLSDatabase]
 * resolved by [CurrentMlsDatabase.require()] at runtime. This eliminates stale DAO references
 * and prevents cross-tenant data leakage across account switching.
 */
inline fun <reified T : Any> createDaoProxy(
    currentDb: CurrentMlsDatabase,
    crossinline getDao: MLSDatabase.() -> T,
): T {
    val clazz = T::class.java
    val handler = InvocationHandler { proxy, method: Method, args: Array<out Any?>? ->
        when (method.name) {
            "equals" -> proxy === args?.getOrNull(0)
            "hashCode" -> System.identityHashCode(proxy)
            "toString" -> "DynamicDaoProxy<${clazz.simpleName}>"
            else -> {
                try {
                    val target = currentDb.require().getDao()
                    if (args == null) {
                        method.invoke(target)
                    } else {
                        method.invoke(target, *args)
                    }
                } catch (e: InvocationTargetException) {
                    throw e.targetException ?: e
                } catch (e: UndeclaredThrowableException) {
                    throw e.undeclaredThrowable ?: e
                }
            }
        }
    }
    return Proxy.newProxyInstance(
        clazz.classLoader,
        arrayOf(clazz),
        handler,
    ) as T
}
