package blue.catbird.data.auth

import android.content.Context
import blue.catbird.petrel.auth.gateway.CurrentAccount
import blue.catbird.petrel.auth.gateway.GatewaySessionStorage
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Android implementation of [GatewaySessionStorage] and [CurrentAccount]
 * backed by direct Android Keystore AES-256-GCM encryption
 * ([AndroidKeyStoreEncryptedStore]) so gateway session UUIDs, pending scope
 * upgrade state, and the current-DID marker are encrypted at rest with
 * per-entry AAD.
 *
 * File name: `catbird_gateway_sessions_v2` (one-shot migrated from legacy
 * `catbird_gateway_sessions`, separate from the MLS credential store so MLS
 * and gateway state have independent lifecycles). Logical session keys are
 * `session_{did}`; pending scope upgrades live under `pending_upgrade_{did}`;
 * the current DID is stored under `current_did`.
 */
class AndroidGatewaySessionStore internal constructor(
    private val storeProvider: () -> AndroidKeyStoreEncryptedStore,
) : GatewaySessionStorage,
    CurrentAccount {
    constructor(context: Context) : this(
        storeProvider = {
            AndroidKeyStoreEncryptedStore.create(
                context = context,
                storeName = PREFS_FILE_V2,
                keyAlias = KEY_ALIAS,
                legacyEncryptedPrefsName = LEGACY_PREFS_FILE,
            )
        },
    )

    private val mutex = Mutex()
    private val store: AndroidKeyStoreEncryptedStore by lazy { storeProvider() }

    // GatewaySessionStorage ------------------------------------------------

    override suspend fun saveSession(
        did: String,
        sessionId: String,
    ) = mutex.withLock {
        store.putString("$SESSION_PREFIX$did", sessionId)
    }

    override suspend fun getSession(did: String): String? =
        mutex.withLock {
            store.getString("$SESSION_PREFIX$did")
        }

    override suspend fun compareAndSwapSession(
        did: String,
        expectedOldSession: String,
        newSession: String,
    ): Boolean =
        mutex.withLock {
            val current = store.getString("$SESSION_PREFIX$did")
            if (current != expectedOldSession) {
                false
            } else {
                store.putString("$SESSION_PREFIX$did", newSession)
                true
            }
        }

    override suspend fun savePendingUpgradeData(
        did: String,
        payload: String,
    ) = mutex.withLock {
        store.putString("$PENDING_UPGRADE_PREFIX$did", payload)
    }

    override suspend fun getPendingUpgradeData(did: String): String? =
        mutex.withLock {
            store.getString("$PENDING_UPGRADE_PREFIX$did")
        }

    override suspend fun deletePendingUpgradeData(did: String) =
        mutex.withLock {
            store.remove("$PENDING_UPGRADE_PREFIX$did")
        }

    fun peekSession(did: String?): String? {
        val resolvedDid =
            did?.takeIf { it.isNotBlank() }
                ?: store.getString(CURRENT_DID_KEY)
                ?: return null
        return store.getString("$SESSION_PREFIX$resolvedDid")
    }

    override suspend fun deleteSession(did: String) =
        mutex.withLock {
            store.remove("$SESSION_PREFIX$did")
        }

    override suspend fun getAllDids(): List<String> =
        mutex.withLock {
            store
                .allKeys()
                .filter { it.startsWith(SESSION_PREFIX) }
                .map { it.removePrefix(SESSION_PREFIX) }
        }

    // CurrentAccount -------------------------------------------------------

    override suspend fun getCurrentDid(): String? =
        mutex.withLock {
            store.getString(CURRENT_DID_KEY)
        }

    override suspend fun setCurrentDid(did: String?) =
        mutex.withLock {
            if (did == null) {
                store.remove(CURRENT_DID_KEY)
            } else {
                store.putString(CURRENT_DID_KEY, did)
            }
        }

    internal companion object {
        const val PREFS_FILE_V2 = "catbird_gateway_sessions_v2"
        const val LEGACY_PREFS_FILE = "catbird_gateway_sessions"
        const val KEY_ALIAS = "catbird_auth_gateway_wrap_v1"
        const val SESSION_PREFIX = "session_"
        const val PENDING_UPGRADE_PREFIX = "pending_upgrade_"
        const val CURRENT_DID_KEY = "current_did"
    }
}
