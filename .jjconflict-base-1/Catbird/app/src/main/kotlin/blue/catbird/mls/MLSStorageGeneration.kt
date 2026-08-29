package blue.catbird.mls

import android.content.Context
import blue.catbird.crypto.KeyStoreManager
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

/**
 * Centralized generation token and resource naming for OpenMLS 0.9 clean storage.
 */
internal object MLSStorageGeneration {
    const val TOKEN = "mls-state-clean-v2-openmls-v09"
    const val KEY_SUFFIX = "clean-v2-openmls-v09"
    const val RUST_STORAGE_DIR = "mls-state-clean-v2-openmls-v09"
    const val ROOM_DB_PREFIX = "mls_database_clean-v2-openmls-v09"
    const val SECURE_PREFS_FILE = "catbird_secure_prefs_clean-v2-openmls-v09"
    const val MASTER_KEY_ALIAS = "_catbird_mls_master_key_clean-v2-openmls-v09"
    const val CONTENT_ROOT_MASTER_KEY_ALIAS = "_catbird_mls_content_root_master_key_clean-v2-openmls-v09"
    const val KEYCHAIN_MASTER_KEY_ALIAS = "_catbird_mls_keychain_master_key_clean-v2-openmls-v09"
    const val CREDENTIALS_MASTER_KEY_ALIAS = "_catbird_mls_credentials_master_key_clean-v2-openmls-v09"
    const val CREDENTIALS_PREFS_FILE = "catbird_mls_credentials_clean-v2-openmls-v09"
    const val MARKERS_DIR = "markers"

    const val KIND_RUST_STATE = "rust_mls_db"
    const val KIND_ROOM_DB = "room_mls_db"
    const val KIND_CREDENTIALS = "credentials"
    const val KIND_KEYCHAIN = "keychain"
    fun scoped(base: String): String = "${base}_${KEY_SUFFIX}"

