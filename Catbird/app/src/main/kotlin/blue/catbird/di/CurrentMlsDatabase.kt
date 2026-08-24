package blue.catbird.di

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.local.db.MLSDatabase
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resolves the per-DID MLS database for the currently active account.
 *
 * MLS DAOs resolve through this at use time rather than caching a start-time
 * singleton, so switching accounts re-targets every consumer without leaking
 * one account's ratchets into another.
 */
@Singleton
class CurrentMlsDatabase @Inject constructor(
    private val provider: DatabaseProvider,
    private val accountManager: AccountManager,
) {
    fun require(): MLSDatabase {
        val did = accountManager.currentDid.value
            ?: throw IllegalStateException("No active account to resolve MLS database")
        return provider.getDatabase(did)
    }
}
