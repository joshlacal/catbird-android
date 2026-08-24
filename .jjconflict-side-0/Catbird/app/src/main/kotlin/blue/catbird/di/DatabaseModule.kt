package blue.catbird.di

import android.content.Context
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.dao.*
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
    @Singleton
    fun provideMLSDatabase(
        @ApplicationContext context: Context,
        sessionManager: SessionManager
    ): MLSDatabase {
        val userDID = sessionManager.getSession()?.did ?: "anonymous"
        return MLSDatabase.create(context, userDID)
    }

    /**
     * Provides ConversationDao
     *
     * Note: This depends on MLSDatabase, so the same initialization concerns apply.
     * Consider using DatabaseProvider.getDatabase(userDID).conversationDao() instead.
     *
     * @param database MLSDatabase instance
     * @return ConversationDao
     */
    @Provides
    @Singleton
    fun provideConversationDao(database: MLSDatabase): ConversationDao {
        return database.conversationDao()
    }

    /**
     * Provides MessageDao
     *
     * Note: This depends on MLSDatabase, so the same initialization concerns apply.
     * Consider using DatabaseProvider.getDatabase(userDID).messageDao() instead.
     *
     * @param database MLSDatabase instance
     * @return MessageDao
     */
    @Provides
    @Singleton
    fun provideMessageDao(database: MLSDatabase): MessageDao {
        return database.messageDao()
    }

    /**
     * Provides MemberDao
     *
     * Note: This depends on MLSDatabase, so the same initialization concerns apply.
     * Consider using DatabaseProvider.getDatabase(userDID).memberDao() instead.
     *
     * @param database MLSDatabase instance
     * @return MemberDao
     */
    @Provides
    @Singleton
    fun provideMemberDao(database: MLSDatabase): MemberDao {
        return database.memberDao()
    }

    /**
     * Provides EpochKeyDao
     *
     * Note: This depends on MLSDatabase, so the same initialization concerns apply.
     * Consider using DatabaseProvider.getDatabase(userDID).epochKeyDao() instead.
     *
     * @param database MLSDatabase instance
     * @return EpochKeyDao
     */
    @Provides
    @Singleton
    fun provideEpochKeyDao(database: MLSDatabase): EpochKeyDao {
        return database.epochKeyDao()
    }

    @Provides
    @Singleton
    fun providePendingMessageDao(database: MLSDatabase): PendingMessageDao {
        return database.pendingMessageDao()
    }

    @Provides
    @Singleton
    fun provideReactionDao(database: MLSDatabase): ReactionDao {
        return database.reactionDao()
    }

    @Provides
    @Singleton
    fun provideOwnCommitDao(database: MLSDatabase): OwnCommitDao {
        return database.ownCommitDao()
    }

    @Provides
    @Singleton
    fun provideMembershipEventDao(database: MLSDatabase): MembershipEventDao {
        return database.membershipEventDao()
    }

    @Provides
    @Singleton
    fun provideRecoveryStateDao(database: MLSDatabase): RecoveryStateDao {
        return database.recoveryStateDao()
    }

    @Provides
    @Singleton
    fun provideBlueskyConversationDao(database: MLSDatabase): BlueskyConversationDao {
        return database.blueskyConversationDao()
    }

    @Provides
    @Singleton
    fun provideSequencerReceiptDao(database: MLSDatabase): SequencerReceiptDao {
        return database.sequencerReceiptDao()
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
    private val context: Context
) {
    private val databases = mutableMapOf<String, MLSDatabase>()
    private val lock = Any()

    /**
     * Get or create database for a specific user
     *
     * This method is thread-safe and will return the same database instance
     * for the same userDID across multiple calls.
     *
     * @param userDID User's DID (decentralized identifier)
     * @return MLSDatabase instance for this user
     */
    fun getDatabase(userDID: String): MLSDatabase {
        return synchronized(lock) {
            databases.getOrPut(userDID) {
                MLSDatabase.create(context, userDID)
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
        synchronized(lock) {
            databases.remove(userDID)?.close()
            MLSDatabase.clearInstance()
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
            MLSDatabase.clearInstance()
        }
    }

    /**
     * Delete database file for a specific user
     *
     * WARNING: This permanently deletes all conversation data for this user.
     * Use with caution.
     *
     * @param userDID User's DID
     */
    fun deleteDatabase(userDID: String) {
        synchronized(lock) {
            clearDatabase(userDID)
            MLSDatabase.deleteDatabase(context, userDID)
        }
    }
}
