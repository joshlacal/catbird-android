package blue.catbird.di

import android.content.Context
import blue.catbird.crypto.KeyStoreManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Singleton

/**
 * Hilt module providing application-level dependencies
 *
 * This module is installed in the SingletonComponent, meaning all provided
 * dependencies will be singletons scoped to the application lifecycle.
 *
 * Provides:
 * - Application Context
 * - Application-scoped CoroutineScope with SupervisorJob
 * - Coroutine dispatchers (Main, IO, Default)
 *
 * The ApplicationScope uses a SupervisorJob so that failure in one child
 * coroutine doesn't cancel the entire scope, which would affect the whole app.
 */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    /**
     * Provides the application Context
     *
     * The @ApplicationContext qualifier ensures we always get the application
     * context, not an activity context, which prevents memory leaks.
     *
     * @param context Application context injected by Hilt
     * @return Application context
     */
    @Provides
    @Singleton
    fun provideApplicationContext(
        @ApplicationContext context: Context
    ): Context = context

    @Provides
    @Singleton
    fun provideKeyStoreManager(
        @ApplicationContext context: Context
    ): KeyStoreManager = KeyStoreManager(context)

    /**
     * Provides application-scoped CoroutineScope
     *
     * This scope:
     * - Uses SupervisorJob to prevent child coroutine failures from canceling the entire scope
     * - Uses Dispatchers.Default as the default dispatcher for computational work
     * - Lives for the entire application lifecycle
     * - Should be used for operations that outlive individual screens
     *
     * Example use cases:
     * - Long-running background tasks
     * - Repository-level operations
     * - Cache management
     *
     * @param defaultDispatcher The default dispatcher for computational work
     * @return Application-scoped CoroutineScope
     */
    @Provides
    @Singleton
    @ApplicationScope
    fun provideApplicationScope(
        @DefaultDispatcher defaultDispatcher: CoroutineDispatcher
    ): CoroutineScope {
        return CoroutineScope(SupervisorJob() + defaultDispatcher)
    }

    /**
     * Provides Main dispatcher for UI operations
     *
     * Use this dispatcher for:
     * - UI updates
     * - LiveData/StateFlow emissions
     * - Any operation that must run on the main thread
     *
     * @return Main dispatcher
     */
    @Provides
    @MainDispatcher
    fun provideMainDispatcher(): CoroutineDispatcher = Dispatchers.Main

    /**
     * Provides IO dispatcher for blocking operations
     *
     * Use this dispatcher for:
     * - Network requests
     * - Database queries
     * - File operations
     * - Any blocking IO operation
     *
     * This dispatcher is backed by a thread pool optimized for blocking IO.
     *
     * @return IO dispatcher
     */
    @Provides
    @IoDispatcher
    fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO

    /**
     * Provides Default dispatcher for CPU-intensive work
     *
     * Use this dispatcher for:
     * - JSON parsing
     * - Data transformation
     * - Sorting/filtering large lists
     * - Cryptographic operations
     * - Any CPU-intensive computation
     *
     * This dispatcher is backed by a thread pool sized to the number of CPU cores.
     *
     * @return Default dispatcher
     */
    @Provides
    @DefaultDispatcher
    fun provideDefaultDispatcher(): CoroutineDispatcher = Dispatchers.Default
}
