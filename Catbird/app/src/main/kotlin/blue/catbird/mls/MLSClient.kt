package blue.catbird.mls

import android.app.Application
import blue.catbird.crypto.KeyStoreManager
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.di.DatabaseProvider
import dagger.Lazy
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
/**
 * Mirror of catbird-mls `SECURITY_STORAGE_CAPABILITIES_VERSION` (= 3, see
 * catbird-mls `src/bridge_mappers.rs`). Kept as a file-level `val` because
 * `UShort` has no compile-time literal usable in a `const val`.
 *
 * LOCKSTEP RULE: the Rust const is `pub(crate)`, so it is NOT exported through
 * the UniFFI surface and there is no compile-time link between the two. A stale
 * value here compiles and unit-tests clean, then fails at app runtime — the
 * bridge constructor rejects with `MissingSecurityCapability{capability:
 * "contract_version"}` and no orchestrator is ever created. This KDoc and
 * `MLSClientCapabilitiesTest` are the only guards; update both whenever the
 * Rust constant moves.
 */
private val SECURITY_STORAGE_CAPABILITIES_CONTRACT_VERSION: UShort = 3u.toUShort()

/**
 * Declares which security-relevant storage callbacks this platform layer
 * actually backs. The Rust bridge constructor validates this and REFUSES to
 * construct unless the version matches AND every capability is true
 * (catbird-mls `bridge_mappers::validate_security_capabilities`).
 *
 * The gate is all-or-nothing, so a flag must never be set merely to get past
 * it. Each one below is backed by tenant-scoped Room/SQLCipher writes in
 * [MLSPlatformLayer]: the reset trio (`markResetPending`,
 * `adoptResetPendingTarget`, `completeResetPending`,
 * `clearResetPendingForDelete`), the quarantine pair, recovery backoff,
 * pending local deletes, pending-message protection, sequencer receipts, and
 * `getAuthorizedDeviceKeys`.
 *
 * `authorizedDeviceResolution` is backed by a live resolver
 * ([AndroidAuthorizedDeviceKeyResolver]) and therefore NEVER returns null.
 * Null is not a no-op: Rust reads it as "this platform has no DID-resolution
 * surface" and caches that reject verdict for `DEVICE_KEY_CACHE_TTL`, so
 * returning it while declaring the capability true would be a capability lie.
 * The resolver instead returns the authorized key set (empty = resolved-zero,
 * a cached reject) or throws, which crosses the FFI as `Err` and is not cached.
 *
 * Extracted from the bridge-construction path so it is assertable without a
 * live orchestrator; see `MLSClientCapabilitiesTest`.
 */
internal fun declaredSecurityStorageCapabilities(): SecurityStorageCapabilities =
    SecurityStorageCapabilities(
        version = SECURITY_STORAGE_CAPABILITIES_CONTRACT_VERSION,
        resetState = true,
        quarantine = true,
        pendingMessageProtection = true,
        sequencerReceipts = true,
        recoveryBackoff = true,
        pendingDeletion = true,
        authorizedDeviceResolution = true,
    )

