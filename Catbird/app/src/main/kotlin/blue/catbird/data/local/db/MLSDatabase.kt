package blue.catbird.data.local.db

import android.content.Context
import java.io.File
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
        private val sqlCipherLoaded = java.util.concurrent.atomic.AtomicBoolean(false)

        fun ensureSqlCipherLoaded(context: Context? = null) {
            if (sqlCipherLoaded.compareAndSet(false, true)) {
                try {
                    System.loadLibrary("sqlcipher")
                } catch (e: Throwable) {
                    timber.log.Timber.w(e, "System.loadLibrary(\"sqlcipher\"): ${e.message}")
                }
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
        fun create(context: Context, userDID: String, sessionRevision: Long? = null, keyStoreManager: KeyStoreManager? = null): MLSDatabase {
            val normalized = MLSStorageGeneration.normalizeDid(userDID)
            return instances.computeIfAbsent(normalized) { buildDatabase(context, it, sessionRevision, keyStoreManager) }
        }

        /**
         * Build the database with SQLCipher encryption under the clean storage coordinator.
         */
        private fun buildDatabase(context: Context, userDID: String, sessionRevision: Long? = null, customKeyStoreManager: KeyStoreManager? = null): MLSDatabase {
            ensureSqlCipherLoaded(context)
            val normalized = MLSStorageGeneration.normalizeDid(userDID)
            val keyStoreManager = customKeyStoreManager ?: KeyStoreManager(context.applicationContext)
            return MLSStorageCoordinator.coordinateOpen(
                context = context.applicationContext,
                kind = MLSStorageGeneration.KIND_ROOM_DB,
                userDid = normalized,
                keyStoreManager = keyStoreManager,
                closeOnFailure = { db -> runCatching { db.close() } },
                revision = sessionRevision,
            ) { attemptUuid, isFirstCreation ->
                val passphrase = keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, normalized, sessionRevision = sessionRevision)
                val factory = SupportOpenHelperFactory(passphrase)
                val dbName = MLSStorageGeneration.roomDatabaseName(normalized)

                if (!isFirstCreation) {
                    // Preflight direct SQLCipher SQLiteDatabase.openDatabase in OPEN_READONLY mode
                    val dbFile = File(context.applicationContext.getDatabasePath(dbName).path)
                    val sqliteDb = try {
                        net.zetetic.database.sqlcipher.SQLiteDatabase.openDatabase(
                            dbFile.absolutePath,
                            passphrase,
                            null,
                            net.zetetic.database.sqlcipher.SQLiteDatabase.OPEN_READONLY,
                            null,
                        )
                    } catch (e: Throwable) {
                        throw MLSStorageInitializationException.CorruptDatabase(
                            "Failed to open SQLCipher database in read-only mode for $normalized: ${e.message}",
                            e,
                        )
                    }

                    try {
                        validateRoomSchema(sqliteDb, normalized)
                    } catch (e: Throwable) {
                        sqliteDb.close()
                        if (e is MLSStorageInitializationException) throw e
                        throw MLSStorageInitializationException.CorruptDatabase(
                            "Failed read-only schema validation for $normalized: ${e.message}",
                            e,
                        )
                    } finally {
                        sqliteDb.close()
                    }

                    // Build Room database without registering migrations or destructive fallback
                    val db = Room.databaseBuilder(
                        context.applicationContext,
                        MLSDatabase::class.java,
                        dbName,
                    )
                        .openHelperFactory(factory)
                        .build()

                    try {
                        val sdb = db.openHelper.writableDatabase
                        sdb.query("SELECT count(*) FROM sqlite_master").use { cursor ->
                            cursor.moveToFirst()
                        }
                    } catch (e: Throwable) {
                        db.close()
                        throw MLSStorageInitializationException.CorruptDatabase(
                            "Failed to open Room database for $normalized: ${e.message}",
                            e,
                        )
                    }
                    db
                } else {
                    // First creation: normal builder with migrations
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

                    try {
                        val sdb = db.openHelper.writableDatabase
                        sdb.query("SELECT count(*) FROM sqlite_master").use { cursor ->
                            cursor.moveToFirst()
                        }
                    } catch (e: Throwable) {
                        db.close()
                        throw MLSStorageInitializationException.CorruptDatabase(
                            "Failed to open/create Room database for $normalized: ${e.message}",
                            e,
                        )
                    }
                    db
                }
            }
        }

        data class ExpectedColumn(val name: String, val type: String, val notNull: Boolean, val pk: Int, val defaultValue: String? = null)
        data class ExpectedForeignKey(val table: String, val onDelete: String, val onUpdate: String, val from: List<String>, val to: List<String>)
        data class IndexKeyColumn(val name: String, val desc: Boolean = false, val collation: String = "BINARY")
        data class ExpectedIndex(val name: String, val unique: Boolean, val columns: List<IndexKeyColumn>, val partial: Boolean = false)
        private fun expectedIndex(name: String, unique: Boolean, columnNames: List<String>, partial: Boolean = false): ExpectedIndex =
            ExpectedIndex(name, unique, columnNames.map { IndexKeyColumn(it, desc = false, collation = "BINARY") }, partial)

        internal fun validateRoomSchema(db: SupportSQLiteDatabase, normalized: String) {
            validateRoomSchemaCore({ sql -> db.query(sql) }, normalized)
        }

        internal fun validateRoomSchema(db: net.zetetic.database.sqlcipher.SQLiteDatabase, normalized: String) {
            validateRoomSchemaCore({ sql -> db.rawQuery(sql, null) }, normalized)
        }

        internal fun validateRoomSchemaCore(query: (String) -> android.database.Cursor, normalized: String) {
            // 0a. SQLCipher HMAC/crypto integrity check (zero rows = clean; any row = corruption)
            try {
                query("PRAGMA cipher_integrity_check").use { cursor ->
                    if (cursor.moveToFirst()) {
                        val error = cursor.getString(0)
                        throw MLSStorageInitializationException.CorruptDatabase(
                            "SQLCipher cipher_integrity_check failed for $normalized: $error"
                        )
                    }
                }
            } catch (e: Throwable) {
                if (e is MLSStorageInitializationException) throw e
                throw MLSStorageInitializationException.CorruptDatabase(
                    "SQLCipher cipher_integrity_check query error for $normalized: ${e.message}",
                    e,
                )
            }

            // 0b. SQLite B-Tree full integrity check (must return exactly 1 row with "ok")
            try {
                val integrityRows = mutableListOf<String>()
                query("PRAGMA integrity_check").use { cursor ->
                    while (cursor.moveToNext()) {
                        integrityRows.add(cursor.getString(0))
                    }
                }
                if (integrityRows.size != 1 || !integrityRows[0].equals("ok", ignoreCase = true)) {
                    throw MLSStorageInitializationException.CorruptDatabase(
                        "SQLite integrity_check failed for $normalized: ${integrityRows.joinToString("; ")}"
                    )
                }
            } catch (e: Throwable) {
                if (e is MLSStorageInitializationException) throw e
                throw MLSStorageInitializationException.CorruptDatabase(
                    "SQLite integrity_check query failed for $normalized: ${e.message}",
                    e,
                )
            }

            // 1. Validate user_version == 17
            val version = query("PRAGMA user_version").use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else -1
            }
            if (version != 17) {
                throw MLSStorageInitializationException.CorruptDatabase(
                    "Room database schema version mismatch for $normalized: expected 17, got $version"
                )
            }

            // 2. Validate room_master_table identity_hash
            val identityHash = try {
                query("SELECT identity_hash FROM room_master_table WHERE id = 42").use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            } catch (e: Throwable) {
                throw MLSStorageInitializationException.CorruptDatabase(
                    "Failed to read room_master_table for $normalized: ${e.message}",
                    e,
                )
            }
            if (identityHash != "dc914e1ad7d37623070232a3ee02aa2b") {
                throw MLSStorageInitializationException.CorruptDatabase(
                    "Room database identity hash mismatch for $normalized: expected dc914e1ad7d37623070232a3ee02aa2b, got $identityHash"
                )
            }

            // 3. Exact table descriptors for all 14 entity tables
            val expectedTables = mapOf(
                "conversations" to listOf(
                    ExpectedColumn("conversationID", "TEXT", true, 1),
                    ExpectedColumn("currentUserDID", "TEXT", true, 0),
                    ExpectedColumn("groupId", "BLOB", true, 0),
                    ExpectedColumn("epoch", "INTEGER", true, 0),
                    ExpectedColumn("joinEpoch", "INTEGER", true, 0),
                    ExpectedColumn("title", "TEXT", false, 0),
                    ExpectedColumn("avatarURL", "TEXT", false, 0),
                    ExpectedColumn("createdAt", "INTEGER", true, 0),
                    ExpectedColumn("updatedAt", "INTEGER", true, 0),
                    ExpectedColumn("lastMessageAt", "INTEGER", false, 0),
                    ExpectedColumn("isActive", "INTEGER", true, 0),
                    ExpectedColumn("needsRejoin", "INTEGER", true, 0),
                    ExpectedColumn("rejoinRequestedAt", "INTEGER", false, 0),
                    ExpectedColumn("description", "TEXT", false, 0),
                    ExpectedColumn("mutedUntil", "INTEGER", false, 0),
                    ExpectedColumn("lastSyncedSeq", "INTEGER", true, 0),
                    ExpectedColumn("resetPending", "INTEGER", true, 0),
                    ExpectedColumn("unrecoverableLocal", "INTEGER", true, 0),
                    ExpectedColumn("rejoinAttempts", "INTEGER", true, 0),
                    ExpectedColumn("resetGeneration", "INTEGER", true, 0),
                    ExpectedColumn("resetPendingTargetGroupId", "TEXT", false, 0),
                    ExpectedColumn("resetPendingGeneration", "INTEGER", false, 0),
                    ExpectedColumn("pendingResetNotifiedAtMs", "INTEGER", false, 0),
                    ExpectedColumn("orchestratorState", "TEXT", false, 0),
                    ExpectedColumn("isQuarantined", "INTEGER", true, 0),
                    ExpectedColumn("quarantineReasonTag", "TEXT", false, 0),
                    ExpectedColumn("quarantineSinceMs", "INTEGER", false, 0),
                    ExpectedColumn("quarantineSuspectedDids", "TEXT", false, 0),
                ),
                "conversation_aliases" to listOf(
                    ExpectedColumn("ownerUserDID", "TEXT", true, 1),
                    ExpectedColumn("aliasKind", "TEXT", true, 2),
                    ExpectedColumn("aliasID", "TEXT", true, 3),
                    ExpectedColumn("canonicalConversationID", "TEXT", true, 0),
                    ExpectedColumn("groupId", "BLOB", true, 0),
                    ExpectedColumn("incarnationEpoch", "INTEGER", true, 0),
                    ExpectedColumn("resetGeneration", "INTEGER", true, 0),
                    ExpectedColumn("retiredAt", "INTEGER", false, 0),
                ),
                "messages" to listOf(
                    ExpectedColumn("messageID", "TEXT", true, 1),
                    ExpectedColumn("currentUserDID", "TEXT", true, 0),
                    ExpectedColumn("conversationID", "TEXT", true, 0),
                    ExpectedColumn("cryptoBindingConversationID", "TEXT", false, 0),
                    ExpectedColumn("senderDID", "TEXT", true, 0),
                    ExpectedColumn("plaintext", "TEXT", false, 0),
                    ExpectedColumn("embedDataJSON", "BLOB", false, 0),
                    ExpectedColumn("ciphertext", "BLOB", false, 0),
                    ExpectedColumn("contentType", "TEXT", true, 0),
                    ExpectedColumn("sentAt", "INTEGER", true, 0),
                    ExpectedColumn("epoch", "INTEGER", true, 0),
                    ExpectedColumn("sequenceNumber", "INTEGER", true, 0),
                    ExpectedColumn("authenticatedData", "BLOB", false, 0),
                    ExpectedColumn("signature", "BLOB", false, 0),
                    ExpectedColumn("isDelivered", "INTEGER", true, 0),
                    ExpectedColumn("isRead", "INTEGER", true, 0),
                    ExpectedColumn("isSent", "INTEGER", true, 0),
                    ExpectedColumn("sendAttempts", "INTEGER", true, 0),
                    ExpectedColumn("error", "TEXT", false, 0),
                    ExpectedColumn("processingState", "TEXT", true, 0),
                    ExpectedColumn("gapBefore", "INTEGER", true, 0),
                    ExpectedColumn("plaintextExpired", "INTEGER", true, 0),
                    ExpectedColumn("systemMessageType", "TEXT", false, 0),
                    ExpectedColumn("actorDid", "TEXT", false, 0),
                    ExpectedColumn("targetDid", "TEXT", false, 0),
                    ExpectedColumn("readByCount", "INTEGER", true, 0),
                    ExpectedColumn("payload_encrypted", "BLOB", false, 0),
                    ExpectedColumn("entry_hmac", "BLOB", false, 0),
                    ExpectedColumn("payload_key_version", "INTEGER", false, 0),
                    ExpectedColumn("is_tombstone", "INTEGER", true, 0, "0"),
                    ExpectedColumn("deleted_at", "INTEGER", false, 0),
                ),
                "members" to listOf(
                    ExpectedColumn("memberID", "TEXT", true, 1),
                    ExpectedColumn("conversationID", "TEXT", true, 0),
                    ExpectedColumn("currentUserDID", "TEXT", true, 0),
                    ExpectedColumn("did", "TEXT", true, 0),
                    ExpectedColumn("handle", "TEXT", false, 0),
                    ExpectedColumn("displayName", "TEXT", false, 0),
                    ExpectedColumn("avatar", "TEXT", false, 0),
                    ExpectedColumn("leafIndex", "INTEGER", true, 0),
                    ExpectedColumn("credentialData", "BLOB", false, 0),
                    ExpectedColumn("signaturePublicKey", "BLOB", false, 0),
                    ExpectedColumn("addedAt", "INTEGER", true, 0),
                    ExpectedColumn("updatedAt", "INTEGER", true, 0),
                    ExpectedColumn("removedAt", "INTEGER", false, 0),
                    ExpectedColumn("isActive", "INTEGER", true, 0),
                    ExpectedColumn("role", "TEXT", true, 0),
                    ExpectedColumn("capabilitiesJSON", "BLOB", false, 0),
                ),
                "epoch_keys" to listOf(
                    ExpectedColumn("epochKeyID", "TEXT", true, 1),
                    ExpectedColumn("conversationID", "TEXT", true, 0),
                    ExpectedColumn("currentUserDID", "TEXT", true, 0),
                    ExpectedColumn("epoch", "INTEGER", true, 0),
                    ExpectedColumn("keyMaterial", "BLOB", true, 0),
                    ExpectedColumn("createdAt", "INTEGER", true, 0),
                    ExpectedColumn("expiresAt", "INTEGER", false, 0),
                    ExpectedColumn("isActive", "INTEGER", true, 0),
                ),
                "reactions" to listOf(
                    ExpectedColumn("id", "INTEGER", true, 1),
                    ExpectedColumn("messageId", "TEXT", true, 0),
                    ExpectedColumn("conversationId", "TEXT", true, 0),
                    ExpectedColumn("senderDid", "TEXT", true, 0),
                    ExpectedColumn("emoji", "TEXT", true, 0),
                    ExpectedColumn("action", "TEXT", true, 0),
                    ExpectedColumn("createdAt", "INTEGER", true, 0),
                ),
                "pending_messages" to listOf(
                    ExpectedColumn("messageId", "TEXT", true, 1),
                    ExpectedColumn("conversationId", "TEXT", true, 0),
                    ExpectedColumn("plaintextHash", "TEXT", true, 0),
                    ExpectedColumn("createdAt", "INTEGER", true, 0),
                ),
                "own_commits" to listOf(
                    ExpectedColumn("commitHash", "TEXT", true, 1),
                    ExpectedColumn("createdAt", "INTEGER", true, 0),
                ),
                "membership_events" to listOf(
                    ExpectedColumn("id", "TEXT", true, 1),
                    ExpectedColumn("conversationID", "TEXT", true, 0),
                    ExpectedColumn("currentUserDID", "TEXT", true, 0),
                    ExpectedColumn("memberDID", "TEXT", true, 0),
                    ExpectedColumn("eventType", "TEXT", true, 0),
                    ExpectedColumn("timestamp", "INTEGER", true, 0),
                    ExpectedColumn("actorDID", "TEXT", false, 0),
                    ExpectedColumn("epoch", "INTEGER", true, 0),
                ),
                "recovery_backoff" to listOf(
                    ExpectedColumn("ownerUserDID", "TEXT", true, 1),
                    ExpectedColumn("conversationId", "TEXT", true, 2),
                    ExpectedColumn("failedRejoinCount", "INTEGER", true, 0),
                    ExpectedColumn("lastAttemptAtMs", "INTEGER", true, 0),
                    ExpectedColumn("quarantinedUntilMs", "INTEGER", false, 0),
                ),
                "recovery_global_state" to listOf(
                    ExpectedColumn("ownerUserDID", "TEXT", true, 1),
                    ExpectedColumn("id", "INTEGER", true, 2),
                    ExpectedColumn("lastGlobalRejoinAttemptAtMs", "INTEGER", false, 0),
                ),
                "pending_local_deletes" to listOf(
                    ExpectedColumn("ownerUserDID", "TEXT", true, 1),
                    ExpectedColumn("conversationId", "TEXT", true, 2),
                    ExpectedColumn("groupIdHex", "TEXT", false, 0),
                    ExpectedColumn("markedAtMs", "INTEGER", true, 0),
                ),
                "bluesky_conversations" to listOf(
                    ExpectedColumn("convoId", "TEXT", true, 1),
                    ExpectedColumn("ownerDid", "TEXT", true, 0),
                    ExpectedColumn("title", "TEXT", true, 0),
                    ExpectedColumn("lastMessagePreview", "TEXT", false, 0),
                    ExpectedColumn("lastActivityAt", "INTEGER", true, 0),
                    ExpectedColumn("unreadCount", "INTEGER", true, 0),
                    ExpectedColumn("avatarUrl", "TEXT", false, 0),
                    ExpectedColumn("isMuted", "INTEGER", true, 0),
                    ExpectedColumn("convoJson", "TEXT", true, 0),
                    ExpectedColumn("updatedAt", "INTEGER", true, 0),
                ),
                "sequencer_receipts" to listOf(
                    ExpectedColumn("tenantKey", "TEXT", true, 1),
                    ExpectedColumn("convoId", "TEXT", true, 2),
                    ExpectedColumn("epoch", "INTEGER", true, 3),
                    ExpectedColumn("sequencerTerm", "INTEGER", true, 4),
                    ExpectedColumn("commitHash", "BLOB", true, 5),
                    ExpectedColumn("sequencerDid", "TEXT", true, 0),
                    ExpectedColumn("issuedAt", "INTEGER", true, 0),
                    ExpectedColumn("signature", "BLOB", true, 0),
                ),
            )

            // 4. Exact table set check: reject extra or missing tables
            val allowedTables = expectedTables.keys + setOf("room_master_table", "sqlite_sequence", "android_metadata")
            val actualTables = mutableSetOf<String>()
            query("SELECT name FROM sqlite_master WHERE type = 'table'").use { cursor ->
                while (cursor.moveToNext()) {
                    actualTables.add(cursor.getString(0))
                }
            }
            for (t in expectedTables.keys) {
                if (!actualTables.contains(t)) {
                    throw MLSStorageInitializationException.CorruptDatabase(
                        "Room database missing expected table '$t' for $normalized"
                    )
                }
            }
            for (t in actualTables) {
                if (!allowedTables.contains(t)) {
                    throw MLSStorageInitializationException.CorruptDatabase(
                        "Room database contains disallowed extra table '$t' for $normalized"
                    )
                }
            }

            // 4b. Reject any disallowed triggers or views in sqlite_master
            query("SELECT type, name FROM sqlite_master WHERE type IN ('trigger', 'view')").use { cursor ->
                while (cursor.moveToNext()) {
                    val objType = cursor.getString(0)
                    val objName = cursor.getString(1)
                    throw MLSStorageInitializationException.CorruptDatabase(
                        "Room database contains disallowed $objType '$objName' for $normalized"
                    )
                }
            }

            // 4c. Inspect every expected table including empty tables (ensures readable and SQL-valid)
            for (t in expectedTables.keys) {
                try {
                    query("SELECT 1 FROM `$t` LIMIT 1").use { }
                } catch (e: Throwable) {
                    throw MLSStorageInitializationException.CorruptDatabase(
                        "Room database table '$t' cannot be queried (corrupt or unreadable) for $normalized: ${e.message}",
                        e,
                    )
                }
            }

            // 5. Exact column checks
            for ((tableName, expectedColumns) in expectedTables) {
                val existingColumns = mutableMapOf<String, ExpectedColumn>()
                query("PRAGMA table_info(`$tableName`)").use { cursor ->
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(1)
                        val type = cursor.getString(2)
                        val notNull = cursor.getInt(3) == 1
                        val dfltValue = cursor.getString(4)
                        val pk = cursor.getInt(5)
                        existingColumns[name] = ExpectedColumn(name, type, notNull, pk, dfltValue)
                    }
                }

                if (existingColumns.size != expectedColumns.size) {
                    throw MLSStorageInitializationException.CorruptDatabase(
                        "Room database table '$tableName' column count mismatch for $normalized: expected ${expectedColumns.size}, got ${existingColumns.size}"
                    )
                }

                for (expected in expectedColumns) {
                    val actual = existingColumns[expected.name]
                        ?: throw MLSStorageInitializationException.CorruptDatabase(
                            "Room database table '$tableName' missing expected column '${expected.name}' for $normalized"
                        )
                    if (!actual.type.equals(expected.type, ignoreCase = true) ||
                        actual.notNull != expected.notNull ||
                        actual.pk != expected.pk ||
                        actual.defaultValue != expected.defaultValue
                    ) {
                        throw MLSStorageInitializationException.CorruptDatabase(
                            "Room database table '$tableName' column '${expected.name}' definition mismatch for $normalized: expected $expected, got $actual"
                        )
                    }
                }
            }

            // 6. AUTOINCREMENT check on reactions table
            val reactionsSql = query("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'reactions'").use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
            if (reactionsSql == null || !reactionsSql.contains("AUTOINCREMENT", ignoreCase = true)) {
                throw MLSStorageInitializationException.CorruptDatabase(
                    "Room database table 'reactions' missing AUTOINCREMENT constraint for $normalized"
                )
            }

            // 7. Exact index descriptors for all 14 entity tables
            val expectedIndices = mapOf(
                "conversations" to listOf(
                    expectedIndex("index_conversations_currentUserDID", false, listOf("currentUserDID")),
                    expectedIndex("index_conversations_conversationID_currentUserDID", true, listOf("conversationID", "currentUserDID")),
                    expectedIndex("index_conversations_currentUserDID_groupId", true, listOf("currentUserDID", "groupId")),
                    expectedIndex("index_conversations_lastMessageAt", false, listOf("lastMessageAt")),
                ),
                "conversation_aliases" to listOf(
                    expectedIndex("index_conversation_aliases_canonicalConversationID", false, listOf("canonicalConversationID")),
                    expectedIndex("index_conversation_aliases_canonicalConversationID_ownerUserDID", false, listOf("canonicalConversationID", "ownerUserDID")),
                    expectedIndex("index_conversation_aliases_ownerUserDID_canonicalConversationID", false, listOf("ownerUserDID", "canonicalConversationID")),
                    expectedIndex("index_conversation_aliases_ownerUserDID_groupId", false, listOf("ownerUserDID", "groupId")),
                ),
                "messages" to listOf(
                    expectedIndex("index_messages_conversationID", false, listOf("conversationID")),
                    expectedIndex("index_messages_cryptoBindingConversationID", false, listOf("cryptoBindingConversationID")),
                    expectedIndex("index_messages_currentUserDID", false, listOf("currentUserDID")),
                    expectedIndex("index_messages_senderDID", false, listOf("senderDID")),
                    expectedIndex("index_messages_epoch", false, listOf("epoch")),
                    expectedIndex("index_messages_sequenceNumber", false, listOf("sequenceNumber")),
                    expectedIndex("index_messages_sentAt", false, listOf("sentAt")),
                ),
                "members" to listOf(
                    expectedIndex("index_members_conversationID", false, listOf("conversationID")),
                    expectedIndex("index_members_currentUserDID", false, listOf("currentUserDID")),
                    expectedIndex("index_members_did", false, listOf("did")),
                    expectedIndex("index_members_isActive", false, listOf("isActive")),
                ),
                "epoch_keys" to listOf(
                    expectedIndex("index_epoch_keys_conversationID", false, listOf("conversationID")),
                    expectedIndex("index_epoch_keys_currentUserDID", false, listOf("currentUserDID")),
                    expectedIndex("index_epoch_keys_epoch", false, listOf("epoch")),
                    expectedIndex("index_epoch_keys_isActive", false, listOf("isActive")),
                ),
                "reactions" to listOf(
                    expectedIndex("index_reactions_messageId", false, listOf("messageId")),
                    expectedIndex("index_reactions_conversationId", false, listOf("conversationId")),
                    expectedIndex("index_reactions_messageId_senderDid_emoji", true, listOf("messageId", "senderDid", "emoji")),
                ),
                "pending_messages" to emptyList(),
                "own_commits" to emptyList(),
                "membership_events" to listOf(
                    expectedIndex("index_membership_events_conversationID", false, listOf("conversationID")),
                    expectedIndex("index_membership_events_conversationID_timestamp", false, listOf("conversationID", "timestamp")),
                ),
                "recovery_backoff" to emptyList(),
                "recovery_global_state" to emptyList(),
                "pending_local_deletes" to emptyList(),
                "bluesky_conversations" to listOf(
                    expectedIndex("index_bluesky_conversations_ownerDid", false, listOf("ownerDid")),
                    expectedIndex("index_bluesky_conversations_lastActivityAt", false, listOf("lastActivityAt")),
                ),
                "sequencer_receipts" to listOf(
                    expectedIndex("index_sequencer_receipts_tenantKey_convoId", false, listOf("tenantKey", "convoId")),
                ),
            )

            for (tableName in expectedTables.keys) {
                val indices = expectedIndices[tableName] ?: emptyList()
                val existingIndices = mutableMapOf<String, ExpectedIndex>()
                val autoIndices = mutableMapOf<String, ExpectedIndex>()
                query("PRAGMA index_list(`$tableName`)").use { listCursor ->
                    while (listCursor.moveToNext()) {
                        val name = listCursor.getString(1)
                        val unique = listCursor.getInt(2) == 1
                        val partial = if (listCursor.columnCount > 4) listCursor.getInt(4) == 1 else false
                        val cols = mutableListOf<IndexKeyColumn>()
                        query("PRAGMA index_xinfo(`$name`)").use { xinfoCursor ->
                            while (xinfoCursor.moveToNext()) {
                                val isKey = xinfoCursor.getInt(5) == 1
                                if (isKey) {
                                    val colName = xinfoCursor.getString(2)
                                    val desc = xinfoCursor.getInt(3) == 1
                                    val coll = xinfoCursor.getString(4) ?: "BINARY"
                                    if (colName != null) {
                                        cols.add(IndexKeyColumn(colName, desc, coll))
                                    }
                                }
                            }
                        }
                        val descriptor = ExpectedIndex(name, unique, cols, partial)
                        if (name.startsWith("sqlite_autoindex_")) {
                            autoIndices[name] = descriptor
                        } else {
                            existingIndices[name] = descriptor
                        }
                    }
                }
                // Reject extra UNIQUE autoindexes beyond the single expected PK autoindex (0 for single INTEGER PK)
                val pkColumns = expectedTables[tableName]?.filter { it.pk > 0 }?.sortedBy { it.pk } ?: emptyList()
                val isSingleIntegerPk = pkColumns.size == 1 && pkColumns[0].type.equals("INTEGER", ignoreCase = true)
                val expectedAutoIndexCount = if (isSingleIntegerPk || pkColumns.isEmpty()) 0 else 1
                val expectedPkColumnNames = pkColumns.map { it.name }

                if (autoIndices.size != expectedAutoIndexCount) {
                    throw MLSStorageInitializationException.CorruptDatabase(
                        "Room database table '$tableName' has ${autoIndices.size} autoindexes (expected $expectedAutoIndexCount) for $normalized"
                    )
                }

                val expectedAutoIndexColumns = expectedPkColumnNames.map { IndexKeyColumn(it, desc = false, collation = "BINARY") }
                if (expectedAutoIndexCount == 1) {
                    val autoIndex = autoIndices.values.first()
                    if (autoIndex.partial || !autoIndex.unique || autoIndex.columns != expectedAutoIndexColumns) {
                        throw MLSStorageInitializationException.CorruptDatabase(
                            "Room database table '$tableName' primary key autoindex '${autoIndex.name}' definition mismatch for $normalized: expected unique PK columns $expectedAutoIndexColumns (partial=false), got unique=${autoIndex.unique} columns=${autoIndex.columns} partial=${autoIndex.partial}"
                        )
                    }
                }

                if (existingIndices.size != indices.size) {
                    throw MLSStorageInitializationException.CorruptDatabase(
                        "Room database table '$tableName' index count mismatch for $normalized: expected ${indices.size}, got ${existingIndices.size}"
                    )
                }

                for (expected in indices) {
                    val actual = existingIndices[expected.name]
                        ?: throw MLSStorageInitializationException.CorruptDatabase(
                            "Room database table '$tableName' missing expected index '${expected.name}' for $normalized"
                        )
                    if (actual.unique != expected.unique || actual.columns != expected.columns || actual.partial != expected.partial) {
                        throw MLSStorageInitializationException.CorruptDatabase(
                            "Room database table '$tableName' index '${expected.name}' mismatch for $normalized: expected $expected, got $actual"
                        )
                    }
                }
            }

            // 7b. Reject any rogue or unassociated explicit index in sqlite_master
            val allAllowedExplicitIndices = expectedIndices.values.flatten().associateBy { it.name }
            query("SELECT name, tbl_name FROM sqlite_master WHERE type = 'index'").use { cursor ->
                while (cursor.moveToNext()) {
                    val indexName = cursor.getString(0)
                    val tblName = cursor.getString(1)
                    if (indexName.startsWith("sqlite_autoindex_")) {
                        if (!expectedTables.containsKey(tblName)) {
                            throw MLSStorageInitializationException.CorruptDatabase(
                                "Room database contains disallowed autoindex '$indexName' on table '$tblName' for $normalized"
                            )
                        }
                    } else {
                        if (!allAllowedExplicitIndices.containsKey(indexName)) {
                            throw MLSStorageInitializationException.CorruptDatabase(
                                "Room database contains disallowed index '$indexName' on table '$tblName' for $normalized"
                            )
                        }
                    }
                }
            }

            // 8. Exact foreign key descriptors
            val expectedForeignKeys = mapOf(
                "conversation_aliases" to listOf(
                    ExpectedForeignKey("conversations", "CASCADE", "NO ACTION", listOf("canonicalConversationID", "ownerUserDID"), listOf("conversationID", "currentUserDID"))
                ),
                "messages" to listOf(
                    ExpectedForeignKey("conversations", "CASCADE", "NO ACTION", listOf("conversationID"), listOf("conversationID"))
                ),
                "members" to listOf(
                    ExpectedForeignKey("conversations", "CASCADE", "NO ACTION", listOf("conversationID"), listOf("conversationID"))
                ),
                "epoch_keys" to listOf(
                    ExpectedForeignKey("conversations", "CASCADE", "NO ACTION", listOf("conversationID"), listOf("conversationID"))
                ),
            )

            // 8b. Reject any foreign keys on tables that must have none
            val noFkTables = expectedTables.keys - expectedForeignKeys.keys
            for (tableName in noFkTables) {
                val fkCount = query("PRAGMA foreign_key_list(`$tableName`)").use { cursor -> cursor.count }
                if (fkCount > 0) {
                    throw MLSStorageInitializationException.CorruptDatabase(
                        "Room database table '$tableName' has $fkCount disallowed foreign keys for $normalized"
                    )
                }
            }

            for ((tableName, expectedFks) in expectedForeignKeys) {
                val existingFks = mutableListOf<ExpectedForeignKey>()
                query("PRAGMA foreign_key_list(`$tableName`)").use { cursor ->
                    val grouped = mutableMapOf<Int, MutableList<Pair<String, String>>>()
                    val meta = mutableMapOf<Int, Triple<String, String, String>>()
                    while (cursor.moveToNext()) {
                        val id = cursor.getInt(0)
                        val table = cursor.getString(2)
                        val from = cursor.getString(3)
                        val to = cursor.getString(4)
                        val onUpdate = cursor.getString(5)
                        val onDelete = cursor.getString(6)
                        grouped.computeIfAbsent(id) { mutableListOf() }.add(Pair(from, to))
                        meta[id] = Triple(table, onDelete, onUpdate)
                    }
                    for ((id, pairs) in grouped) {
                        val (table, onDelete, onUpdate) = meta[id]!!
                        val fromCols = pairs.map { it.first }
                        val toCols = pairs.map { it.second }
                        existingFks.add(ExpectedForeignKey(table, onDelete, onUpdate, fromCols, toCols))
                    }
                }

                if (existingFks.size != expectedFks.size) {
                    throw MLSStorageInitializationException.CorruptDatabase(
                        "Room database table '$tableName' foreign key count mismatch for $normalized: expected ${expectedFks.size}, got ${existingFks.size}"
                    )
                }

                for (expected in expectedFks) {
                    val matched = existingFks.any { actual ->
                        actual.table == expected.table &&
                            actual.onDelete.equals(expected.onDelete, ignoreCase = true) &&
                            actual.onUpdate.equals(expected.onUpdate, ignoreCase = true) &&
                            actual.from == expected.from &&
                            actual.to == expected.to
                    }
                    if (!matched) {
                        throw MLSStorageInitializationException.CorruptDatabase(
                            "Room database table '$tableName' missing expected foreign key $expected for $normalized"
                        )
                    }
                }
            }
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
            val roomLock = MLSStorageCoordinator.resourceLock(MLSStorageGeneration.KIND_ROOM_DB, normalized)
            synchronized(roomLock) {
                instances.remove(normalized)?.close()
                val keyStoreManager = KeyStoreManager(context.applicationContext)
                MLSStorageCoordinator.coordinateRoomDelete(context.applicationContext, normalized, keyStoreManager)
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