    fun normalizeDid(userDid: String): String =
        userDid.trim().lowercase()

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
    fun computeKeyVerifier(keyBytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(keyBytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun isValidKeyVerifier(verifier: String?): Boolean {
        if (verifier == null || verifier.length != 64) return false
        return verifier.all { it in '0'..'9' || it in 'a'..'f' }
    }



    fun rustDatabaseDirectory(context: Context): File =
        File(context.filesDir, RUST_STORAGE_DIR)

    fun rustDatabaseFile(context: Context, userDid: String): File {
        val normalized = normalizeDid(userDid)
        return File(rustDatabaseDirectory(context), "${sha256Hex(normalized)}.db")
    }

    fun roomDatabaseName(userDid: String): String =
        "${ROOM_DB_PREFIX}_${sha256Hex(normalizeDid(userDid))}.db"

    fun roomDatabaseFile(context: Context, userDid: String): File =
        context.getDatabasePath(roomDatabaseName(userDid))
    fun databasePrefsName(kind: String, userDid: String?): String {
        val normalized = userDid?.let { normalizeDid(it) }
        return if (normalized != null) {
            "catbird_db_key_prefs_${kind}_${sha256Hex(normalized)}_$KEY_SUFFIX"
        } else {
            "catbird_db_key_prefs_${kind}_$KEY_SUFFIX"
        }
    }

    fun credentialsPrefsName(userDid: String): String {
        val normalized = normalizeDid(userDid)
        return "catbird_mls_credentials_${sha256Hex(normalized)}_$KEY_SUFFIX"
    }

    fun databaseKeyName(kind: String, userDid: String?): String {
        val normalized = userDid?.let { normalizeDid(it) }
        return if (normalized != null) {
            "db_key_${kind}_${sha256Hex(normalized)}_$KEY_SUFFIX"
        } else {
            "db_key_${kind}_$KEY_SUFFIX"
        }
    }

    fun contentRootPrefsName(userDid: String): String {
        val normalized = normalizeDid(userDid)
        return "catbird_content_root_prefs_${sha256Hex(normalized)}_$KEY_SUFFIX"
    }

    fun contentRootKeyAlias(userDid: String): String {
        val normalized = normalizeDid(userDid)
        return "mls_content_root_${sha256Hex(normalized)}_$KEY_SUFFIX"
    }

    fun keychainPrefsName(userDid: String): String {
        val normalized = normalizeDid(userDid)
        return "catbird_mls_keychain_${sha256Hex(normalized)}_$KEY_SUFFIX"
    }

    fun keychainItemKey(userDid: String, key: String): String {
        val normalized = normalizeDid(userDid)
        return "mls_${sha256Hex(normalized)}_${key}_$KEY_SUFFIX"
    }

    fun credentialsItemKey(userDid: String, key: String): String {
        val normalized = normalizeDid(userDid)
        return "${normalized}__${key}_$KEY_SUFFIX"
    }

    fun markersDirectory(context: Context): File =
        File(rustDatabaseDirectory(context), MARKERS_DIR)

    fun markerFile(context: Context, kind: String, userDid: String): File {
        val normalized = normalizeDid(userDid)
        return File(markersDirectory(context), "marker_${kind}_${sha256Hex(normalized)}.json")
    }

    fun databasePathHash(dbFile: File): String =
        sha256Hex(dbFile.absolutePath)
}

/**
 * Immutable initialization record representing progress through atomic first-winner database open.
 */
internal data class MLSInitializationRecord(
    val generationToken: String,
    val attemptUuid: String,
    val userDid: String,
    val databaseKind: String,
    val databasePathHash: String,
    val state: String, // "creating" | "complete"
    val createdAtMs: Long,
    val completedAtMs: Long? = null,
    val contentRootKeyVerifier: String? = null,
) {
    fun toJson(): String {
        val obj = JSONObject()
        obj.put("generationToken", generationToken)
        obj.put("attemptUuid", attemptUuid)
        obj.put("userDid", userDid)
        obj.put("databaseKind", databaseKind)
        obj.put("databasePathHash", databasePathHash)
        obj.put("state", state)
        obj.put("createdAtMs", createdAtMs)
        if (completedAtMs != null) {
            obj.put("completedAtMs", completedAtMs)
        }
        if (contentRootKeyVerifier != null) {
            obj.put("contentRootKeyVerifier", contentRootKeyVerifier)
        }
        return obj.toString()
    }

    companion object {
        fun fromJson(json: String): MLSInitializationRecord {
            val obj = JSONObject(json)
            return MLSInitializationRecord(
                generationToken = obj.getString("generationToken"),
                attemptUuid = obj.getString("attemptUuid"),
                userDid = obj.getString("userDid"),
                databaseKind = obj.getString("databaseKind"),
                databasePathHash = obj.getString("databasePathHash"),
                state = obj.getString("state"),
                createdAtMs = obj.getLong("createdAtMs"),
                completedAtMs = if (obj.has("completedAtMs") && !obj.isNull("completedAtMs")) obj.getLong("completedAtMs") else null,
                contentRootKeyVerifier = if (obj.has("contentRootKeyVerifier") && !obj.isNull("contentRootKeyVerifier")) obj.getString("contentRootKeyVerifier") else null,
            )
        }
    }
}

/**
 * Fail-closed errors for clean MLS storage initialization.
 */
internal sealed class MLSStorageInitializationException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause) {
    class IncompleteAttempt(message: String) : MLSStorageInitializationException(message)
    class MixedState(message: String) : MLSStorageInitializationException(message)
    class UnreadableState(message: String, cause: Throwable? = null) : MLSStorageInitializationException(message, cause)
    class InvalidMarker(message: String) : MLSStorageInitializationException(message)
    class CorruptDatabase(message: String, cause: Throwable? = null) : MLSStorageInitializationException(message, cause)
}

/**
 * Central coordinator enforcing fail-closed state evaluation, atomic first-winner initialization,
 * and clean account reset across Rust and Room MLS resources.
 */
internal object MLSStorageCoordinator {
    private val locks = java.util.concurrent.ConcurrentHashMap<String, Any>()
    private val tombstones = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val accountRevisions = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val activePermits = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun currentRevision(normalizedDid: String): Long =
        accountRevisions.computeIfAbsent(normalizedDid) { 1L }