@Singleton
class MLSClient @Inject constructor(
    private val appContext: Application,
    private val keyStoreManager: KeyStoreManager,
    private val platformLayer: MLSPlatformLayer,
    // Lazy-injected to avoid a dependency cycle: MLSBlockCoordinator's
    // MLSGroupEnumerator adapter depends on MLSClient.
    private val blockCoordinator: Lazy<MLSBlockCoordinator>,
    // Layer 3 quarantine observer — registered with the OrchestratorBridge
    // after `initialize` so the Rust orchestrator can fire
    // on_conversation_quarantined / on_conversation_quarantine_cleared.
    private val quarantineObserver: MLSQuarantineObserver,
    private val credentialStore: MLSCredentialStore = MLSCredentialStore(appContext),
    private val databaseProvider: DatabaseProvider = DatabaseProvider(appContext),
) {
    private var currentUserDid: String? = null
    private var mlsContext: MlsContext? = null
    private var clientBridge: CatbirdClientBridge? = null
    // OrchestratorBridge is a parallel FFI handle exposing a narrower, more
    // recent surface (handleGroupReset, reportUnrecoverableLocal) that isn't
    // on CatbirdClientBridge. Constructed alongside with the same callbacks
    // so both route to the same MLSPlatformLayer singleton. See
    // MLSRecoveryManager Phase 1 / #61 for usage.
    private var orchestratorBridge: OrchestratorBridge? = null
    private var reconciledForDid: String? = null
    private var currentSessionRevision: Long? = null


    private val reconcileScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()
    private fun lifecycleLock(did: String): Any =
        lifecycleLocks.computeIfAbsent(MLSStorageGeneration.normalizeDid(did)) { Any() }
    private val backgroundJobs = java.util.concurrent.ConcurrentHashMap<String, MutableList<Job>>()


    val isInitialized: Boolean get() = clientBridge != null

    /**
     * Create or retrieve the CatbirdClientBridge for a user.
     * Lazy — only called on first MLS operation after authentication.
     */
    @Synchronized
    fun ensureContext(userDid: String, sessionRevision: Long): CatbirdClientBridge {
        val normalizedDid = MLSStorageGeneration.normalizeDid(userDid)
        val expectedRevision = sessionRevision
        val lock = lifecycleLock(normalizedDid)
        return synchronized(lock) {
            if (currentUserDid == normalizedDid && clientBridge != null && currentSessionRevision == expectedRevision && MLSStorageCoordinator.currentRevision(normalizedDid) == expectedRevision) {
                return@synchronized clientBridge!!
            }

            if (MLSStorageCoordinator.currentRevision(normalizedDid) != expectedRevision) {
                throw IllegalStateException("Stale ensureContext call: revision changed ($expectedRevision vs ${MLSStorageCoordinator.currentRevision(normalizedDid)})")
            }

            shutdown()

            if (!MLSStorageCoordinator.acquirePermit(normalizedDid, expectedRevision)) {
                throw IllegalStateException("Failed to acquire init permit for $normalizedDid at revision $expectedRevision")
            }

            try {
                val dbDir = MLSStorageGeneration.rustDatabaseDirectory(appContext).apply { mkdirs() }
                val dbFile = MLSStorageGeneration.rustDatabaseFile(appContext, normalizedDid)
                val dbPath = dbFile.absolutePath

                val context = MLSStorageCoordinator.coordinateOpen(
                    context = appContext,
                    kind = MLSStorageGeneration.KIND_RUST_STATE,
                    userDid = normalizedDid,
                    keyStoreManager = keyStoreManager,
                    closeOnFailure = { ctx -> runCatching { ctx.close() } },
                    revision = expectedRevision,
                ) { attemptUuid, isFirstCreation ->
                    val encryptionKey = MLSBlobCrypto.bytesToHex(
                        keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, normalizedDid, sessionRevision = expectedRevision)
                    )

                    val keychainImpl = AndroidKeychainAccess(appContext, normalizedDid, sessionRevision = expectedRevision)
                    val mlsCtx = MlsContext(dbPath, encryptionKey, keychainImpl)
                    try {
                        mlsCtx.setLogger(AndroidMLSLogger())
                        val rootKey = keyStoreManager.getOrCreateContentRootKey(normalizedDid, sessionRevision = expectedRevision)
                        mlsCtx.setContentRootKey(rootKey)
                    } catch (e: Throwable) {
                        runCatching { mlsCtx.close() }
                        Timber.e(e, "Failed to initialize MLS context")
                        throw e
                    }

                    mlsCtx
                }

                val config = FfiOrchestratorConfig(
                    maxDevices = 20u,
                    targetKeyPackageCount = 50u,
                    keyPackageReplenishThreshold = 10u,
                    syncCooldownSeconds = 5uL,
                    maxConsecutiveSyncFailures = 5u,
                    syncPauseDurationSeconds = 60uL,
                    rejoinCooldownSeconds = 30uL,
                    maxRejoinAttempts = 3u,
                )

                val capabilities = declaredSecurityStorageCapabilities()

                var bridge: CatbirdClientBridge? = null
                var orchestrator: OrchestratorBridge? = null
                try {
                    databaseProvider.getDatabase(normalizedDid, sessionRevision = expectedRevision)
                    platformLayer.bindActiveRevision(normalizedDid, expectedRevision)
                    bridge = CatbirdClientBridge(
                        userDid = normalizedDid,
                        mlsContext = context,
                        storage = platformLayer,
                        apiClient = platformLayer,
                        credentials = platformLayer,
                        capabilities = capabilities,
                        config = config,
                    )

                    orchestrator = OrchestratorBridge(
                        mlsContext = context,
                        storage = platformLayer,
                        apiClient = platformLayer,
                        credentials = platformLayer,
                        capabilities = capabilities,
                        config = config,
                    )
                    orchestrator.initialize(normalizedDid)

                    try {
                        orchestrator.setEventCallback(quarantineObserver)
                    } catch (e: Throwable) {
                        Timber.w(e, "Failed to register quarantine observer on OrchestratorBridge")
                    }

                    if (MLSStorageCoordinator.currentRevision(normalizedDid) != expectedRevision) {
                        throw IllegalStateException("Account was reset during initialization ($expectedRevision vs ${MLSStorageCoordinator.currentRevision(normalizedDid)})")
                    }

                    // A restored context may already own its public key before the
                    // signing-key callback runs. Persist it for this storage generation.
                    val signingPublicKey = runCatching { context.identityPublicKey(normalizedDid) }.getOrNull()
                    if (signingPublicKey?.size == 32) {
                        credentialStore.storeSigningPublicKey(normalizedDid, signingPublicKey, sessionRevision = expectedRevision)
                    }

                    clientBridge = bridge
                    orchestratorBridge = orchestrator
                    mlsContext = context
                    currentUserDid = normalizedDid
                    currentSessionRevision = expectedRevision
                    MLSStorageCoordinator.clearTombstoneForInitialization(normalizedDid, expectedRevision)

                    if (reconciledForDid != normalizedDid) {
                        reconciledForDid = normalizedDid
                        val reconcileJob = reconcileScope.launch {
                            try {
                                blockCoordinator.get().reconcile()
                            } catch (e: Throwable) {
                                Timber.w(e, "MLS block reconciliation failed")
                            }
                        }
                        backgroundJobs.computeIfAbsent(normalizedDid) { mutableListOf() }.add(reconcileJob)
                    }

                    val kpSyncJob = reconcileScope.launch {
                        runCatching {
                            val hashes = context.debugListKeyPackageHashes()
                            if (hashes.isEmpty()) return@launch

                            val deviceId = platformLayer.getDeviceUuid(normalizedDid).orEmpty()
                            if (deviceId.isBlank()) return@launch

                            val result = platformLayer.syncKeyPackages(
                                localHashes = hashes,
                                deviceId = deviceId,
                            )
                            Timber.i(
                                "MLS cold-start KP sync: ${result.orphanedCount} orphaned, " +
                                    "${result.deletedCount} deleted (local=${hashes.size})",
                            )
                        }.onFailure { Timber.w(it, "MLS cold-start KP sync failed") }
                    }
                    backgroundJobs.computeIfAbsent(normalizedDid) { mutableListOf() }.add(kpSyncJob)

                    bridge
                } catch (e: Throwable) {
                    platformLayer.unbindActiveRevision(normalizedDid)
                    runCatching { orchestrator?.close() }
                    runCatching { bridge?.close() }
                    runCatching { context.close() }
                    throw e
                }
            } finally {
                MLSStorageCoordinator.releasePermit(normalizedDid)
            }
        }
    }

    fun getClientBridge(): CatbirdClientBridge =
        clientBridge ?: throw IllegalStateException("MLS not initialized. Call ensureContext first.")

    fun getOrchestrator(): OrchestratorBridge =
        orchestratorBridge ?: throw IllegalStateException("MLS not initialized. Call ensureContext first.")

    /** Sign only while the initialized MLS context is still owned by [userDid]. */
    @Deprecated(
        "ADR-001 retired challenge-response binding; use MlsContext.signWithIdentityKey directly",
        level = DeprecationLevel.WARNING,
    )
    @Synchronized
    fun signDeviceAuthChallenge(userDid: String, challenge: ByteArray): ByteArray {
        val normalized = MLSStorageGeneration.normalizeDid(userDid)
        if (currentUserDid != normalized) {
            throw IllegalStateException("MLS context changed during device authentication")
        }
        return getContext().signWithIdentityKey(normalized, challenge)
    }

    fun getContext(): MlsContext =
        mlsContext ?: throw IllegalStateException("MLS not initialized. Call ensureContext first.")

    /**
     * Query the server for this user's published key-package count via
     * `getKeyPackageStatus`. Used by [MLSInitializer] and
     * [MLSPlatformLayer.processExternalCommit] to gate rejoin attempts:
     * rejoining via External Commit while 0 key packages are published
     * produces a "ghost" leaf node that peers can't communicate with —
     * the failure mode that previously poisoned shared groups.
     *
     * Returns the count of currently-available KPs on the server. Returns
     * 0 on any error so callers fail-safe (refuse the rejoin).
     */
    fun getServerKeyPackageCount(): UInt =
        try {
            platformLayer.getKeyPackageStats().available
        } catch (e: Throwable) {
            Timber.w(e, "getServerKeyPackageCount failed; treating as 0")
            0u
        }

    suspend fun acceptConversation(conversationId: String) = withContext(Dispatchers.IO) {
        platformLayer.acceptConversation(conversationId)
    }

    suspend fun isConversationPendingInvitation(conversationId: String): Boolean = withContext(Dispatchers.IO) {
        platformLayer.checkConversationPendingInvitation(conversationId)
    }

    fun isConversationPendingInvitationCached(conversationId: String): Boolean =
        platformLayer.isConversationPendingInvitation(conversationId)

    @Synchronized
    fun shutdown() {
        reconcileScope.coroutineContext.cancelChildren()
        val oldDid = currentUserDid
        if (oldDid != null) {
            val jobs = backgroundJobs.remove(oldDid)
            if (jobs != null) {
                runBlocking {
                    jobs.forEach { job ->
                        job.cancel()
                        runCatching { job.join() }
                    }
                }
            }
            platformLayer.unbindActiveRevision(oldDid)
        }
        try {
            orchestratorBridge?.setEventCallback(null)
        } catch (e: Throwable) {
            Timber.w(e, "Failed to clear OrchestratorEventCallback during shutdown")
        }
        // Field-level encryption (Task 14): zero out the in-memory content
        // root key in Rust before dropping the context. The key itself stays
        // in EncryptedSharedPreferences for the next sign-in.
        try {
            mlsContext?.clearContentRootKey()
        } catch (e: Throwable) {
            Timber.w(e, "Failed to clear content root key during shutdown")
        }
        try {
            clientBridge?.shutdown()
        } catch (e: Throwable) {
            Timber.w(e, "Failed to shutdown clientBridge")
        }
        try {
            clientBridge?.close()
        } catch (e: Throwable) {
            Timber.w(e, "Failed to close clientBridge")
        }
        try {
            orchestratorBridge?.shutdown()
        } catch (e: Throwable) {
            Timber.w(e, "Failed to shutdown orchestratorBridge")
        }
        try {
            orchestratorBridge?.close()
        } catch (e: Throwable) {
            Timber.w(e, "Failed to close orchestratorBridge")
        }
        try {
            mlsContext?.close()
        } catch (e: Throwable) {
            Timber.w(e, "Failed to close mlsContext")
        }
        clientBridge = null
        orchestratorBridge = null
        mlsContext = null
        currentUserDid = null
        currentSessionRevision = null
        reconciledForDid = null
        Timber.i("MLS context shut down")
    }

    /**
     * Explicit destructive account reset for [userDid].
     * Shuts down active bridge/context and coordinates deletion across Rust, Room, keys, and credentials.
     */
    @Synchronized
    fun resetAccount(userDid: String) {
        val normalized = MLSStorageGeneration.normalizeDid(userDid)
        val lock = lifecycleLock(normalized)
        synchronized(lock) {
            val jobs: List<Job> = backgroundJobs.remove(normalized) ?: emptyList()
            for (job in jobs) {
                job.cancel()
            }
            runBlocking {
                for (job in jobs) {
                    runCatching { job.join() }
                }
            }
            platformLayer.unbindActiveRevision(normalized)
            if (currentUserDid == normalized) {
                shutdown()
            }
            MLSStorageCoordinator.coordinateReset(
                context = appContext,
                userDid = normalized,
                keyStoreManager = keyStoreManager,
                credentialStore = credentialStore,
                customCleanup = {
                    databaseProvider.clearDatabase(normalized)
                },
            )
        }
    }

    private fun sha256Hex(input: String): String =
        MLSStorageGeneration.sha256Hex(input)
}
/**
 * Android Keychain implementation for MlsContext in the OpenMLS 0.9 clean storage generation.
 * Routes to EncryptedSharedPreferences with dedicated MasterKey.
 */
