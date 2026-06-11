package blue.catbird.services.mls
import blue.catbird.petrel.client.ATProtoClient

import android.content.Context
import android.util.Log
import blue.catbird.mls.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import android.util.Base64

/**
 * Kotlin equivalent of iOS MLSClient.swift
 *
 * Manages UniFFI MLSContext instances with per-user isolation.
 * Uses Kotlin Coroutines instead of Swift Actors for thread safety.
 *
 * Key differences from iOS:
 * - Uses Mutex for synchronization (instead of Swift Actor)
 * - Android-specific storage paths (Context.filesDir)
 * - Lifecycle tied to Android Application class
 */
class MLSClient private constructor(
    private val applicationContext: Context
) {
    companion object {
        private const val TAG = "MLSClient"
        private val EXTERNAL_COMMIT_GROUP_INFO_RETRY_DELAYS_MS = longArrayOf(1_000L, 2_000L, 4_000L)
        private const val KEY_PACKAGE_TARGET = 50
        private const val KEY_PACKAGE_LOW_THRESHOLD = 10

        @Volatile
        private var instance: MLSClient? = null

        fun getInstance(context: Context): MLSClient {
            return instance ?: synchronized(this) {
                instance ?: MLSClient(context.applicationContext).also { instance = it }
            }
        }
    }

    // Per-user MLS contexts (same pattern as iOS)
    private val contexts = mutableMapOf<String, MlsContext>()
    private val contextMutex = Mutex()

    // MLS API client for server operations
    private var apiClient: MLSAPIClient? = null
    private var deviceManager: MLSDeviceManager? = null

    init {
        Log.i(TAG, "MLSClient initialized with per-user context isolation")
    }

    /**
     * Configure with API client and Database (Phase 3/4)
     */
    fun configure(
        apiClient: MLSAPIClient, 
        atProtoClient: ATProtoClient
    ) {
        this.apiClient = apiClient
        this.deviceManager = MLSDeviceManager(
            apiClient = atProtoClient,
            mlsAPIClient = apiClient,
            mlsClient = this,
            context = applicationContext
        )
        Log.i(TAG, "MLSClient configured with API client, device manager, and persistence")
    }

    suspend fun ensureDeviceRegistered(
        userDID: String,
        pushToken: String? = null
    ): String {
        val manager = deviceManager ?: throw MLSError.ConfigurationError
        return manager.ensureDeviceRegistered(userDID, pushToken)
    }

    suspend fun registerPushToken(userDID: String, pushToken: String): Boolean {
        val manager = deviceManager ?: throw MLSError.ConfigurationError
        return manager.registerPushToken(userDID, pushToken)
    }

    suspend fun removePushToken(userDID: String): Boolean {
        val manager = deviceManager ?: throw MLSError.ConfigurationError
        return manager.removePushToken(userDID)
    }

    suspend fun monitorAndReplenishBundles(userDID: String): Pair<Int, Int> {
        val manager = deviceManager ?: throw MLSError.ConfigurationError
        return manager.monitorAndReplenishBundles(userDID)
    }

    suspend fun getDeviceInfo(userDID: String): MLSDeviceManager.DeviceInfo? {
        val manager = deviceManager ?: throw MLSError.ConfigurationError
        return manager.getDeviceInfo(userDID)
    }

    /**
     * Normalize user DID to ensure consistent context lookup
     */
    private fun normalizeUserDID(userDID: String): String {
        return userDID.trim()
    }

    /**
     * Get or create context for user (with Mutex instead of Actor)
     */
    private suspend fun getContext(userDID: String): MlsContext = contextMutex.withLock {
        val normalized = normalizeUserDID(userDID)

        contexts[normalized] ?: run {
            Log.d(TAG, "Creating new MLS context for: ${normalized.take(20)}...")
            createContext(normalized).also { contexts[normalized] = it }
        }
    }

    /**
     * Create context with Android-specific storage path
     */
    private fun createContext(userDID: String): MlsContext {
        val mlsDir = File(applicationContext.filesDir, "mls-state")
        mlsDir.mkdirs()

        val didHash = userDID.toByteArray()
            .let { Base64.encodeToString(it, Base64.URL_SAFE or Base64.NO_WRAP) }
            .replace("/", "_")
            .replace("+", "-")
            .replace("=", "")
            .take(64)

        val storagePath = File(mlsDir, "$didHash.db").absolutePath
        Log.i(TAG, "Using SQLite storage at: $storagePath")

        val secureStorage = SecureStorage(applicationContext, userDID)
        val encryptionKey = secureStorage.getSqlCipherKey()
        val keychainBridge = MLSKeychainAccessBridge(secureStorage)
        val epochStorage = MLSEpochSecretStorageBridge(applicationContext).apply {
            initialize(userDID)
        }
        val logger = MLSLoggerImplementation()

        return try {
            MlsContext(storagePath, encryptionKey, keychainBridge).also {
                // Set logger
                it.setLogger(logger)

                // Set epoch secret storage
                it.setEpochSecretStorage(epochStorage)

                Log.i(TAG, "Created MlsContext with SQLite storage")
            }
        } catch (e: Exception) {
            Log.e(TAG, "FATAL: Failed to create MLS context with encrypted storage", e)
            throw MLSError.StorageInitFailed("Cannot create encrypted MLS storage: ${e.message}", e)
        }
    }

    // MARK: Group Management (mirrors iOS API)

    /**
     * Create a new MLS group using bare DID as credential identity
     */
    suspend fun createGroup(
        userDID: String,
        configuration: MLSGroupConfiguration = MLSGroupConfiguration.default()
    ): ByteArray {
        Log.i(TAG, "createGroup START - user: ${userDID.take(20)}")

        val context = getContext(userDID)

        // Check bundle count before group creation
        val bundleCount = try {
            context.getKeyPackageBundleCount()
        } catch (e: Exception) {
            0UL
        }
        Log.d(TAG, "Bundle count BEFORE group creation: $bundleCount")

        if (bundleCount == 0UL) {
            Log.e(TAG, "CRITICAL: Context has 0 bundles before group creation!")
        }

        val identityBytes = userDID.toByteArray()
        val result = try {
            context.createGroup(identityBytes, configuration.toFFI())
        } catch (e: MlsException) {
            Log.e(TAG, "createGroup FAILED: ${e.message}")
            throw MLSError.OperationFailed
        }

        Log.i(TAG, "createGroup SUCCESS - ID: ${result.groupId.toHex().take(16)}")
        
        // Persistence moved to MessagingRepository

        return result.groupId
    }

    /**
     * Join an existing group using a welcome message
     */
    suspend fun joinGroup(
        userDID: String,
        welcome: ByteArray,
        identity: String = userDID,
        configuration: MLSGroupConfiguration = MLSGroupConfiguration.default()
    ): ByteArray {
        Log.i(TAG, "joinGroup START - user: ${userDID.take(20)}, identity: ${identity.take(30)}")

        val context = getContext(userDID)
        val identityBytes = identity.toByteArray()

        val result = try {
            context.processWelcome(welcome, identityBytes, configuration.toFFI())
        } catch (e: MlsException) {
            Log.e(TAG, "joinGroup FAILED: ${e.message}")
            throw MLSError.OperationFailed
        }

        Log.i(TAG, "joinGroup SUCCESS - ID: ${result.groupId.toHex().take(16)}")

        // Persistence moved to MessagingRepository/MLSSyncEngine

        return result.groupId
    }

    suspend fun joinByExternalCommit(
        userDID: String,
        convoId: String,
        existingGroupId: ByteArray? = null
    ): ULong {
        val normalizedUserDID = normalizeUserDID(userDID)
        val apiClient = this.apiClient ?: throw MLSError.ConfigurationError
        val context = getContext(normalizedUserDID)
        val identityBytes = normalizedUserDID.toByteArray()

        existingGroupId?.let { groupId ->
            try {
                if (context.groupExists(groupId)) {
                    Log.i(
                        TAG,
                        "Deleting existing local group before external commit rejoin: ${groupId.toHex().take(16)}"
                    )
                    context.deleteGroup(groupId)
                }
            } catch (e: MlsException) {
                Log.e(TAG, "deleteGroup FAILED: ${e.message}")
                throw MLSError.OperationFailed
            }
        }

        val groupState = fetchGroupInfoForExternalCommit(
            apiClient = apiClient,
            convoId = convoId
        )

        val externalCommit = try {
            context.createExternalCommit(groupState.groupInfo, identityBytes)
        } catch (e: MlsException) {
            Log.e(TAG, "createExternalCommit FAILED: ${e.message}")
            if (isRemoteDataError(e)) {
                Log.e(TAG, "Remote data error (corrupt server GroupInfo) for $convoId — not retryable")
                apiClient.reportRecoveryFailure(convoId, "remote_data_error")
                throw MLSError.OperationFailed
            }
            throw MLSError.OperationFailed
        }

        try {
            val serverEpoch = apiClient.processExternalCommit(
                convoId = convoId,
                commit = externalCommit.commitData
            )
            val mergedEpoch = context.mergePendingCommit(externalCommit.groupId).newEpoch
            val mergedEpochLong = mergedEpoch.toLong()

            if (groupState.epoch != null && mergedEpochLong > groupState.epoch) {
                Log.w(
                    TAG,
                    "External commit advanced epoch for $convoId from ${groupState.epoch} to $mergedEpochLong"
                )
            }

            if (serverEpoch != mergedEpochLong) {
                Log.w(
                    TAG,
                    "EPOCH GAP: Server epoch ($serverEpoch) != local epoch ($mergedEpochLong) for $convoId — concurrent commit detected"
                )
            }

            // Only publish GroupInfo if local epoch matches or exceeds server epoch
            // If local is behind, our GroupInfo is stale and the server will 409
            if (mergedEpochLong >= serverEpoch) {
                runCatching {
                    val refreshedGroupInfo = context.exportGroupInfo(externalCommit.groupId, identityBytes)
                    apiClient.publishGroupInfo(
                        convoId = convoId,
                        groupInfo = refreshedGroupInfo,
                        epoch = mergedEpochLong
                    )
                }.onFailure {
                    Log.w(
                        TAG,
                        "Failed to publish refreshed GroupInfo after external commit for $convoId: ${it.message}",
                        it
                    )
                }
            } else {
                Log.w(
                    TAG,
                    "Skipping GroupInfo publish — local epoch $mergedEpochLong < server epoch $serverEpoch for $convoId"
                )
            }

            Log.i(TAG, "joinByExternalCommit SUCCESS - convoId: $convoId, epoch: $mergedEpochLong")
            return mergedEpoch
        } catch (e: Exception) {
            try {
                context.discardPendingExternalJoin(externalCommit.groupId)
            } catch (discardError: MlsException) {
                Log.w(
                    TAG,
                    "Failed to discard pending external join for $convoId: ${discardError.message}",
                    discardError
                )
            }
            throw e
        }
    }

    private suspend fun fetchGroupInfoForExternalCommit(
        apiClient: MLSAPIClient,
        convoId: String
    ): GroupStateSnapshot {
        var lastError: Exception? = null
        var refreshRequested = false
        val maxAttempts = EXTERNAL_COMMIT_GROUP_INFO_RETRY_DELAYS_MS.size + 1

        repeat(maxAttempts) { attemptIndex ->
            if (attemptIndex > 0) {
                val delayMs = EXTERNAL_COMMIT_GROUP_INFO_RETRY_DELAYS_MS[attemptIndex - 1]
                Log.i(
                    TAG,
                    "Waiting ${delayMs}ms for refreshed GroupInfo before retrying external commit for $convoId " +
                        "(attempt ${attemptIndex + 1}/$maxAttempts)"
                )
                delay(delayMs)
            }

            try {
                return apiClient.getGroupInfo(convoId)
            } catch (error: MLSAPIError) {
                lastError = error
                Log.w(
                    TAG,
                    "GroupInfo fetch failed for external commit on attempt ${attemptIndex + 1}/$maxAttempts for $convoId: ${error.message}",
                    error
                )

                // Only retry on retryable errors (5xx, rate limit).
                // Non-retryable errors (404, 401, 403, etc.) fail immediately.
                if (!error.isRetryable) {
                    Log.e(TAG, "Non-retryable error fetching GroupInfo for $convoId — not retrying")
                    throw error
                }

                if (!refreshRequested) {
                    refreshRequested = true
                    runCatching { apiClient.refreshGroupInfo(convoId) }
                        .onSuccess {
                            Log.i(TAG, "Requested GroupInfo refresh for external commit rejoin: $convoId")
                        }
                        .onFailure {
                            Log.w(TAG, "GroupInfo refresh request failed for $convoId: ${it.message}", it)
                        }
                }
            } catch (error: Exception) {
                lastError = error
                Log.w(
                    TAG,
                    "GroupInfo fetch failed for external commit on attempt ${attemptIndex + 1}/$maxAttempts for $convoId: ${error.message}",
                    error
                )
            }
        }

        throw lastError ?: MLSError.OperationFailed
    }

    /**
     * Add members to an existing group
     */
    suspend fun addMembers(
        userDID: String,
        groupId: ByteArray,
        keyPackages: List<ByteArray>
    ): AddMembersResult {
        Log.i(TAG, "addMembers START - groupId: ${groupId.toHex().take(16)}, packages: ${keyPackages.size}")

        if (keyPackages.isEmpty()) {
            Log.e(TAG, "addMembers FAILED: No key packages provided")
            throw MLSError.OperationFailed
        }

        val context = getContext(userDID)
        val keyPackageData = keyPackages.map { KeyPackageData(it) }

        val result = try {
            context.addMembers(groupId, keyPackageData)
        } catch (e: MlsException) {
            Log.e(TAG, "addMembers FAILED: ${e.message}")
            throw MLSError.OperationFailed
        }

        Log.i(TAG, "addMembers SUCCESS - commit: ${result.commitData.size} bytes, welcome: ${result.welcomeData.size} bytes")
        return result
    }

    /**
     * Encrypt a message for the group
     */
    suspend fun encryptMessage(
        userDID: String,
        groupId: ByteArray,
        plaintext: ByteArray
    ): EncryptResult {
        Log.i(TAG, "encryptMessage START - groupId: ${groupId.toHex().take(16)}, size: ${plaintext.size} bytes")

        val context = getContext(userDID)

        val result = try {
            context.encryptMessage(groupId, plaintext)
        } catch (e: MlsException) {
            Log.e(TAG, "encryptMessage FAILED: ${e.message}")
            throw MLSError.OperationFailed
        }

        Log.i(TAG, "encryptMessage SUCCESS - ciphertext: ${result.ciphertext.size} bytes")
        return result
    }

    /**
     * Decrypt a message from the group
     */
    suspend fun decryptMessage(
        userDID: String,
        groupId: ByteArray,
        ciphertext: ByteArray,
        conversationID: String,
        messageID: String
    ): DecryptResult {
        Log.i(TAG, "decryptMessage START - groupId: ${groupId.toHex().take(16)}, messageID: $messageID")

        val context = getContext(userDID)

        return try {
            val result = context.decryptMessage(groupId, ciphertext)
            Log.i(TAG, "Decrypted ${result.plaintext.size} bytes")

            // Persistence moved to MessagingRepository/MLSSyncEngine

            result
        } catch (e: MlsException) {
            val errorMessage = when (e) {
                is MlsException.DecryptionFailed -> e.message ?: "DecryptionFailed"
                is MlsException.OpenMlsException -> e.message ?: "OpenMlsException"
                is MlsException.InvalidInput -> e.message ?: "InvalidInput"
                else -> e.toString()
            }

            if (isGroupNotFoundException(e)) {
                Log.w(TAG, "Group not found locally during decrypt: ${groupId.toHex().take(16)}")
                throw MLSError.GroupNotFound(groupId.toHex())
            }

            // Detect ratchet state desynchronization
            if (e is MlsException.DecryptionFailed) {
                Log.e(TAG, "RATCHET STATE DESYNC DETECTED: DecryptionFailed")
                throw MLSError.RatchetStateDesync(errorMessage)
            }

            if (errorMessage.contains("ratchet", ignoreCase = true) ||
                errorMessage.contains("InvalidSignature", ignoreCase = true) ||
                errorMessage.contains("SecretReuse", ignoreCase = true)) {
                Log.e(TAG, "RATCHET STATE DESYNC DETECTED: $errorMessage")
                throw MLSError.RatchetStateDesync(errorMessage)
            }

            Log.e(TAG, "Decryption failed: $errorMessage")
            throw MLSError.DecryptionFailed(errorMessage)
        }
    }

    /**
     * Create a key package for this user
     */
    suspend fun createKeyPackage(
        userDID: String,
        identity: String = userDID
    ): ByteArray {
        Log.i(TAG, "createKeyPackage START - user: ${userDID.take(20)}, identity: ${identity.take(30)}")

        val context = getContext(userDID)
        val identityBytes = identity.toByteArray()

        val result = try {
            context.createKeyPackage(identityBytes)
        } catch (e: MlsException) {
            Log.e(TAG, "createKeyPackage FAILED: ${e.message}")
            throw MLSError.OperationFailed
        }

        // Log bundle count after creation
        val bundleCount = try {
            context.getKeyPackageBundleCount()
        } catch (e: Exception) {
            0UL
        }
        Log.d(TAG, "Bundle count after creation: $bundleCount")

        Log.i(TAG, "createKeyPackage SUCCESS - ${result.keyPackageData.size} bytes")
        return result.keyPackageData
    }

    /**
     * Get the current epoch for a group
     */
    suspend fun getEpoch(userDID: String, groupId: ByteArray): ULong {
        val context = getContext(userDID)
        return try {
            context.getEpoch(groupId)
        } catch (e: MlsException) {
            if (isGroupNotFoundException(e)) {
                Log.w(TAG, "getEpoch failed: group not found for ${groupId.toHex().take(16)}")
                throw MLSError.GroupNotFound(groupId.toHex())
            }
            Log.e(TAG, "getEpoch failed: ${e.message}")
            throw MLSError.OperationFailed
        }
    }

    /**
     * Check whether the group is currently available in local MLS storage.
     */
    suspend fun groupExists(userDID: String, groupId: ByteArray): Boolean {
        val context = getContext(userDID)
        return try {
            context.getEpoch(groupId)
            true
        } catch (e: MlsException) {
            if (!isGroupNotFoundException(e)) {
                Log.w(TAG, "groupExists check failed for ${groupId.toHex().take(16)}: ${e.message}")
            }
            false
        }
    }

    /**
     * Export epoch secret (for testing/debugging)
     */
    suspend fun exportEpochSecret(userDID: String, groupId: String) {
        val context = getContext(userDID)
        val groupIdBytes = groupId.hexToByteArray()
        try {
            context.exportEpochSecret(groupIdBytes)
        } catch (e: MlsException) {
            Log.e(TAG, "exportEpochSecret failed: ${e.message}")
            throw MLSError.OperationFailed
        }
    }

    /**
     * Merge pending commit
     */
    suspend fun mergePendingCommit(userDID: String, groupId: String): ULong {
        val context = getContext(userDID)
        val groupIdBytes = groupId.hexToByteArray()
        return try {
            context.mergePendingCommit(groupIdBytes).newEpoch
        } catch (e: MlsException) {
            Log.e(TAG, "mergePendingCommit failed: ${e.message}")
            throw MLSError.OperationFailed
        }
    }

    /**
     * Merge pending commit (ByteArray variant)
     */
    suspend fun mergePendingCommit(userDID: String, groupId: ByteArray): ULong {
        val context = getContext(userDID)
        return try {
            context.mergePendingCommit(groupId).newEpoch
        } catch (e: MlsException) {
            Log.e(TAG, "mergePendingCommit failed: ${e.message}")
            throw MLSError.OperationFailed
        }
    }

    /**
     * Clear pending commit
     */
    suspend fun clearPendingCommit(userDID: String, groupId: ByteArray) {
        val context = getContext(userDID)
        try {
            context.clearPendingCommit(groupId)
        } catch (e: MlsException) {
            Log.e(TAG, "clearPendingCommit failed: ${e.message}")
            // Don't throw, just log
        }
    }

    /**
     * Process a commit message
     */
    suspend fun processCommit(
        userDID: String,
        groupId: ByteArray,
        commitData: ByteArray
    ): ProcessCommitResult {
        Log.i(TAG, "processCommit START - groupId: ${groupId.toHex().take(16)}, commit: ${commitData.size} bytes")

        val context = getContext(userDID)

        val result = try {
            context.processCommit(groupId, commitData)
        } catch (e: MlsException) {
            if (isGroupNotFoundException(e)) {
                Log.w(TAG, "processCommit failed: group not found for ${groupId.toHex().take(16)}")
                throw MLSError.GroupNotFound(groupId.toHex())
            }
            Log.e(TAG, "processCommit FAILED: ${e.message}")
            throw MLSError.OperationFailed
        }

        Log.i(TAG, "processCommit SUCCESS - newEpoch: ${result.newEpoch}")

        // Persistence moved to MLSSyncEngine
        
        return result
    }

    /**
     * Clear all MLS storage for a specific user
     */
    suspend fun clearStorage(userDID: String) {
        val normalized = normalizeUserDID(userDID)
        Log.i(TAG, "Clearing MLS storage for user: $normalized")

        contextMutex.withLock {
            contexts.remove(normalized)
        }

        // Delete SQLite storage file
        val mlsDir = File(applicationContext.filesDir, "mls-state")
        val didHash = normalized.toByteArray()
            .let { Base64.encodeToString(it, Base64.URL_SAFE or Base64.NO_WRAP) }
            .replace("/", "_")
            .replace("+", "-")
            .replace("=", "")
            .take(64)

        val storageFile = File(mlsDir, "$didHash.db")
        listOf(storageFile, File("${storageFile.path}-wal"), File("${storageFile.path}-shm")).forEach { file ->
            if (file.exists()) {
                try {
                    file.delete()
                    Log.i(TAG, "Deleted SQLite file: ${file.name}")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to delete ${file.name}: ${e.message}")
                }
            }
        }

        Log.i(TAG, "MLS storage cleared for $normalized")
    }

    /**
     * Get the local key package bundle count for a user.
     * Exposed for use by MLSDeviceManager reconciliation.
     */
    suspend fun getKeyPackageBundleCount(userDID: String): Int {
        val context = getContext(userDID)
        return try {
            context.getKeyPackageBundleCount().toInt()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to get local key package count", e)
            0
        }
    }

    // MARK: - Key Package Hash Synchronization (NoMatchingKeyPackage Prevention)

    /**
     * Synchronize key packages at the hash level to prevent NoMatchingKeyPackage errors.
     *
     * This method solves the root cause of the NoMatchingKeyPackage bug:
     * - When a device loses its local key packages (app reinstall, storage corruption, etc.)
     *   the server still has those key packages and will serve them to other users
     * - When someone tries to add this user to a group, they get an old key package
     * - The user's device receives a Welcome encrypted to a public key it no longer has
     * - Result: NoMatchingKeyPackage error and corrupted group state
     *
     * MULTI-DEVICE SUPPORT:
     * The device ID is REQUIRED to ensure only THIS device's key packages are synced.
     * This prevents Device A from accidentally deleting Device B's packages.
     *
     * @param userDID User DID to sync key packages for
     * @return SyncKeyPackagesResult with sync stats
     * @throws MLSError.ConfigurationError if device is not registered
     */
    suspend fun syncKeyPackageHashes(userDID: String): SyncKeyPackagesResult {
        val apiClient = this.apiClient ?: throw MLSError.ConfigurationError

        val deviceInfo = deviceManager?.getDeviceInfo(userDID)
            ?: throw MLSError.ConfigurationError

        val context = getContext(userDID)
        val localCount = try {
            context.getKeyPackageBundleCount().toInt()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to get local bundle count: ${e.message}")
            return SyncKeyPackagesResult(0, 0, 0)
        }

        val serverCount = try {
            apiClient.getDeviceKeyPackageCount(deviceInfo.deviceId) ?: 0
        } catch (e: Exception) {
            Log.w(TAG, "Failed to get server key package count: ${e.message}")
            return SyncKeyPackagesResult(0, 0, 0)
        }

        Log.i(TAG, "[SyncKeyPackages] local=$localCount, server=$serverCount")

        val keyPackageManager = MLSKeyPackageManager(this, apiClient)

        when {
            // SEVERE: Both local and server are empty — device may need re-registration
            localCount == 0 && serverCount == 0 -> {
                Log.e(TAG, "[SyncKeyPackages] SEVERE: No key packages locally or on server. Triggering full replenishment.")
                keyPackageManager.uploadKeyPackageBatchSmart(userDID, KEY_PACKAGE_TARGET)
            }
            // SEVERE: Large desync with low local count — likely storage loss
            serverCount > 0 && Math.abs(localCount - serverCount) > (serverCount * 0.2).toInt() && localCount < KEY_PACKAGE_LOW_THRESHOLD -> {
                Log.e(TAG, "[SyncKeyPackages] SEVERE: Large desync (local=$localCount, server=$serverCount) with low local count. Replenishing.")
                val needed = KEY_PACKAGE_TARGET - localCount
                if (needed > 0) {
                    keyPackageManager.uploadKeyPackageBatchSmart(userDID, needed)
                }
            }
            // Below threshold — routine replenishment
            localCount < KEY_PACKAGE_LOW_THRESHOLD -> {
                val needed = KEY_PACKAGE_TARGET - localCount
                Log.i(TAG, "[SyncKeyPackages] Below threshold (local=$localCount), uploading $needed packages")
                keyPackageManager.uploadKeyPackageBatchSmart(userDID, needed)
            }
            else -> {
                Log.d(TAG, "[SyncKeyPackages] Key packages healthy (local=$localCount, server=$serverCount)")
            }
        }

        return SyncKeyPackagesResult(0, 0, serverCount)
    }
}

/**
 * Helper extension for byte array to hex string
 */
private fun isGroupNotFoundException(error: MlsException): Boolean {
    val message = error.message ?: error.toString()
    return message.contains("GroupNotFound", ignoreCase = true) ||
        message.contains("group not found", ignoreCase = true)
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

private fun String.hexToByteArray(): ByteArray {
    val len = this.length
    val data = ByteArray(len / 2)
    var i = 0
    while (i < len) {
        data[i / 2] = ((Character.digit(this[i], 16) shl 4) + Character.digit(this[i + 1], 16)).toByte()
        i += 2
    }
    return data
}
