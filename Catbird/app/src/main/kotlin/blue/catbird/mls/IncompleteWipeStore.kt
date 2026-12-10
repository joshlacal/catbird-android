package blue.catbird.mls

import android.content.Context
import androidx.core.content.edit
import java.util.concurrent.ConcurrentHashMap

/**
 * Durable record of accounts whose last local MLS wipe destroyed the wrapped keys
 * while one or more database files remained on disk.
 *
 * Entries are the account storage hashes (`MlsSdkManager.accountDidHashHex`), the
 * same opaque value the leftover files are named with, so a sign-out or account
 * deletion never persists the account's plaintext DID here.
 */
interface IncompleteWipeMarkers {
    fun add(accountHash: String)

    fun remove(accountHash: String)

    fun all(): Set<String>
}

class InMemoryIncompleteWipeMarkers : IncompleteWipeMarkers {
    private val markers = ConcurrentHashMap.newKeySet<String>()

    override fun add(accountHash: String) {
        if (accountHash.isNotEmpty()) {
            markers += accountHash
        }
    }

    override fun remove(accountHash: String) {
        markers -= accountHash
    }

    override fun all(): Set<String> = markers.toSet()
}

class IncompleteWipeStore(
    context: Context,
) : IncompleteWipeMarkers {
    private val prefs =
        (context.applicationContext ?: context)
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    override fun add(accountHash: String) {
        if (accountHash.isEmpty()) return
        synchronized(lock) {
            val current = prefs.getStringSet(KEY_MARKERS, emptySet())?.toMutableSet() ?: mutableSetOf()
            if (current.add(accountHash)) {
                prefs.edit(commit = true) { putStringSet(KEY_MARKERS, current) }
            }
        }
    }

    override fun remove(accountHash: String) {
        synchronized(lock) {
            val current = prefs.getStringSet(KEY_MARKERS, emptySet())?.toMutableSet() ?: return
            if (current.remove(accountHash)) {
                prefs.edit(commit = true) { putStringSet(KEY_MARKERS, current) }
            }
        }
    }

    override fun all(): Set<String> =
        synchronized(lock) {
            prefs.getStringSet(KEY_MARKERS, emptySet())?.toSet().orEmpty()
        }

    companion object {
        private const val PREFS_NAME = "mls_incomplete_wipes"
        private const val KEY_MARKERS = "account_hashes"
    }
}