internal class AndroidKeychainAccess(
    private val context: android.content.Context,
    private val userDid: String,
    private val aliasChecker: (() -> Boolean)? = null,
    private val fileExistsChecker: (() -> Boolean)? = null,
    private val sessionRevision: Long? = null,
    private val prefsProvider: (() -> android.content.SharedPreferences)? = null,
) : KeychainAccess {
    private val normalizedDid = MLSStorageGeneration.normalizeDid(userDid)
    private val fileName = MLSStorageGeneration.keychainPrefsName(normalizedDid)
    private val lock = MLSStorageCoordinator.resourceLock(MLSStorageGeneration.KIND_KEYCHAIN, normalizedDid)

    private fun hasKeystoreAlias(): Boolean {
        return aliasChecker?.invoke() ?: try {
            val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            keyStore.containsAlias(MLSStorageGeneration.KEYCHAIN_MASTER_KEY_ALIAS)
        } catch (e: Throwable) {
            if (e is MLSStorageInitializationException) throw e
            throw MLSStorageInitializationException.UnreadableState(
                "Failed to query KeyStore for alias ${MLSStorageGeneration.KEYCHAIN_MASTER_KEY_ALIAS}",
                e,
            )
        }
    }

    private fun sharedPrefsFileExists(): Boolean {
        if (fileExistsChecker != null) return fileExistsChecker.invoke()
        if (prefsProvider != null) return true
        val dataDir = context.applicationInfo?.dataDir?.let { java.io.File(it) } ?: context.filesDir?.parentFile
        val prefsFile = if (dataDir != null) java.io.File(java.io.File(dataDir, "shared_prefs"), "$fileName.xml") else null
        return prefsFile?.exists() == true
    }
    enum class ContainerState {
        ABSENT,
        COMPLETE,
        PARTIAL,
    }

    fun classifyContainer(): ContainerState {
        val hasXml = sharedPrefsFileExists()
        val hasAlias = hasKeystoreAlias()
        return when {
            hasAlias && hasXml -> ContainerState.COMPLETE
            !hasXml -> ContainerState.ABSENT
            else -> ContainerState.PARTIAL
        }
    }

    private fun openPrefs(): android.content.SharedPreferences {
        if (prefsProvider != null) return prefsProvider.invoke()
        val masterKey = androidx.security.crypto.MasterKey.Builder(
            context,
            MLSStorageGeneration.KEYCHAIN_MASTER_KEY_ALIAS,
        )
            .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
            .build()
        return androidx.security.crypto.EncryptedSharedPreferences.create(
            context,
            fileName,
            masterKey,
            androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    override suspend fun read(key: String): ByteArray? = synchronized(lock) {
        if (sessionRevision != null && sessionRevision != MLSStorageCoordinator.currentRevision(normalizedDid)) {
            return@synchronized null
        }
        val permitted = sessionRevision != null && MLSStorageCoordinator.isPermitted(normalizedDid, sessionRevision)
        if (MLSStorageCoordinator.isTombstoned(normalizedDid) && !permitted) return@synchronized null
        when (classifyContainer()) {
            ContainerState.ABSENT -> null
            ContainerState.PARTIAL -> throw MLSStorageInitializationException.MixedState(
                "Partial keychain secure store state for ${normalizedDid.take(16)}: XML exists but MasterKey alias is missing (file=$fileName)"
            )
            ContainerState.COMPLETE -> {
                val prefs = openPrefs()
                val itemKey = MLSStorageGeneration.keychainItemKey(normalizedDid, key)
                val hex = prefs.getString(itemKey, null) ?: return@synchronized null
                try {
                    hexToBytes(hex)
                } catch (e: Throwable) {
                    throw MLSStorageInitializationException.UnreadableState(
                        "Invalid keychain item value for $itemKey",
                        e,
                    )
                }
            }
        }
    }

    override suspend fun write(key: String, value: ByteArray): Unit = synchronized(lock) {
        if (sessionRevision != null && sessionRevision != MLSStorageCoordinator.currentRevision(normalizedDid)) {
            throw MLSStorageInitializationException.UnreadableState(
                "Stale keychain write for ${normalizedDid.take(16)}: revision $sessionRevision is obsolete"
            )
        }
        val permitted = sessionRevision != null && MLSStorageCoordinator.isPermitted(normalizedDid, sessionRevision)
        if (MLSStorageCoordinator.isTombstoned(normalizedDid) && !permitted) {
            throw MLSStorageInitializationException.UnreadableState(
                "Account ${normalizedDid.take(16)} is tombstoned/reset; cannot write to keychain"
            )
        }
        when (classifyContainer()) {
            ContainerState.PARTIAL -> throw MLSStorageInitializationException.MixedState(
                "Partial keychain secure store state for ${normalizedDid.take(16)}: XML exists but MasterKey alias is missing (file=$fileName)"
            )
            ContainerState.ABSENT, ContainerState.COMPLETE -> {
                val prefs = openPrefs()
                val itemKey = MLSStorageGeneration.keychainItemKey(normalizedDid, key)
                val committed = prefs.edit().putString(itemKey, value.toHex()).commit()
                if (!committed) {
                    throw MLSStorageInitializationException.UnreadableState(
                        "Failed to commit keychain write for $itemKey"
                    )
                }
            }
        }
    }

    override suspend fun delete(key: String): Unit = synchronized(lock) {
        if (sessionRevision != null && sessionRevision != MLSStorageCoordinator.currentRevision(normalizedDid)) {
            return@synchronized
        }
        val permitted = sessionRevision != null && MLSStorageCoordinator.isPermitted(normalizedDid, sessionRevision)
        if (MLSStorageCoordinator.isTombstoned(normalizedDid) && !permitted) return@synchronized
        when (classifyContainer()) {
            ContainerState.ABSENT -> Unit
            ContainerState.PARTIAL -> throw MLSStorageInitializationException.MixedState(
                "Partial keychain secure store state for ${normalizedDid.take(16)}: XML exists but MasterKey alias is missing (file=$fileName)"
            )
            ContainerState.COMPLETE -> {
                val prefs = openPrefs()
                val itemKey = MLSStorageGeneration.keychainItemKey(normalizedDid, key)
                val committed = prefs.edit().remove(itemKey).commit()
                if (!committed) {
                    throw MLSStorageInitializationException.UnreadableState(
                        "Failed to commit keychain delete for $itemKey"
                    )
                }
            }
        }
    }

    private fun ByteArray.toHex(): String = MLSBlobCrypto.bytesToHex(this)

    private fun hexToBytes(hex: String): ByteArray = MLSBlobCrypto.hexToBytes(hex)
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface MLSClientEntryPoint {
    fun mlsClient(): MLSClient
}
