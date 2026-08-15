package blue.catbird.data.local.db.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Adds the field-level encryption columns to `messages` and drops any
 * pre-migration message rows so the field-encryption invariants hold for
 * every row in the table. Conversation rows are preserved.
 *
 * Matches the iOS `v31_message_field_encryption` migration and the
 * MLSPlaintextHeaderMigration UX precedent: existing history is sacrificed
 * for clean introduction of the new schema.
 */
val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `messages` ADD COLUMN `payload_encrypted` BLOB")
        db.execSQL("ALTER TABLE `messages` ADD COLUMN `entry_hmac` BLOB")
        db.execSQL("ALTER TABLE `messages` ADD COLUMN `payload_key_version` INTEGER")
        db.execSQL("ALTER TABLE `messages` ADD COLUMN `is_tombstone` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `messages` ADD COLUMN `deleted_at` INTEGER")
        // Drop pre-migration message rows. Conversation rows are preserved.
        db.execSQL("DELETE FROM `messages`")
    }
}
