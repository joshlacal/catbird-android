package blue.catbird.di

import android.content.Context
import blue.catbird.crypto.KeyStoreManager
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.dao.*
import blue.catbird.mls.MLSStorageCoordinator
import blue.catbird.mls.MLSStorageGeneration
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Hilt module providing database-related dependencies
 *
 * This module is installed in the SingletonComponent, meaning all provided
 * dependencies will be singletons scoped to the application lifecycle.
 *
 * Provides:
 * - MLSDatabase: Room database with SQLCipher encryption
 * - DAOs: Data Access Objects for each entity
 *
 * Important Note: Database Initialization Challenge
 * ================================================
 * The MLSDatabase requires a userDID parameter to create a per-user database.
 * However, the user is not authenticated at app startup, which creates a
 * chicken-and-egg problem for dependency injection.
 *
 * Possible Solutions:
 *
 * 1. Lazy Initialization (RECOMMENDED)
 *    - Provide a DatabaseProvider that creates the database on first access
 *    - Requires the calling code to provide userDID when first accessing DB
 *    - Pattern: `databaseProvider.getDatabase(userDID)`
 *
 * 2. User-Scoped Component
 *    - Create a custom Hilt component scoped to authenticated user session
 *    - Database is created when user logs in, destroyed on logout
 *    - More complex but cleaner separation
 *
 * 3. Nullable Database with Late Init
 *    - Provide a nullable database that's initialized after login
 *    - ViewModels check for null and handle accordingly
 *    - Simpler but requires null checks everywhere
 *
 * Current Implementation: Lazy Provider Pattern (Option 1)
 * This allows us to defer database creation until we have a userDID.
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    /**
     * Provides DatabaseProvider for lazy database initialization
     *
     * The DatabaseProvider holds application context and creates database
     * instances on demand when a userDID is available. This solves the
     * problem of needing userDID before dependency injection can provide
     * the database.
     *
     * Usage in ViewModels:
     * ```kotlin
     * @Inject lateinit var databaseProvider: DatabaseProvider
     *
     * fun onUserAuthenticated(userDID: String) {
     *     val database = databaseProvider.getDatabase(userDID)
     *     // Use database...
     * }
     * ```
     *
     * @param context Application context
     * @return DatabaseProvider for lazy initialization
     */
    @Provides
    @Singleton
    fun provideDatabaseProvider(
        @ApplicationContext context: Context
    ): DatabaseProvider {
        return DatabaseProvider(context)
    }

    /**
     * Provides MLSDatabase singleton
     *
     * WARNING: This provider assumes a userDID is available. For most apps,
     * you should use DatabaseProvider instead for lazy initialization.
     *
     * This is provided for cases where:
     * - You have a default/test user
     * - You're using a user-scoped component
     * - You have another way to ensure userDID is available
     *
     * If userDID is not available at startup, this will fail.
     *
     * TODO: Replace with user-scoped component or use DatabaseProvider
     *
     * @param context Application context
     * @param userSession Current user session (provides userDID)
     * @return Singleton MLSDatabase instance
     */
    @Provides
    fun provideMLSDatabase(currentDb: CurrentMlsDatabase): MLSDatabase {
        return currentDb.require()
    }

    @Provides
    fun provideConversationDao(currentDb: CurrentMlsDatabase): ConversationDao {
        return createDaoProxy(currentDb) { conversationDao() }
    }

    @Provides
    fun provideConversationAliasDao(currentDb: CurrentMlsDatabase): ConversationAliasDao {
        return createDaoProxy(currentDb) { conversationAliasDao() }
    }

    @Provides
    fun provideMessageDao(currentDb: CurrentMlsDatabase): MessageDao {
        return createDaoProxy(currentDb) { messageDao() }
    }

    @Provides
    fun provideMemberDao(currentDb: CurrentMlsDatabase): MemberDao {
        return createDaoProxy(currentDb) { memberDao() }
    }

    @Provides
    fun provideEpochKeyDao(currentDb: CurrentMlsDatabase): EpochKeyDao {
        return createDaoProxy(currentDb) { epochKeyDao() }
    }

    @Provides
    fun providePendingMessageDao(currentDb: CurrentMlsDatabase): PendingMessageDao {
        return createDaoProxy(currentDb) { pendingMessageDao() }
    }

    @Provides
    fun provideReactionDao(currentDb: CurrentMlsDatabase): ReactionDao {
        return createDaoProxy(currentDb) { reactionDao() }
    }

    @Provides
    fun provideOwnCommitDao(currentDb: CurrentMlsDatabase): OwnCommitDao {
        return createDaoProxy(currentDb) { ownCommitDao() }
    }

    @Provides
    fun provideMembershipEventDao(currentDb: CurrentMlsDatabase): MembershipEventDao {
        return createDaoProxy(currentDb) { membershipEventDao() }
    }

    @Provides
    fun provideRecoveryStateDao(currentDb: CurrentMlsDatabase): RecoveryStateDao {
        return createDaoProxy(currentDb) { recoveryStateDao() }
    }

    @Provides
    fun provideBlueskyConversationDao(currentDb: CurrentMlsDatabase): BlueskyConversationDao {
        return createDaoProxy(currentDb) { blueskyConversationDao() }
    }

    @Provides
    fun provideSequencerReceiptDao(currentDb: CurrentMlsDatabase): SequencerReceiptDao {
        return createDaoProxy(currentDb) { sequencerReceiptDao() }
    }

    @Provides
    @Singleton
    fun provideAppDatabase(
        @ApplicationContext context: Context
    ): blue.catbird.data.local.db.AppDatabase {
        return blue.catbird.data.local.db.AppDatabase.buildDatabase(context)
    }

    @Provides
    @Singleton
    fun provideCachedPostDao(database: blue.catbird.data.local.db.AppDatabase): blue.catbird.data.local.dao.CachedPostDao {
        return database.cachedPostDao()
    }

    @Provides
    @Singleton
    fun provideFeedCursorDao(database: blue.catbird.data.local.db.AppDatabase): blue.catbird.data.local.dao.FeedCursorDao {
        return database.feedCursorDao()
    }

    @Provides
    @Singleton
    fun provideOutboxDao(database: blue.catbird.data.local.db.AppDatabase): blue.catbird.data.local.dao.OutboxDao {
        return database.outboxDao()
    }

    @Provides
    @Singleton
    fun providePreferencesCacheDao(database: blue.catbird.data.local.db.AppDatabase): blue.catbird.data.local.dao.PreferencesCacheDao {
        return database.preferencesCacheDao()
    }

    @Provides
    @Singleton
    fun provideLabelerDefsCacheDao(database: blue.catbird.data.local.db.AppDatabase): blue.catbird.data.local.dao.LabelerDefsCacheDao {
        return database.labelerDefsCacheDao()
    }

    @Provides
    @Singleton
    fun provideSearchHistoryDao(database: blue.catbird.data.local.db.AppDatabase): blue.catbird.data.local.dao.SearchHistoryDao {
        return database.searchHistoryDao()
    }
}

