package blue.catbird.data.local.db

import android.content.Context
import android.util.Base64
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import blue.catbird.crypto.KeyStoreManager
import blue.catbird.data.local.db.dao.*
import blue.catbird.data.local.db.entity.*
import blue.catbird.data.local.db.migration.MIGRATION_12_13
import blue.catbird.mls.MLSStorageCoordinator
import blue.catbird.mls.MLSStorageGeneration
import blue.catbird.mls.MLSStorageInitializationException
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.security.KeyStore

/**
 * Room database for MLS storage with SQLCipher encryption
 *
 * Kotlin equivalent of iOS GRDB-based MLS storage
 * Uses SQLCipher for at-rest encryption with Android Keystore for key management
 *
 * Features:
 * - SQLCipher encryption for all data at rest
 * - Android Keystore integration for secure key storage
 * - Automatic database migrations
 * - Per-user database isolation
 * - Type converters for Date and ByteArray
 *
 * @version 17
 */
@Database(
    entities = [
        ConversationEntity::class,
        ConversationAliasEntity::class,
        MessageEntity::class,
        MemberEntity::class,
        EpochKeyEntity::class,
        ReactionEntity::class,
        PendingMessageEntity::class,
        OwnCommitEntity::class,
        MembershipEventEntity::class,
        RecoveryBackoffEntity::class,
        RecoveryGlobalStateEntity::class,
        PendingLocalDeleteEntity::class,
        BlueskyConversationEntity::class,
        SequencerReceiptEntity::class,
    ],
    version = 17,
    exportSchema = false
)
@TypeConverters(DatabaseConverters::class)
abstract class MLSDatabase : RoomDatabase() {

    abstract fun conversationDao(): ConversationDao
    abstract fun conversationAliasDao(): ConversationAliasDao
    abstract fun messageDao(): MessageDao
    abstract fun memberDao(): MemberDao
    abstract fun epochKeyDao(): EpochKeyDao
    abstract fun reactionDao(): ReactionDao
    abstract fun pendingMessageDao(): PendingMessageDao
    abstract fun ownCommitDao(): OwnCommitDao
    abstract fun membershipEventDao(): MembershipEventDao
    abstract fun recoveryStateDao(): RecoveryStateDao
    abstract fun blueskyConversationDao(): BlueskyConversationDao
    abstract fun sequencerReceiptDao(): SequencerReceiptDao