    fun nextRevision(normalizedDid: String): Long =
        accountRevisions.compute(normalizedDid) { _, cur -> (cur ?: 0L) + 1L }!!

    fun acquirePermit(normalizedDid: String, expectedRevision: Long): Boolean {
        if (currentRevision(normalizedDid) != expectedRevision) return false
        activePermits[normalizedDid] = expectedRevision
        return true
    }

    fun releasePermit(normalizedDid: String) {
        activePermits.remove(normalizedDid)
    }
    fun isPermitted(normalizedDid: String, revision: Long): Boolean =
        activePermits[normalizedDid] == revision && currentRevision(normalizedDid) == revision

    fun isPermitted(normalizedDid: String): Boolean =
        activePermits.containsKey(normalizedDid) && activePermits[normalizedDid] == currentRevision(normalizedDid)
    fun isTombstoned(normalizedDid: String): Boolean =
        tombstones[normalizedDid] == true

    fun isInitializing(normalizedDid: String): Boolean =
        isPermitted(normalizedDid)

    fun markTombstoned(normalizedDid: String) {
        tombstones[normalizedDid] = true
        releasePermit(normalizedDid)
    }

    fun clearTombstoneForInitialization(normalizedDid: String, revision: Long? = null) {
        if (revision == null || currentRevision(normalizedDid) == revision) {
            tombstones.remove(normalizedDid)
        }
        releasePermit(normalizedDid)
    }

    fun clearAllTombstones() {
        tombstones.clear()
        accountRevisions.clear()
        activePermits.clear()
    }

    fun resourceLock(kind: String, normalizedDid: String): Any =
        locks.computeIfAbsent("$kind:$normalizedDid") { Any() }

    fun <T> coordinateOpen(
        context: Context,
        kind: String,
        userDid: String,
        keyStoreManager: KeyStoreManager,
        closeOnFailure: ((T) -> Unit)? = null,
        revision: Long? = null,
        createOrOpen: (attemptUuid: String, isFirstCreation: Boolean) -> T,
    ): T {
        val normalizedDid = MLSStorageGeneration.normalizeDid(userDid)
        val lock = resourceLock(kind, normalizedDid)

        return synchronized(lock) {
            if (revision != null && revision != currentRevision(normalizedDid)) {
                throw MLSStorageInitializationException.UnreadableState(
                    "Stale coordinateOpen call for $kind (${normalizedDid.take(16)}): revision $revision is obsolete (current is ${currentRevision(normalizedDid)})"
                )
            }
            val isPermitted = revision != null && isPermitted(normalizedDid, revision)
            if (isTombstoned(normalizedDid) && !isPermitted) {
                throw MLSStorageInitializationException.UnreadableState(
                    "Account ${normalizedDid.take(16)} is tombstoned/reset; cannot open $kind"
                )
            }
            val dbFile = when (kind) {
                MLSStorageGeneration.KIND_RUST_STATE -> MLSStorageGeneration.rustDatabaseFile(context, normalizedDid)
                MLSStorageGeneration.KIND_ROOM_DB -> MLSStorageGeneration.roomDatabaseFile(context, normalizedDid)
                else -> throw IllegalArgumentException("Unknown database kind: $kind")
            }
            val expectedPathHash = MLSStorageGeneration.databasePathHash(dbFile)
            val markerFile = MLSStorageGeneration.markerFile(context, kind, normalizedDid)
            // 1. Strict orphan sidecar detection: sidecar present without main DB is mixed state
            val sidecarExtensions = listOf("-wal", "-shm", "-journal", ".wal", ".shm", ".journal")
            val hasSidecars = sidecarExtensions.any { ext ->
                File(dbFile.path + ext).exists()
            }
            val dbExists = dbFile.exists()
            if (!dbExists && hasSidecars) {
                throw MLSStorageInitializationException.MixedState(
                    "Orphan database sidecars present without main database for $kind (${normalizedDid.take(16)})",
                )
            }

            // 2. Classify required keys per kind separately
            val (keyExists, hasMixedKeys) = when (kind) {
                MLSStorageGeneration.KIND_RUST_STATE -> {
                    val hasRustDbKey = keyStoreManager.hasDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, normalizedDid)
                    val hasContentRootKey = keyStoreManager.hasContentRootKey(normalizedDid)
                    val allPresent = hasRustDbKey && hasContentRootKey
                    val mixed = (hasRustDbKey && !hasContentRootKey) || (!hasRustDbKey && hasContentRootKey)
                    Pair(allPresent, mixed)
                }
                MLSStorageGeneration.KIND_ROOM_DB -> {
                    val hasRoomDbKey = keyStoreManager.hasDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, normalizedDid)
                    Pair(hasRoomDbKey, false)
                }
                else -> Pair(false, false)
            }