/**
 * Provider for lazy database initialization
 *
 * This class solves the problem of needing a userDID to create a database
 * before the user is authenticated. It holds the application context and
 * creates database instances on demand.
 *
 * Features:
 * - Lazy initialization (database created only when needed)
 * - Caches database per userDID to avoid recreating
 * - Thread-safe singleton pattern per user
 * - Automatic cleanup when user logs out
 *
 * Usage:
 * ```kotlin
 * val database = databaseProvider.getDatabase(userDID)
 * val conversations = database.conversationDao().getAllConversations()
 * ```
 */
class DatabaseProvider(
    private val context: Context,
    private val customKeyStoreManager: KeyStoreManager? = null,
) {
    private val databases = mutableMapOf<String, MLSDatabase>()
    private val lock = Any()
    private fun key(did: String): String = MLSStorageGeneration.normalizeDid(did)

    /**
     * Get or create database for a specific user
     *
     * This method is thread-safe and will return the same database instance
     * for the same userDID across multiple calls.
     *
     * @param userDID User's DID (decentralized identifier)
     * @return MLSDatabase instance for this user
     */
    fun getDatabase(userDID: String, sessionRevision: Long? = null): MLSDatabase {
        val normalized = key(userDID)
        val roomLock = MLSStorageCoordinator.resourceLock(MLSStorageGeneration.KIND_ROOM_DB, normalized)
        return synchronized(roomLock) {
            if (sessionRevision != null && sessionRevision != MLSStorageCoordinator.currentRevision(normalized)) {
                throw blue.catbird.mls.MLSStorageInitializationException.UnreadableState(
                    "Stale database request for ${normalized.take(16)}: revision $sessionRevision is obsolete (current is ${MLSStorageCoordinator.currentRevision(normalized)})"
                )
            }
            val permitted = sessionRevision != null && MLSStorageCoordinator.isPermitted(normalized, sessionRevision)
            if (MLSStorageCoordinator.isTombstoned(normalized) && !permitted) {
                throw blue.catbird.mls.MLSStorageInitializationException.UnreadableState(
                    "Account ${normalized.take(16)} is tombstoned/reset; cannot get database"
                )
            }
            synchronized(lock) {
                val cached = databases[normalized]
                if (cached != null) {
                    return@synchronized cached
                }
                val created = MLSDatabase.create(context, normalized, sessionRevision, customKeyStoreManager)
                databases[normalized] = created
                created
            }
        }
    }

    /**
     * Clear database for a specific user
     *
     * Call this when a user logs out to free resources and ensure
     * data is properly encrypted at rest.
     *
     * @param userDID User's DID
     */
    fun clearDatabase(userDID: String) {
        val normalized = key(userDID)
        val roomLock = MLSStorageCoordinator.resourceLock(MLSStorageGeneration.KIND_ROOM_DB, normalized)
        synchronized(roomLock) {
            synchronized(lock) {
                databases.remove(normalized)?.close()
                MLSDatabase.close(normalized)
            }
        }
    }
    /**
     * Clear all cached databases
     *
     * Call this on app logout or when switching users.
     */
    fun clearAllDatabases() {
        synchronized(lock) {
            databases.values.forEach { it.close() }
            databases.clear()
        }
    }
}
