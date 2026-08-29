package blue.catbird.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import blue.catbird.data.local.dao.CachedPostDao
import blue.catbird.data.local.dao.FeedCursorDao
import blue.catbird.data.local.dao.OutboxDao
import blue.catbird.data.local.dao.PreferencesCacheDao
import blue.catbird.data.local.entities.CachedPostEntity
import blue.catbird.data.local.entities.FeedCursorEntity
import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.data.local.entities.PreferencesCacheEntity
import blue.catbird.data.local.entities.LabelerDefsCacheEntity
import blue.catbird.data.local.dao.LabelerDefsCacheDao
import blue.catbird.data.local.dao.SearchHistoryDao
import blue.catbird.data.local.entities.RecentProfileEntity
import blue.catbird.data.local.entities.SearchHistoryEntity

/**
 * Standard unencrypted SQLite Room database for performance-critical local caching,
 * instant cold-start feed rendering, and offline resilience.
 *
 * Distinct from [MLSDatabase] (which is encrypted with SQLCipher and dedicated to
 * MLS E2EE keys and ratchets).
 */
@Database(
    entities = [
        CachedPostEntity::class,
        FeedCursorEntity::class,
        OutboxEntity::class,
        PreferencesCacheEntity::class,
        LabelerDefsCacheEntity::class,
        SearchHistoryEntity::class,
        RecentProfileEntity::class,
    ],
    version = 4,
)
@TypeConverters(AppDatabaseConverters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun cachedPostDao(): CachedPostDao
    abstract fun feedCursorDao(): FeedCursorDao
    abstract fun outboxDao(): OutboxDao
    abstract fun preferencesCacheDao(): PreferencesCacheDao
    abstract fun labelerDefsCacheDao(): LabelerDefsCacheDao
    abstract fun searchHistoryDao(): SearchHistoryDao

    companion object {
        const val DATABASE_NAME = "catbird_app.db"

        fun buildDatabase(context: Context): AppDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                DATABASE_NAME
            )
            .addMigrations(blue.catbird.data.local.db.migration.AppDatabaseMigrations.MIGRATION_3_4)
            .fallbackToDestructiveMigration()
            .build()
        }

        fun buildInMemoryDatabase(context: Context): AppDatabase {
            return Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                AppDatabase::class.java
            )
            .allowMainThreadQueries()
            .build()
        }
    }
}
