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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelChildren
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

    private val reconcileScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val isInitialized: Boolean get() = clientBridge != null

    /**
     * Create or retrieve the CatbirdClientBridge for a user.
     * Lazy — only called on first MLS operation after authentication.
     */
    @Synchronized
    fun ensureContext(userDid: String): CatbirdClientBridge {
        val normalizedDid = MLSStorageGeneration.normalizeDid(userDid)
        if (currentUserDid == normalizedDid && clientBridge != null) {
            return clientBridge!!
        }

        shutdown()

        val dbDir = MLSStorageGeneration.rustDatabaseDirectory(appContext).apply { mkdirs() }
        val dbFile = MLSStorageGeneration.rustDatabaseFile(appContext, normalizedDid)
        val dbPath = dbFile.absolutePath

        val context = MLSStorageCoordinator.coordinateOpen(
            context = appContext,
            kind = MLSStorageGeneration.KIND_RUST_STATE,
            userDid = normalizedDid,
            keyStoreManager = keyStoreManager,
        ) { attemptUuid, isFirstCreation ->
            val encryptionKey = MLSBlobCrypto.bytesToHex(
                keyStoreManager.getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, normalizedDid)
            )

            val keychainImpl = AndroidKeychainAccess(appContext, normalizedDid)
            val mlsCtx = MlsContext(dbPath, encryptionKey, keychainImpl)
            // Route Rust-side log output (info_log!/warn_log!/error_log! macros in
            // catbird-mls) to Timber so Rust-layer diagnostics appear in logcat
            // under the MLSRust tag.
            mlsCtx.setLogger(AndroidMLSLogger())

            // Field-level encryption (Stage 3, Task 14): load the per-user content
            // root key and install it into the Rust context BEFORE any encrypt or
            // decrypt is attempted. The key lives in a separate
            // EncryptedSharedPreferences file from the SQLCipher DB key (different
            // MasterKey alias) for defense-in-depth. See KeyStoreManager.
            try {
                val rootKey = keyStoreManager.getOrCreateContentRootKey(normalizedDid)
                mlsCtx.setContentRootKey(rootKey)
            } catch (e: Throwable) {
                // Hard-failure: without a root key we cannot encrypt or decrypt
                // payloads. Log + rethrow so the caller surfaces a setup error
                // instead of silently degrading to legacy plaintext writes.
                Timber.e(e, "Failed to install content root key for MLS context")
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

            // Layer 3: register the quarantine event observer. UniFFI Optional
            // wrapper — passing null detaches. Survives the OrchestratorBridge
            // lifetime; cleared on shutdown() below.
            try {
                orchestrator.setEventCallback(quarantineObserver)
            } catch (e: Throwable) {
                Timber.w(e, "Failed to register quarantine observer on OrchestratorBridge")
            }

            clientBridge = bridge
            orchestratorBridge = orchestrator
            mlsContext = context
            currentUserDid = normalizedDid

            // Wire the circular dependency: MLSBlockCoordinator needs a way to
            // enumerate groups (backed by MLSClient.getContext().listGroups())
            // and process Welcome payloads, while MLSClient needs to invoke
            // MLSBlockCoordinator's handler on group events.
            if (reconciledForDid != normalizedDid) {
                reconciledForDid = normalizedDid
                reconcileScope.launch {
                    try {
                        blockCoordinator.get().reconcile()
                    } catch (e: Throwable) {
                        Timber.w(e, "MLS block reconciliation failed")
                    }
                }
            }

            // Reconcile orphaned key packages in the background on cold start (#68).
            // A prior session might have crashed between generateKeyPackage and
            // uploadKeyPackages, leaving local keypairs that the server never saw.
            // listKeyPackageHashes reads from SQLite; syncKeyPackages calls
            // the server to check which hashes exist and deletes the rest locally.
            reconcileScope.launch {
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

            return bridge
        } catch (e: Throwable) {
            runCatching { orchestrator?.close() }
            runCatching { bridge?.close() }
            runCatching { context.close() }
            throw e
        }
    }

    fun getClientBridge(): CatbirdClientBridge =
        clientBridge ?: throw IllegalStateException("MLS not initialized. Call ensureContext first.")

    fun getOrchestrator(): OrchestratorBridge =
        orchestratorBridge ?: throw IllegalStateException("MLS not initialized. Call ensureContext first.")

    /** Sign only while the initialized MLS context is still owned by [userDid]. */
    @Synchronized
    fun signDeviceAuthChallenge(userDid: String, challenge: ByteArray): ByteArray {
        val normalized = MLSStorageGeneration.normalizeDid(userDid)
        if (currentUserDid != normalized) {
            throw IllegalStateException("MLS context changed during device authentication")
        }
        // c7ed's generated clean-chat API no longer exposes a device-auth
        // signing method. Keep the account/lifecycle guard, then fail closed
        // until the dedicated signed-auth adapter is propagated.
        throw CanonicalChatBindingUnavailableException("deviceAuthSigning")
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

    @Synchronized
    fun shutdown() {
        reconcileScope.coroutineContext.cancelChildren()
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
        reconciledForDid = null
        Timber.i("MLS context shut down")
    }

    /**
     * Explicit destructive account reset for [userDid].
     * Shuts down active bridge/context and coordinates deletion across Rust, Room, keys, and credentials.
     */
    fun resetAccount(userDid: String) {
        val normalized = MLSStorageGeneration.normalizeDid(userDid)
        if (currentUserDid == normalized) {
            shutdown()
        }
        databaseProvider.clearDatabase(normalized)
        MLSStorageCoordinator.coordinateReset(
            context = appContext,
            userDid = normalized,
            keyStoreManager = keyStoreManager,
            credentialStore = credentialStore,
        )
    }

    private fun sha256Hex(input: String): String =
        MLSStorageGeneration.sha256Hex(input)
}
/**
 * Android Keychain implementation for MlsContext in the OpenMLS 0.9 clean storage generation.
 * Routes to EncryptedSharedPreferences with dedicated MasterKey.
 */
private class AndroidKeychainAccess(
    private val context: android.content.Context,
    private val userDid: String,
) : KeychainAccess {
    private val normalizedDid = MLSStorageGeneration.normalizeDid(userDid)

    private val prefs by lazy {
        val masterKey = androidx.security.crypto.MasterKey.Builder(
            context,
            MLSStorageGeneration.KEYCHAIN_MASTER_KEY_ALIAS,
        )
            .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
            .build()
        androidx.security.crypto.EncryptedSharedPreferences.create(
            context,
            MLSStorageGeneration.keychainPrefsName(normalizedDid),
            masterKey,
            androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    override suspend fun read(key: String): ByteArray? {
        val itemKey = MLSStorageGeneration.keychainItemKey(normalizedDid, key)
        val hex = prefs.getString(itemKey, null) ?: return null
        return try {
            hexToBytes(hex)
        } catch (e: Throwable) {
            throw MLSStorageInitializationException.UnreadableState(
                "Invalid keychain item value for $itemKey",
                e,
            )
        }
    }

    override suspend fun write(key: String, value: ByteArray) {
        val itemKey = MLSStorageGeneration.keychainItemKey(normalizedDid, key)
        prefs.edit().putString(itemKey, value.toHex()).commit()
    }

    override suspend fun delete(key: String) {
        val itemKey = MLSStorageGeneration.keychainItemKey(normalizedDid, key)
        prefs.edit().remove(itemKey).commit()
    }

    private fun ByteArray.toHex(): String = MLSBlobCrypto.bytesToHex(this)

    private fun hexToBytes(hex: String): ByteArray = MLSBlobCrypto.hexToBytes(hex)
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface MLSClientEntryPoint {
    fun mlsClient(): MLSClient
}