            if (hasMixedKeys) {
                throw MLSStorageInitializationException.MixedState(
                    "Mixed key material presence for $kind (${normalizedDid.take(16)})",
                )
            }

            // 3. Read and validate marker if present
            val marker: MLSInitializationRecord? = if (markerFile.exists()) {
                try {
                    val content = markerFile.readText(StandardCharsets.UTF_8)
                    val record = MLSInitializationRecord.fromJson(content)
                    if (record.generationToken != MLSStorageGeneration.TOKEN ||
                        record.userDid != normalizedDid ||
                        record.databaseKind != kind ||
                        record.databasePathHash != expectedPathHash
                    ) {
                        throw MLSStorageInitializationException.InvalidMarker(
                            "Marker binding mismatch for $kind (${normalizedDid.take(16)})",
                        )
                    }
                    record
                } catch (e: MLSStorageInitializationException) {
                    throw e
                } catch (e: Exception) {
                    throw MLSStorageInitializationException.UnreadableState(
                        "Failed to read or parse marker file for $kind: ${e.message}",
                        e,
                    )
                }
            } else {
                null
            }

            if (isTombstoned(normalizedDid)) {
                if (!isPermitted) {
                    throw MLSStorageInitializationException.UnreadableState(
                        "Account ${normalizedDid.take(16)} is tombstoned/reset; cannot open $kind"
                    )
                }
                if (dbExists || keyExists || marker != null) {
                    throw MLSStorageInitializationException.UnreadableState(
                        "Account ${normalizedDid.take(16)} is tombstoned and has non-absent resources; cannot reopen without clean reset"
                    )
                }
            }

            // 4. Evaluate state table
            if (dbExists && keyExists && marker != null && marker.state == "complete") {
                // Complete state -> validate content root key verifier on Rust state reopen
                if (kind == MLSStorageGeneration.KIND_RUST_STATE) {
                    val verifier = marker.contentRootKeyVerifier
                    if (!MLSStorageGeneration.isValidKeyVerifier(verifier)) {
                        throw MLSStorageInitializationException.InvalidMarker(
                            "Rust complete marker missing or malformed contentRootKeyVerifier for $kind (${normalizedDid.take(16)}): got '$verifier'",
                        )
                    }
                    val contentRootKey = keyStoreManager.getContentRootKey(normalizedDid)
                        ?: throw MLSStorageInitializationException.MixedState(
                            "Content root key missing on complete reopen for $kind (${normalizedDid.take(16)})",
                        )
                    val actualVerifier = MLSStorageGeneration.computeKeyVerifier(contentRootKey)
                    if (verifier != actualVerifier) {
                        throw MLSStorageInitializationException.InvalidMarker(
                            "Content root key verifier mismatch for $kind (${normalizedDid.take(16)}): expected $verifier, got $actualVerifier",
                        )
                    }
                }
                // Complete state -> open and validate
                return@synchronized createOrOpen(marker.attemptUuid, false)
            }

            if (marker != null && marker.state == "creating") {
                // Incomplete attempt from prior crash / restart -> fail closed
                throw MLSStorageInitializationException.IncompleteAttempt(
                    "Restarted during creating attempt ${marker.attemptUuid} for $kind (${normalizedDid.take(16)})",
                )
            }

