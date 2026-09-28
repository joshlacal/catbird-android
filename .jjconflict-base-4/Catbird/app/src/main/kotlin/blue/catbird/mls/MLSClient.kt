package blue.catbird.mls

import android.app.Application
import blue.catbird.crypto.KeyStoreManager
import dagger.Lazy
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

    private data class RequestHandles(val owner: String, val context: MlsContext,
        val client: CatbirdClientBridge, val orchestrator: OrchestratorBridge, val authorityCheck: () -> Unit)

    @Volatile private var requestHandles: RequestHandles? = null
    private val callbackGeneration = java.util.concurrent.atomic.AtomicLong(0)

    private fun requestHandlesFor(userDid: String): RequestHandles =
        requireNotNull(requestHandles?.takeIf { it.owner == userDid }) { "Secure messaging account changed" }
            .also { MlsCallbackAccountContext.check(userDid); it.authorityCheck() }

    /** One immutable handle set prevents mixing account and context during a switch.
     * Callback reads stay lock-free while shutdown may wait for Rust work to finish. */
    fun requestBridgeFor(userDid: String): CatbirdClientBridge = requestHandlesFor(userDid).client

    fun requestContextFor(userDid: String): MlsContext = requestHandlesFor(userDid).context

    fun requestOrchestratorFor(userDid: String): OrchestratorBridge = requestHandlesFor(userDid).orchestrator

    /** Capture before queueing work; same-account runtime replacement also invalidates it. */
    internal fun captureAccountOperation(userDid: String? = null): MlsAccountOperation {
        val handles = requireNotNull(requestHandles) { "Secure messaging is not initialized" }
        check(userDid == null || handles.owner == userDid) { "Secure messaging account changed" }
        MlsCallbackAccountContext.check(handles.owner)
        val generation = callbackGeneration.get()
        val fence = MlsCallbackAccountFence(handles.owner) {
            check(callbackGeneration.get() == generation && requestHandles === handles) { "MLS runtime changed" }
            handles.authorityCheck()
        }
        fence.check()
        return MlsAccountOperation(fence, handles.client, handles.orchestrator, handles.context)
    }

    internal suspend fun pendingGroupInvitationFor(userDid: String, conversationID: String): Boolean {
        val handles = requestHandlesFor(userDid)
        val pending = platformLayer.pendingGroupInvitation(userDid, conversationID)
        check(requestHandlesFor(userDid) === handles) { "Secure messaging account changed" }
        return pending
    }


    /**
     * Create or retrieve the CatbirdClientBridge for a user.
     * Lazy — only called on first MLS operation after authentication.
     */
    @Synchronized
    fun ensureContext(userDid: String): CatbirdClientBridge {
        if (currentUserDid == userDid && clientBridge != null &&
            runCatching { requireNotNull(requestHandles).authorityCheck() }.isSuccess) {
            return clientBridge!!
        }

        shutdown()

        val didHash = sha256Hex(userDid)
        val dbDir = File(appContext.filesDir, "mls-state").apply { mkdirs() }
        val dbPath = File(dbDir, "$didHash.db").absolutePath

        val encryptionKey = MLSBlobCrypto.bytesToHex(keyStoreManager.getOrCreateDatabaseKey())

        val keychainImpl = AndroidKeychainAccess(appContext, userDid)
        val context = MlsContext(dbPath, encryptionKey, keychainImpl)
        // Route Rust-side log output (info_log!/warn_log!/error_log! macros in
        // catbird-mls) to Timber so Rust-layer diagnostics appear in logcat
        // under the MLSRust tag.
        context.setLogger(AndroidMLSLogger())

        // Field-level encryption (Stage 3, Task 14): load the per-user content
        // root key and install it into the Rust context BEFORE any encrypt or
        // decrypt is attempted. The key lives in a separate
        // EncryptedSharedPreferences file from the SQLCipher DB key (different
        // MasterKey alias) for defense-in-depth. See KeyStoreManager.
        try {
            val rootKey = keyStoreManager.getOrCreateContentRootKey(userDid)
            context.setContentRootKey(rootKey)
        } catch (e: Throwable) {
            // Hard-failure: without a root key we cannot encrypt or decrypt
            // payloads. Log + rethrow so the caller surfaces a setup error
            // instead of silently degrading to legacy plaintext writes.
            Timber.e(e, "Failed to install content root key for MLS context")
            throw e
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

        val generation = callbackGeneration.incrementAndGet()
        val authorityCheck = platformLayer.captureRuntimeAuthority(userDid)
        val callbackFence = MlsCallbackAccountFence(userDid) {
            check(callbackGeneration.get() == generation) { "MLS callback runtime changed" }
            authorityCheck()
        }
        val storageCallbacks = accountBoundMlsCallback(OrchestratorStorageCallback::class.java, platformLayer, callbackFence)
        val apiCallbacks = accountBoundMlsCallback(OrchestratorApiCallback::class.java, platformLayer, callbackFence)
        val credentialCallbacks = accountBoundMlsCallback(OrchestratorCredentialCallback::class.java, platformLayer, callbackFence)
        val bridge = CatbirdClientBridge(
            userDid = userDid,
            mlsContext = context,
            storage = storageCallbacks,
            apiClient = apiCallbacks,
            credentials = credentialCallbacks,
            capabilities = capabilities,
            config = config,
        )

        val orchestrator = OrchestratorBridge(
            mlsContext = context,
            storage = storageCallbacks,
            apiClient = apiCallbacks,
            credentials = credentialCallbacks,
            capabilities = capabilities,
            config = config,
        )
        orchestrator.initialize(userDid)

        // Layer 3: register the quarantine event observer. UniFFI Optional
        // wrapper — passing null detaches. Survives the OrchestratorBridge
        // lifetime; cleared on shutdown() below.
        try {
            orchestrator.setEventCallback(quarantineObserver)
        } catch (e: Throwable) {
            Timber.w(e, "Failed to register OrchestratorEventCallback (quarantine UI will be silent)")
        }

        this.mlsContext = context
        this.clientBridge = bridge
        this.orchestratorBridge = orchestrator
        this.currentUserDid = userDid
        this.requestHandles = RequestHandles(userDid, context, bridge, orchestrator, authorityCheck)

        Timber.i("MLS context created for user ${didHash.take(8)}...")

        // Kick off one-shot block reconciliation per-login. Runs in the
        // background so context creation stays fast; the coordinator is
        // idempotent and tolerates network failures. See MLSBlockCoordinator.
        if (reconciledForDid != userDid) {
            reconciledForDid = userDid
            reconcileScope.launch {
                runCatching { blockCoordinator.get().reconcile() }
                    .onFailure { Timber.w(it, "MLS block reconciliation failed") }
            }
        }

        // Cold-start key-package sync: enumerate this device's local KP
        // hashes and tell the server to evict any it holds that we no
        // longer have. Fixes the NoMatchingKeyPackage failure mode where
        // a sender uses a server-stored KP that the recipient evicted
        // (e.g., app reinstall, DB wipe, device rotation). Skipped if
        // the local manifest is empty — that happens on first install
        // before publish, and syncing zero hashes would nuke any KPs the
        // server has for this device, briefly leaving us with none until
        // replenish runs.
        reconcileScope.launch {
            runCatching {
                val hashes = context.debugListKeyPackageHashes()
                if (hashes.isEmpty()) {
                    Timber.i("MLS cold-start KP sync skipped — local manifest empty")
                    return@runCatching
                }
                val deviceId = platformLayer.getDeviceUuid(userDid).orEmpty()
                if (deviceId.isEmpty()) {
                    Timber.w("MLS cold-start KP sync skipped — no device UUID yet")
                    return@runCatching
                }
                val result = platformLayer.syncKeyPackages(hashes, deviceId)
                Timber.i(
                    "MLS cold-start KP sync: ${result.orphanedCount} orphaned, " +
                        "${result.deletedCount} deleted (local=${hashes.size})"
                )
            }.onFailure { Timber.w(it, "MLS cold-start KP sync failed") }
        }

        return bridge
    }

    fun getClientBridge(): CatbirdClientBridge =
        clientBridge ?: throw IllegalStateException("MLS not initialized. Call ensureContext first.")

    fun getOrchestrator(): OrchestratorBridge =
        orchestratorBridge ?: throw IllegalStateException("MLS not initialized. Call ensureContext first.")

    /** Sign only while the initialized MLS context is still owned by [userDid]. */
    @Synchronized
    fun signDeviceAuthChallenge(userDid: String, challenge: ByteArray): ByteArray {
        if (currentUserDid != userDid) {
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
        callbackGeneration.incrementAndGet()
        requestHandles = null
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

    private fun sha256Hex(input: String): String =
        MLSBlobCrypto.bytesToHex(
            MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray())
        )
}

/**
 * Android Keychain implementation for MlsContext.
 * Routes to EncryptedSharedPreferences via KeyStoreManager.
 */
private class AndroidKeychainAccess(
    private val context: android.content.Context,
    private val userDid: String,
) : KeychainAccess {

    private val prefs by lazy {
        val masterKey = androidx.security.crypto.MasterKey.Builder(context)
            .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
            .build()
        androidx.security.crypto.EncryptedSharedPreferences.create(
            context,
            "catbird_mls_keychain_$userDid",
            masterKey,
            androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    override suspend fun read(key: String): ByteArray? {
        val hex = prefs.getString("mls_${userDid}_$key", null) ?: return null
        return hexToBytes(hex)
    }

    override suspend fun write(key: String, value: ByteArray) {
        prefs.edit().putString("mls_${userDid}_$key", value.toHex()).apply()
    }

    override suspend fun delete(key: String) {
        prefs.edit().remove("mls_${userDid}_$key").apply()
    }

    private fun ByteArray.toHex(): String = MLSBlobCrypto.bytesToHex(this)

    private fun hexToBytes(hex: String): ByteArray = MLSBlobCrypto.hexToBytes(hex)
}
