package blue.catbird.data.local.db.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

object AppDatabaseMigrations {
    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE cached_posts ADD COLUMN feedContext TEXT DEFAULT NULL")
            db.execSQL("ALTER TABLE cached_posts ADD COLUMN reqId TEXT DEFAULT NULL")
            db.execSQL("ALTER TABLE cached_posts ADD COLUMN threadMuted INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE cached_posts ADD COLUMN langsJson TEXT DEFAULT NULL")
            db.execSQL("ALTER TABLE cached_posts ADD COLUMN followingAuthor INTEGER NOT NULL DEFAULT 0")
        }
    }
}