            if (!dbExists && !keyExists && marker == null) {
                // All absent -> atomic first-winner creation!
                val attemptUuid = UUID.randomUUID().toString()
                val creatingRecord = MLSInitializationRecord(
                    generationToken = MLSStorageGeneration.TOKEN,
                    attemptUuid = attemptUuid,
                    userDid = normalizedDid,
                    databaseKind = kind,
                    databasePathHash = expectedPathHash,
                    state = "creating",
                    createdAtMs = System.currentTimeMillis(),
                )

                try {
                    markerFile.parentFile?.mkdirs()
                    val tempMarkerFile = File(markerFile.parentFile, "tmp_${attemptUuid}_${System.currentTimeMillis()}.json")
                    tempMarkerFile.writeText(creatingRecord.toJson(), StandardCharsets.UTF_8)
                    if (!tempMarkerFile.renameTo(markerFile)) {
                        tempMarkerFile.delete()
                        throw MLSStorageInitializationException.UnreadableState(
                            "Failed to atomically publish creating marker for $kind",
                        )
                    }
                } catch (e: Throwable) {
                    if (e is MLSStorageInitializationException) throw e
                    throw MLSStorageInitializationException.UnreadableState(
                        "Failed to atomically publish creating marker for $kind: ${e.message}",
                        e,
                    )
                }
                // Create and validate database under creating marker
                val result = try {
                    createOrOpen(attemptUuid, true)
                } catch (e: Throwable) {
                    Timber.e(e, "Failed to create and validate $kind under attempt $attemptUuid")
                    throw e
                }
                // Publish complete marker under single failure scope
                try {
                    // For Rust state, bind content root key verifier into complete marker
                    val contentRootVerifier = if (kind == MLSStorageGeneration.KIND_RUST_STATE) {
                        val contentRootKey = keyStoreManager.getContentRootKey(normalizedDid)
                            ?: throw MLSStorageInitializationException.UnreadableState(
                                "Content root key missing when publishing complete marker for $kind (${normalizedDid.take(16)})"
                            )
                        val verifier = MLSStorageGeneration.computeKeyVerifier(contentRootKey)
                        if (!MLSStorageGeneration.isValidKeyVerifier(verifier)) {
                            throw MLSStorageInitializationException.UnreadableState(
                                "Computed invalid content root key verifier for $kind (${normalizedDid.take(16)}): '$verifier'"
                            )
                        }
                        verifier
                    } else {
                        null
                    }

                    val completeRecord = creatingRecord.copy(
                        state = "complete",
                        completedAtMs = System.currentTimeMillis(),
                        contentRootKeyVerifier = contentRootVerifier,
                    )
                    val tempCompleteFile = File(markerFile.parentFile, "tmp_${attemptUuid}_complete.json")
                    tempCompleteFile.writeText(completeRecord.toJson(), StandardCharsets.UTF_8)
                    if (!tempCompleteFile.renameTo(markerFile)) {
                        tempCompleteFile.delete()
                        throw MLSStorageInitializationException.UnreadableState(
                            "Failed to atomically publish complete marker for $kind",
                        )
                    }
                } catch (e: Throwable) {
                    if (closeOnFailure != null) {
                        runCatching { closeOnFailure(result) }
                    } else if (result is AutoCloseable) {
                        runCatching { result.close() }
                    } else if (result is java.io.Closeable) {
                        runCatching { result.close() }
                    }
                    if (e is MLSStorageInitializationException) {
                        throw e
                    } else {
                        throw MLSStorageInitializationException.UnreadableState(
                            "Failed during complete verifier calculation or marker publication for $kind: ${e.message}",
                            e,
                        )
                    }
                }

                return@synchronized result
            }

            // Mixed states -> fail closed without mutation
            if (!dbExists && keyExists) {
                throw MLSStorageInitializationException.MixedState(
                    "Key material exists but database is missing for $kind (${normalizedDid.take(16)})",
                )
            }
            if (dbExists && !keyExists) {
                throw MLSStorageInitializationException.MixedState(
                    "Database exists but key material is missing for $kind (${normalizedDid.take(16)})",
                )
            }
            if ((dbExists || keyExists) && marker == null) {
                throw MLSStorageInitializationException.MixedState(
                    "Database or key material exists without initialization marker for $kind (${normalizedDid.take(16)})",
                )
            }
            if (marker != null && marker.state == "complete" && (!dbExists || !keyExists)) {
                throw MLSStorageInitializationException.MixedState(
                    "Complete marker present but database or key material is missing for $kind (${normalizedDid.take(16)})",
                )
            }

