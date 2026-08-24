package blue.catbird.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import blue.catbird.data.local.dao.CachedPostDao
import blue.catbird.data.local.dao.FeedCursorDao
import blue.catbird.data.local.dao.OutboxDao
import blue.catbird.data.local.entities.CachedPostEntity
import blue.catbird.data.local.entities.FeedCursorEntity
import blue.catbird.data.local.entities.OutboxEntity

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
    ],
    version = 1,
    exportSchema = false
)
@TypeConverters(AppDatabaseConverters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun cachedPostDao(): CachedPostDao
    abstract fun feedCursorDao(): FeedCursorDao
    abstract fun outboxDao(): OutboxDao

    companion object {
        const val DATABASE_NAME = "catbird_app.db"

        fun buildDatabase(context: Context): AppDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                DATABASE_NAME
            )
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
