package blue.catbird.di

import javax.inject.Qualifier

/**
 * Qualifier for application-scoped CoroutineScope
 *
 * This scope is tied to the application lifecycle and should be used for
 * operations that need to outlive individual screens or components.
 *
 * Example usage:
 * ```kotlin
 * @Inject @ApplicationScope
 * lateinit var applicationScope: CoroutineScope
 * ```
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

/**
 * Qualifier for IO dispatcher
 *
 * Use for disk operations, database queries, and network requests.
 * This dispatcher is optimized for blocking IO operations.
 *
 * Example usage:
 * ```kotlin
 * @Inject @IoDispatcher
 * lateinit var ioDispatcher: CoroutineDispatcher
 * ```
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher

/**
 * Qualifier for Main dispatcher
 *
 * Use for UI updates and operations that must run on the main thread.
 *
 * Example usage:
 * ```kotlin
 * @Inject @MainDispatcher
 * lateinit var mainDispatcher: CoroutineDispatcher
 * ```
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class MainDispatcher

/**
 * Qualifier for Default dispatcher
 *
 * Use for CPU-intensive work like parsing, sorting, filtering.
 * This dispatcher is optimized for computational tasks.
 *
 * Example usage:
 * ```kotlin
 * @Inject @DefaultDispatcher
 * lateinit var defaultDispatcher: CoroutineDispatcher
 * ```
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class DefaultDispatcher