            throw MLSStorageInitializationException.MixedState(
                "Unrecognized storage state for $kind (${normalizedDid.take(16)})",
            )
        }
    }
    fun coordinateRoomDelete(
        context: Context,
        userDid: String,
        keyStoreManager: KeyStoreManager,
    ) {
        val normalizedDid = MLSStorageGeneration.normalizeDid(userDid)
        val roomLock = resourceLock(MLSStorageGeneration.KIND_ROOM_DB, normalizedDid)

        synchronized(roomLock) {
            blue.catbird.data.local.db.MLSDatabase.close(normalizedDid)
            val failedDeletions = mutableListOf<String>()

            // 1. Delete Room DB and sidecars
            val roomDbName = MLSStorageGeneration.roomDatabaseName(normalizedDid)
            val roomDbFile = context.getDatabasePath(roomDbName)
            val sidecarExtensions = listOf("-wal", "-shm", "-journal", ".wal", ".shm", ".journal")
            for (ext in sidecarExtensions) {
                val f = File(roomDbFile.path + ext)
                if (f.exists() && !f.delete()) {
                    failedDeletions.add(f.absolutePath)
                }
            }
            if (roomDbFile.exists() && !context.deleteDatabase(roomDbName)) {
                failedDeletions.add(roomDbFile.absolutePath)
            }

            // 2. Delete clean Room DB key
            try {
                if (!keyStoreManager.deleteDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, normalizedDid)) {
                    failedDeletions.add("roomDbKey:$normalizedDid")
                }
            } catch (e: Throwable) {
                failedDeletions.add("roomDbKey:${e.message}")
            }

            // Propagate failure if anything failed to delete BEFORE deleting marker
            if (failedDeletions.isNotEmpty()) {
                throw MLSStorageInitializationException.UnreadableState(
                    "Failed to cleanly delete Room database resources: ${failedDeletions.joinToString(", ")}"
                )
            }

            // 3. Remove Room marker file LAST
            val roomMarker = MLSStorageGeneration.markerFile(context, MLSStorageGeneration.KIND_ROOM_DB, normalizedDid)
            if (roomMarker.exists() && !roomMarker.delete()) {
                throw MLSStorageInitializationException.UnreadableState(
                    "Failed to delete Room marker file: ${roomMarker.absolutePath}"
                )
            }
        }
    }


    fun coordinateReset(
        context: Context,
        userDid: String,
        keyStoreManager: KeyStoreManager,
        credentialStore: MLSCredentialStore? = null,
        customCleanup: (() -> Unit)? = null,
    ) {
        val normalizedDid = MLSStorageGeneration.normalizeDid(userDid)
        val rustLock = resourceLock(MLSStorageGeneration.KIND_RUST_STATE, normalizedDid)
        val roomLock = resourceLock(MLSStorageGeneration.KIND_ROOM_DB, normalizedDid)
        val keychainLock = resourceLock(MLSStorageGeneration.KIND_KEYCHAIN, normalizedDid)
        val credentialLock = resourceLock(MLSStorageGeneration.KIND_CREDENTIALS, normalizedDid)

        synchronized(rustLock) {
            synchronized(roomLock) {
                synchronized(keychainLock) {
                    synchronized(credentialLock) {
                        nextRevision(normalizedDid)
                        markTombstoned(normalizedDid)
                        blue.catbird.data.local.db.MLSDatabase.close(normalizedDid)
                        val failedDeletions = mutableListOf<String>()

                        // 1. Delete Rust DB and sidecars
                        val rustDbFile = MLSStorageGeneration.rustDatabaseFile(context, normalizedDid)
                        val rustExtensions = listOf("", "-wal", "-shm", "-journal", ".wal", ".shm", ".journal")
                        for (ext in rustExtensions) {
                            val f = File(rustDbFile.path + ext)
                            if (f.exists() && !f.delete()) {
                                failedDeletions.add(f.absolutePath)
                            }
                        }

                        // 2. Delete Room DB and sidecars
                        val roomDbName = MLSStorageGeneration.roomDatabaseName(normalizedDid)
                        val roomDbFile = context.getDatabasePath(roomDbName)
                        val roomSidecarExtensions = listOf("-wal", "-shm", "-journal", ".wal", ".shm", ".journal")
                        for (ext in roomSidecarExtensions) {
                            val f = File(roomDbFile.path + ext)
                            if (f.exists() && !f.delete()) {
                                failedDeletions.add(f.absolutePath)
                            }
                        }
                        if (roomDbFile.exists() && !context.deleteDatabase(roomDbName)) {
                            failedDeletions.add(roomDbFile.absolutePath)
                        }

                        // 3. Delete clean Keys (both Rust and Room DB keys + content root key)
                        try {
                            if (!keyStoreManager.deleteDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, normalizedDid)) {
                                failedDeletions.add("rustDbKey:$normalizedDid")
                            }
                            if (!keyStoreManager.deleteDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, normalizedDid)) {
                                failedDeletions.add("roomDbKey:$normalizedDid")
                            }
                            if (!keyStoreManager.deleteContentRootKey(normalizedDid)) {
                                failedDeletions.add("contentRootKey:$normalizedDid")
                            }
                        } catch (e: Throwable) {
                            failedDeletions.add("keys:${e.message}")
                        }

                        // 4. Delete Keychain prefs for userDid under keychain lock
                        try {
                            val keychainPrefsName = MLSStorageGeneration.keychainPrefsName(normalizedDid)
                            if (!context.deleteSharedPreferences(keychainPrefsName)) {
                                failedDeletions.add("keychainPrefs:$keychainPrefsName")
                            }
                        } catch (e: Throwable) {
                            failedDeletions.add("keychainPrefs:${e.message}")
                        }

                        // 5. Delete Credential Store container for userDid under credential lock
                        try {
                            val credentialsPrefsName = MLSStorageGeneration.credentialsPrefsName(normalizedDid)
                            val deleted = if (credentialStore != null) {
                                credentialStore.deleteCredentialContainer(normalizedDid)
                            } else {
                                context.deleteSharedPreferences(credentialsPrefsName)
                            }
                            if (!deleted) {
                                failedDeletions.add("credentialsPrefs:$credentialsPrefsName")
                            }
                        } catch (e: Throwable) {
                            failedDeletions.add("credentialStore:${e.message}")
                        }

                        // 6. Custom cleanup
                        try {
                            customCleanup?.invoke()
                        } catch (e: Throwable) {
                            failedDeletions.add("customCleanup:${e.message}")
                        }

                        // Propagate failure if anything failed to delete BEFORE deleting markers
                        if (failedDeletions.isNotEmpty()) {
                            throw MLSStorageInitializationException.UnreadableState(
                                "Failed to cleanly delete resources during coordinated reset: ${failedDeletions.joinToString(", ")}"
                            )
                        }

                        // 7. Remove marker files LAST
                        val rustMarker = MLSStorageGeneration.markerFile(context, MLSStorageGeneration.KIND_RUST_STATE, normalizedDid)
                        if (rustMarker.exists() && !rustMarker.delete()) {
                            throw MLSStorageInitializationException.UnreadableState(
                                "Failed to delete Rust marker file: ${rustMarker.absolutePath}"
                            )
                        }
                        val roomMarker = MLSStorageGeneration.markerFile(context, MLSStorageGeneration.KIND_ROOM_DB, normalizedDid)
                        if (roomMarker.exists() && !roomMarker.delete()) {
                            throw MLSStorageInitializationException.UnreadableState(
                                "Failed to delete Room marker file: ${roomMarker.absolutePath}"
                            )
                        }

                        Timber.i("Coordinated clean reset finished for ${normalizedDid.take(16)}...")
                    }
                }
            }
        }
    }
}