    companion object {
        private const val DATABASE_NAME = MLSStorageGeneration.ROOM_DB_PREFIX
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val QUARANTINED_LEGACY_OWNER = "__catbird_unowned_v16__"

        /**
         * Stable conversation identity projection and message crypto binding.
         *
         * The old globally-unique group index made an accidentally shared
         * anonymous database behave as if every account owned the same MLS
         * namespace. v17 scopes that uniqueness to the authenticated owner,
         * adds a durable alias edge for retiring legacy group-keyed rows, and
         * adds an immutable message binding column used before route rekeys.
         */
        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Ensure joinEpoch exists on conversations
                try {
                    db.execSQL("ALTER TABLE `conversations` ADD COLUMN `joinEpoch` INTEGER NOT NULL DEFAULT 0")
                } catch (_: Exception) {}
                db.execSQL(
                    "ALTER TABLE `conversations` RENAME COLUMN " +
                        "`lastKnownResetGeneration` TO `resetGeneration`",
                )
                db.execSQL(
                    "ALTER TABLE `conversations` RENAME COLUMN " +
                        "`pendingResetGeneration` TO `resetPendingGeneration`",
                )
                db.execSQL(
                    "ALTER TABLE `conversations` RENAME COLUMN " +
                        "`pendingNewGroupId` TO `resetPendingTargetGroupId`",
                )
                db.execSQL(
                    "ALTER TABLE `recovery_backoff` RENAME TO `recovery_backoff_v16_legacy`",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `recovery_backoff` (
                        `ownerUserDID` TEXT NOT NULL,
                        `conversationId` TEXT NOT NULL,
                        `failedRejoinCount` INTEGER NOT NULL,
                        `lastAttemptAtMs` INTEGER NOT NULL,
                        `quarantinedUntilMs` INTEGER,
                        PRIMARY KEY(`ownerUserDID`, `conversationId`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO `recovery_backoff` (
                        `ownerUserDID`, `conversationId`, `failedRejoinCount`,
                        `lastAttemptAtMs`, `quarantinedUntilMs`
                    )
                    SELECT COALESCE(
                            (
                                SELECT CASE
                                    WHEN COUNT(DISTINCT c.`currentUserDID`) = 1
                                    THEN MIN(c.`currentUserDID`)
                                    ELSE NULL
                                END
                                FROM `conversations` c
                                WHERE c.`conversationID` = legacy.`conversationId`
                                  AND TRIM(c.`currentUserDID`) <> ''
                            ),
                            '$QUARANTINED_LEGACY_OWNER'
                        ),
                        legacy.`conversationId`, legacy.`failedRejoinCount`,
                        legacy.`lastAttemptAtMs`, legacy.`quarantinedUntilMs`
                    FROM `recovery_backoff_v16_legacy` legacy
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `recovery_backoff_v16_legacy`")

                db.execSQL(
                    "ALTER TABLE `recovery_global_state` RENAME TO `recovery_global_state_v16_legacy`",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `recovery_global_state` (
                        `ownerUserDID` TEXT NOT NULL,
                        `id` INTEGER NOT NULL,
                        `lastGlobalRejoinAttemptAtMs` INTEGER,
                        PRIMARY KEY(`ownerUserDID`, `id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO `recovery_global_state` (
                        `ownerUserDID`, `id`, `lastGlobalRejoinAttemptAtMs`
                    )
                    SELECT COALESCE(
                            (
                                SELECT CASE
                                    WHEN COUNT(DISTINCT c.`currentUserDID`) = 1
                                    THEN MIN(c.`currentUserDID`)
                                    ELSE NULL
                                END
                                FROM `conversations` c
                                WHERE TRIM(c.`currentUserDID`) <> ''
                            ),
                            '$QUARANTINED_LEGACY_OWNER'
                        ),
                        legacy.`id`, legacy.`lastGlobalRejoinAttemptAtMs`
                    FROM `recovery_global_state_v16_legacy` legacy
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `recovery_global_state_v16_legacy`")

                db.execSQL(
                    "ALTER TABLE `pending_local_deletes` RENAME TO `pending_local_deletes_v16_legacy`",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pending_local_deletes` (
                        `ownerUserDID` TEXT NOT NULL,
                        `conversationId` TEXT NOT NULL,
                        `groupIdHex` TEXT,
                        `markedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`ownerUserDID`, `conversationId`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO `pending_local_deletes` (
                        `ownerUserDID`, `conversationId`, `groupIdHex`, `markedAtMs`
                    )
                    SELECT COALESCE(
                            (
                                SELECT CASE
                                    WHEN COUNT(DISTINCT c.`currentUserDID`) = 1
                                    THEN MIN(c.`currentUserDID`)
                                    ELSE NULL
                                END
                                FROM `conversations` c
                                WHERE c.`conversationID` = legacy.`conversationId`
                                  AND TRIM(c.`currentUserDID`) <> ''
                            ),
                            '$QUARANTINED_LEGACY_OWNER'
                        ),
                        legacy.`conversationId`, legacy.`groupIdHex`, legacy.`markedAtMs`
                    FROM `pending_local_deletes_v16_legacy` legacy
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `pending_local_deletes_v16_legacy`")

                db.execSQL("DROP INDEX IF EXISTS `index_conversations_groupId`")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "`index_conversations_currentUserDID_groupId` " +
                        "ON `conversations` (`currentUserDID`, `groupId`)",
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "`index_conversations_conversationID_currentUserDID` " +
                        "ON `conversations` (`conversationID`, `currentUserDID`)",
                )
                db.execSQL(
                    "ALTER TABLE `messages` ADD COLUMN " +
                        "`cryptoBindingConversationID` TEXT",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_messages_cryptoBindingConversationID` " +
                        "ON `messages` (`cryptoBindingConversationID`)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `conversation_aliases` (
                        `ownerUserDID` TEXT NOT NULL,
                        `aliasKind` TEXT NOT NULL,
                        `aliasID` TEXT NOT NULL,
                        `canonicalConversationID` TEXT NOT NULL,
                        `groupId` BLOB NOT NULL,
                        `incarnationEpoch` INTEGER NOT NULL,
                        `resetGeneration` INTEGER NOT NULL,
                        `retiredAt` INTEGER,
                        PRIMARY KEY(`ownerUserDID`, `aliasKind`, `aliasID`),
                        FOREIGN KEY(`canonicalConversationID`, `ownerUserDID`)
                            REFERENCES `conversations`(`conversationID`, `currentUserDID`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_conversation_aliases_canonicalConversationID` " +
                        "ON `conversation_aliases` (`canonicalConversationID`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS " +
                        "`index_conversation_aliases_canonicalConversationID_ownerUserDID` " +
                        "ON `conversation_aliases` (`canonicalConversationID`, `ownerUserDID`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS " +
                        "`index_conversation_aliases_ownerUserDID_canonicalConversationID` " +
                        "ON `conversation_aliases` (`ownerUserDID`, `canonicalConversationID`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS " +
                        "`index_conversation_aliases_ownerUserDID_groupId` " +
                        "ON `conversation_aliases` (`ownerUserDID`, `groupId`)",
                )
            }
        }

        /**
         * WS-5 recovery persistence (invariant E7) + crash-safe local-delete
         * intents. Written through from the Rust orchestrator via the new
         * `OrchestratorStorageCallback` methods (getRecoveryState /
         * setRecoveryBackoff / clearRecoveryBackoff /
         * setLastGlobalRejoinAttemptAt / markPendingLocalDelete /
         * clearPendingLocalDelete / listPendingLocalDeletes) so rejoin
         * backoff and in-flight force_delete_local survive app restart.
         */
        /**
         * QA-13 chat-perf: cache-first storage for Bluesky native DM
         * conversations. Previously held only in an in-memory StateFlow, so a
         * cold start showed no Bluesky rows until a `listConvos` round-trip.
         * See [BlueskyConversationEntity].
         */
        /**
         * WS-3 (ADR-009 D8 / E3) sequencer-receipt persistence. Written through
         * from the Rust orchestrator via the widened `OrchestratorStorageCallback`
         * methods (storeSequencerReceipt / getSequencerReceipts /
         * clearSequencerReceipts) so the stage-1 sequencer-equivocation check has
         * the full stored `(conversation, epoch)` receipt history across restart.
         *
         * Composite PK `(tenantKey, convoId, epoch, sequencerTerm, commitHash)` — see
         * [SequencerReceiptEntity] for why `convoId` alone would be wrong. Column
         * order + BLOB types must match the entity exactly so Room's schema
         * validation passes on first open at v16.
         */
        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `conversations` ADD COLUMN `pendingResetNotifiedAtMs` INTEGER DEFAULT NULL"
                )
                db.execSQL(
                    "ALTER TABLE `conversations` ADD COLUMN `orchestratorState` TEXT DEFAULT NULL"
                )
                db.execSQL(
                    """
                    UPDATE `conversations`
                    SET `orchestratorState` = CASE
                        WHEN `isQuarantined` = 1 THEN 'quarantined'
                        WHEN `resetPending` = 1 THEN 'reset_pending'
                        WHEN `unrecoverableLocal` = 1 THEN 'failed'
                        WHEN `needsRejoin` = 1 THEN 'needs_rejoin'
                        ELSE NULL
                    END
                    """.trimIndent()
                )
                // v15 did not have a dedicated notification timestamp. A
                // reset-pending row's last atomic update is the strongest
                // durable observation time available, and prevents migration
                // from turning a valid in-flight reset into malformed state.
                db.execSQL(
                    """
                    UPDATE `conversations`
                    SET `pendingResetNotifiedAtMs` = `updatedAt`
                    WHERE `resetPending` = 1
                      AND `pendingNewGroupId` IS NOT NULL
                      AND `pendingResetGeneration` IS NOT NULL
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sequencer_receipts` (
                        `tenantKey` TEXT NOT NULL,
                        `convoId` TEXT NOT NULL,
                        `epoch` INTEGER NOT NULL,
                        `sequencerTerm` INTEGER NOT NULL,
                        `commitHash` BLOB NOT NULL,
                        `sequencerDid` TEXT NOT NULL,
                        `issuedAt` INTEGER NOT NULL,
                        `signature` BLOB NOT NULL,
                        PRIMARY KEY(`tenantKey`, `convoId`, `epoch`, `sequencerTerm`, `commitHash`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sequencer_receipts_tenantKey_convoId` ON `sequencer_receipts` (`tenantKey`, `convoId`)"
                )
            }
        }

        val MIGRATION_14_15 = object : Migration(14, 15) {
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
                        PRIMARY KEY(`convoId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_bluesky_conversations_ownerDid` ON `bluesky_conversations` (`ownerDid`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_bluesky_conversations_lastActivityAt` ON `bluesky_conversations` (`lastActivityAt`)"
                )
            }
        }

        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `recovery_backoff` (
                        `conversationId` TEXT NOT NULL,
                        `failedRejoinCount` INTEGER NOT NULL,
                        `lastAttemptAtMs` INTEGER NOT NULL,
                        `quarantinedUntilMs` INTEGER,
                        PRIMARY KEY(`conversationId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `recovery_global_state` (
                        `id` INTEGER NOT NULL,
                        `lastGlobalRejoinAttemptAtMs` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pending_local_deletes` (
                        `conversationId` TEXT NOT NULL,
                        `groupIdHex` TEXT,
                        `markedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`conversationId`)
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * Layer 3 quarantine columns. Persisted via OrchestratorEventCallback
         * (Rust orchestrator-side `mark_quarantined` is no-op'd at the UniFFI
         * boundary because OrchestratorStorageCallback does not expose it).
         * Survives app restart for UI-state purposes; the orchestrator's
         * in-memory tracker rebuilds on first event after init.
         */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `isQuarantined` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `quarantineReasonTag` TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `quarantineSinceMs` INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `quarantineSuspectedDids` TEXT DEFAULT NULL")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `membership_events` (
                        `id` TEXT NOT NULL PRIMARY KEY,
                        `conversationID` TEXT NOT NULL,
                        `currentUserDID` TEXT NOT NULL,
                        `memberDID` TEXT NOT NULL,
                        `eventType` TEXT NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        `actorDID` TEXT,
                        `epoch` INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_membership_events_conversationID` ON `membership_events` (`conversationID`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_membership_events_conversationID_timestamp` ON `membership_events` (`conversationID`, `timestamp`)")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `pendingNewGroupId` TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `pendingResetGeneration` INTEGER DEFAULT NULL")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `lastKnownResetGeneration` INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS pending_messages (
                        messageId TEXT NOT NULL PRIMARY KEY,
                        conversationId TEXT NOT NULL,
                        plaintextHash TEXT NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                """)
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS own_commits (
                        commitHash TEXT NOT NULL PRIMARY KEY,
                        createdAt INTEGER NOT NULL
                    )
                """)
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `resetPending` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `unrecoverableLocal` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `rejoinAttempts` INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `lastSyncedSeq` INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `readByCount` INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `mutedUntil` INTEGER DEFAULT NULL")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Create reactions table
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `reactions` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `messageId` TEXT NOT NULL,
                        `conversationId` TEXT NOT NULL,
                        `senderDid` TEXT NOT NULL,
                        `emoji` TEXT NOT NULL,
                        `action` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reactions_messageId` ON `reactions` (`messageId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reactions_conversationId` ON `reactions` (`conversationId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_reactions_messageId_senderDid_emoji` ON `reactions` (`messageId`, `senderDid`, `emoji`)")

                // Add system message columns to messages table
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `systemMessageType` TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `actorDid` TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `targetDid` TEXT DEFAULT NULL")

                // Add description column to conversations table
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `description` TEXT DEFAULT NULL")
            }
        }
        private val instances = java.util.concurrent.ConcurrentHashMap<String, MLSDatabase>()

        /**
         * Create or retrieve the per-DID MLSDatabase instance.
         *
         * Keyed by [userDID] in a ConcurrentHashMap so each account gets its
         * own encrypted database file — closing the previous global-singleton
         * identity-leak bug where the MLS database ignored userDID after first
         * init.
         */
        fun create(context: Context, userDID: String): MLSDatabase {
            val normalized = MLSStorageGeneration.normalizeDid(userDID)
            return instances.computeIfAbsent(normalized) { buildDatabase(context, it) }
        }

        /**
         * Build the database with SQLCipher encryption under the clean storage coordinator.
         */
        private fun buildDatabase(context: Context, userDID: String): MLSDatabase {
            val normalized = MLSStorageGeneration.normalizeDid(userDID)
            val keyStoreManager = KeyStoreManager(context.applicationContext)

            return MLSStorageCoordinator.coordinateOpen(
                context = context.applicationContext,
                kind = MLSStorageGeneration.KIND_ROOM_DB,
                userDid = normalized,
                keyStoreManager = keyStoreManager,
            ) { attemptUuid, isFirstCreation ->
                val passphrase = keyStoreManager.getOrCreateDatabaseKey(MLSStorageGeneration.KIND_ROOM_DB, normalized)
                val factory = SupportOpenHelperFactory(passphrase)
                val dbName = MLSStorageGeneration.roomDatabaseName(normalized)

                val db = Room.databaseBuilder(
                    context.applicationContext,
                    MLSDatabase::class.java,
                    dbName,
                )
                    .openHelperFactory(factory)
                    .addMigrations(
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11,
                        MIGRATION_11_12,
                        MIGRATION_12_13,
                        MIGRATION_13_14,
                        MIGRATION_14_15,
                        MIGRATION_15_16,
                        MIGRATION_16_17,
                    )
                    .build()

                // Validate opening with encryption key without fallback
                try {
                    val sdb = db.openHelper.writableDatabase
                    sdb.query("SELECT count(*) FROM sqlite_master").use { cursor ->
                        cursor.moveToFirst()
                    }
                } catch (e: Throwable) {
                    db.close()
                    throw MLSStorageInitializationException.CorruptDatabase(
                        "Failed to open/validate Room database for $normalized: ${e.message}",
                        e,
                    )
                }
                db
            }
        }

        /**
         * Get or create database encryption key bytes.
         */
        private fun getOrCreateDatabaseKey(context: Context, userDID: String? = null): ByteArray {
            return KeyStoreManager(context.applicationContext).getOrCreateDatabaseKey(userDID)
        }

        /**
         * Close and remove the per-DID database instance for [userDID].
         */
        fun close(userDID: String) {
            val normalized = MLSStorageGeneration.normalizeDid(userDID)
            instances.remove(normalized)?.close()
        }

        /**
         * Delete the clean Room database files, sidecars, Room key, and Room marker for [userDID] and drop its cached instance.
         * Room-scoped — does not touch Rust state, content-root key, or keychain preferences.
         */
        fun deleteDatabase(context: Context, userDID: String) {
            val normalized = MLSStorageGeneration.normalizeDid(userDID)
            instances.remove(normalized)?.close()
            val keyStoreManager = KeyStoreManager(context.applicationContext)
            val roomDbName = MLSStorageGeneration.roomDatabaseName(normalized)
            context.deleteDatabase(roomDbName)
            val roomDbFile = context.getDatabasePath(roomDbName)
            val sidecarExtensions = listOf("", "-wal", "-shm", "-journal", ".wal", ".shm", ".journal")
            for (ext in sidecarExtensions) {
                val f = File(roomDbFile.path + ext)
                if (f.exists()) {
                    f.delete()
                }
            }
            keyStoreManager.deleteDatabaseKey(MLSStorageGeneration.KIND_ROOM_DB, normalized)
            val roomMarker = MLSStorageGeneration.markerFile(context.applicationContext, MLSStorageGeneration.KIND_ROOM_DB, normalized)
            if (roomMarker.exists()) {
                roomMarker.delete()
            }
        }

        /**
         * Delete all clean MLS account state across Room, Rust, keys, and credentials,
         * ensuring active MLS client sessions are shut down first.
         */
        fun resetAccount(context: Context, userDID: String, mlsClient: blue.catbird.mls.MLSClient? = null) {
            val normalized = MLSStorageGeneration.normalizeDid(userDID)
            instances.remove(normalized)?.close()
            mlsClient?.let { client ->
                if (client.currentUserDid == normalized) {
                    client.shutdown()
                }
            }
            val keyStoreManager = KeyStoreManager(context.applicationContext)
            MLSStorageCoordinator.coordinateReset(
                context = context.applicationContext,
                userDid = normalized,
                keyStoreManager = keyStoreManager,
            )
        }
        /**
         * Delete the clean encryption master keys from Android Keystore.
         */
        fun deleteEncryptionKey(context: Context? = null) {
            if (context != null) {
                KeyStoreManager(context.applicationContext).deleteMasterKey()
            } else {
                try {
                    val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply {
                        load(null)
                    }
                    if (keyStore.containsAlias(MLSStorageGeneration.MASTER_KEY_ALIAS)) {
                        keyStore.deleteEntry(MLSStorageGeneration.MASTER_KEY_ALIAS)
                    }
                    if (keyStore.containsAlias(MLSStorageGeneration.CONTENT_ROOT_MASTER_KEY_ALIAS)) {
                        keyStore.deleteEntry(MLSStorageGeneration.CONTENT_ROOT_MASTER_KEY_ALIAS)
                    }
                    if (keyStore.containsAlias(MLSStorageGeneration.KEYCHAIN_MASTER_KEY_ALIAS)) {
                        keyStore.deleteEntry(MLSStorageGeneration.KEYCHAIN_MASTER_KEY_ALIAS)
                    }
                    if (keyStore.containsAlias(MLSStorageGeneration.CREDENTIALS_MASTER_KEY_ALIAS)) {
                        keyStore.deleteEntry(MLSStorageGeneration.CREDENTIALS_MASTER_KEY_ALIAS)
                    }
                } catch (_: Exception) {}
            }
        }
    }
}

/**
 * Type converters for Room database
 *
 * Handles conversion between database types and Kotlin types
 */
object DatabaseConverters {

    /**
     * Convert timestamp to Date
     */
    @androidx.room.TypeConverter
    fun fromTimestamp(value: Long?): java.util.Date? {
        return value?.let { java.util.Date(it) }
    }

    /**
     * Convert Date to timestamp
     */
    @androidx.room.TypeConverter
    fun dateToTimestamp(date: java.util.Date?): Long? {
        return date?.time
    }
}
