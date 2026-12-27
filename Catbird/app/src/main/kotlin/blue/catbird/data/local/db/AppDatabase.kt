package blue.catbird.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import blue.catbird.data.local.dao.CachedPostDao
import blue.catbird.data.local.dao.FeedCursorDao
import blue.catbird.data.local.dao.LabelerDefsCacheDao
import blue.catbird.data.local.dao.OutboxDao
import blue.catbird.data.local.dao.PreferencesCacheDao
import blue.catbird.data.local.dao.SearchHistoryDao
import blue.catbird.data.local.db.dao.BlueskyConversationDao
import blue.catbird.data.local.db.entity.BlueskyConversationEntity
import blue.catbird.data.local.entities.CachedPostEntity
import blue.catbird.data.local.entities.FeedCursorEntity
import blue.catbird.data.local.entities.LabelerDefsCacheEntity
import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.data.local.entities.PreferencesCacheEntity
import blue.catbird.data.local.entities.RecentProfileEntity
import blue.catbird.data.local.entities.SavedSearchEntity
import blue.catbird.data.local.entities.SearchHistoryEntity

/**
 * Standard SQLite Room database for performance-critical local caching,
 * instant cold-start feed and Bluesky DM rendering, and offline resilience.
 *
 * MLS E2EE conversations, epochs, receipts, and messages live exclusively in
 * the Rust `CatbirdMlsClient` SQLCipher (`sqlite3mc`) per-account database.
 */
@Database(
    entities = [
        CachedPostEntity::class,
        FeedCursorEntity::class,
        OutboxEntity::class,
        PreferencesCacheEntity::class,
        LabelerDefsCacheEntity::class,
        SearchHistoryEntity::class,
        SavedSearchEntity::class,
        RecentProfileEntity::class,
        BlueskyConversationEntity::class,
    ],
    version = 8,
)
@TypeConverters(AppDatabaseConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun cachedPostDao(): CachedPostDao

    abstract fun feedCursorDao(): FeedCursorDao

    abstract fun outboxDao(): OutboxDao

    abstract fun preferencesCacheDao(): PreferencesCacheDao

    abstract fun labelerDefsCacheDao(): LabelerDefsCacheDao

    abstract fun searchHistoryDao(): SearchHistoryDao

    abstract fun blueskyConversationDao(): BlueskyConversationDao

    companion object {
        const val DATABASE_NAME = "catbird_app.db"

        fun buildDatabase(context: Context): AppDatabase {
            return Room
                .databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DATABASE_NAME,
                ).addMigrations(
                    blue.catbird.data.local.db.migration.AppDatabaseMigrations.MIGRATION_3_4,
                    blue.catbird.data.local.db.migration.AppDatabaseMigrations.MIGRATION_4_5,
                    blue.catbird.data.local.db.migration.AppDatabaseMigrations.MIGRATION_5_6,
                    blue.catbird.data.local.db.migration.AppDatabaseMigrations.MIGRATION_6_7,
                    blue.catbird.data.local.db.migration.AppDatabaseMigrations.MIGRATION_7_8,
                )
                // Do not use fallbackToDestructiveMigration(): AppDatabase stores queued
                // offline outbox actions; missing migrations must fail fast instead of
                // silently wiping user data.
                .build()
        }

        fun buildInMemoryDatabase(context: Context): AppDatabase {
            return Room
                .inMemoryDatabaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                ).allowMainThreadQueries()
                .build()
        }
    }
}
