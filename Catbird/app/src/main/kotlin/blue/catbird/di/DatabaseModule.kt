package blue.catbird.di

import blue.catbird.mls.AccountPurgeIncompleteException
import android.content.Context
import blue.catbird.data.local.dao.CachedPostDao
import blue.catbird.data.local.dao.FeedCursorDao
import blue.catbird.data.local.dao.LabelerDefsCacheDao
import blue.catbird.data.local.dao.OutboxDao
import blue.catbird.data.local.dao.PreferencesCacheDao
import blue.catbird.data.local.dao.SearchHistoryDao
import blue.catbird.data.local.db.AppDatabase
import blue.catbird.data.local.db.dao.BlueskyConversationDao
import blue.catbird.mls.MlsSdkManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.security.MessageDigest
import javax.inject.Singleton

/**
 * Hilt module providing shared Room [AppDatabase] DAOs.
 *
 * MLS encrypted state lives exclusively inside the Rust `CatbirdMlsClient`
 * SQLCipher (`sqlite3mc`) per-account database under `<filesDir>/catbird-mls/`.
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabaseProvider(
        @ApplicationContext context: Context,
    ): DatabaseProvider = DatabaseProvider(context)

    @Provides
    @Singleton
    fun provideAppDatabase(
        @ApplicationContext context: Context,
    ): AppDatabase = AppDatabase.buildDatabase(context)

    @Provides
    @Singleton
    fun provideBlueskyConversationDao(database: AppDatabase): BlueskyConversationDao =
        database.blueskyConversationDao()

    @Provides
    @Singleton
    fun provideCachedPostDao(database: AppDatabase): CachedPostDao =
        database.cachedPostDao()

    @Provides
    @Singleton
    fun provideFeedCursorDao(database: AppDatabase): FeedCursorDao =
        database.feedCursorDao()

    @Provides
    @Singleton
    fun provideOutboxDao(database: AppDatabase): OutboxDao =
        database.outboxDao()

    @Provides
    @Singleton
    fun providePreferencesCacheDao(database: AppDatabase): PreferencesCacheDao =
        database.preferencesCacheDao()

    @Provides
    @Singleton
    fun provideLabelerDefsCacheDao(database: AppDatabase): LabelerDefsCacheDao =
        database.labelerDefsCacheDao()

    @Provides
    @Singleton
    fun provideSearchHistoryDao(database: AppDatabase): SearchHistoryDao =
        database.searchHistoryDao()
}

/**
 * Per-account storage cleanup coordinator for auth logout/account-purge flows.
 * Removes `<filesDir>/catbird-mls/<sha256(normalized_did)>.db` (`-wal`/`-shm`)
 * and any lingering pre-cutover `mls_database*` files when an account is purged.
 */
class DatabaseProvider(
    private val context: Context,
) {
    private val lock = Any()
    private val activeHandles = mutableMapOf<String, File>()

    fun storageRootDir(): File = File(context.filesDir, "catbird-mls").apply { mkdirs() }

    /**
     * The one key an account's database is filed under, whichever way its DID is spelled:
     * surrounding space, letter case and a `#fragment` all name the same account. For a DID
     * without a fragment this is what the key has always been, so existing files keep their names.
     */
    private fun accountKey(userDID: String): String =
        MlsSdkManager.normalizeAccountDid(userDID).lowercase()

    fun accountDbFile(userDID: String): File {
        val normalized = accountKey(userDID)
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return synchronized(lock) {
            activeHandles.getOrPut(normalized) { File(storageRootDir(), "$hash.db") }
        }
    }

    fun clearDatabase(userDID: String) {
        synchronized(lock) {
            activeHandles.remove(accountKey(userDID))
        }
    }

    fun clearAllDatabases() {
        synchronized(lock) {
            activeHandles.clear()
        }
    }

    /**
     * Deletes the account's database file and sidecars.
     *
     * @throws AccountPurgeIncompleteException naming every file that is still on disk afterwards.
     */
    fun deleteDatabase(userDID: String) {
        val leftovers = synchronized(lock) {
            val normalized = accountKey(userDID)
            activeHandles.remove(normalized)
            val dbFile = accountDbFile(normalized)
            activeHandles.remove(normalized)
            listOf("", "-wal", "-shm")
                .map { suffix -> File(dbFile.parentFile, dbFile.name + suffix) }
                .filter { file -> file.exists() && !file.delete() && file.exists() }
                .map { it.absolutePath }
        }
        if (leftovers.isNotEmpty()) throw AccountPurgeIncompleteException(leftovers)
    }
}
