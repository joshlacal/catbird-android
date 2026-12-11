package blue.catbird.data.local.db.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

object AppDatabaseMigrations {
    val MIGRATION_3_4 =
        object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_posts ADD COLUMN feedContext TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE cached_posts ADD COLUMN reqId TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE cached_posts ADD COLUMN threadMuted INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cached_posts ADD COLUMN langsJson TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE cached_posts ADD COLUMN followingAuthor INTEGER NOT NULL DEFAULT 0")
            }
        }

    val MIGRATION_4_5 =
        object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `bluesky_conversations` (
                        `convoId` TEXT NOT NULL,
                        `ownerDid` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `lastMessagePreview` TEXT,
                        `lastActivityAt` INTEGER NOT NULL,
                        `unreadCount` INTEGER NOT NULL,
                        `avatarUrl` TEXT,
                        `isMuted` INTEGER NOT NULL,
                        `convoJson` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`ownerDid`, `convoId`)
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bluesky_conversations_ownerDid` ON `bluesky_conversations` (`ownerDid`)")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_bluesky_conversations_lastActivityAt` ON `bluesky_conversations` (`lastActivityAt`)",
                )
            }
        }

    val MIGRATION_5_6 =
        object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS `index_bluesky_conversations_ownerDid`")
                db.execSQL("DROP INDEX IF EXISTS `index_bluesky_conversations_lastActivityAt`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_bluesky_conversations_ownerDid_lastActivityAt` " +
                        "ON `bluesky_conversations` (`ownerDid`, `lastActivityAt`)",
                )
            }
        }

    /** Rich-text facets for cached feed posts; legacy rows keep NULL (= no facets, regex fallback). */
    val MIGRATION_6_7 =
        object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_posts ADD COLUMN facetsJson TEXT DEFAULT NULL")
            }
        }

    val MIGRATION_7_8 =
        object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_posts ADD COLUMN createdAt TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE cached_posts ADD COLUMN viewerReplyDisabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cached_posts ADD COLUMN viewerEmbeddingDisabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS saved_searches (
                        ownerDid TEXT NOT NULL,
                        name TEXT NOT NULL,
                        query TEXT NOT NULL,
                        filters TEXT NOT NULL,
                        tab TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        lastUsed INTEGER NOT NULL,
                        PRIMARY KEY(ownerDid, name)
                    )
                    """.trimIndent(),
                )
            }
        }
}
