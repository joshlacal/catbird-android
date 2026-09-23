package blue.catbird.di

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.local.db.MLSDatabase
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resolves the per-DID MLS database for the currently active account.
 *
 * Falls back to an "anonymous" database when not yet logged in so dependency
 * injection can safely create singletons at cold start without throwing.
 */
@Singleton
class CurrentMlsDatabase @Inject constructor(
    private val provider: DatabaseProvider,
    private val accountManager: AccountManager,
) {
    fun require(): MLSDatabase {
        val boundOwner = blue.catbird.mls.MlsCallbackAccountContext.capture()?.owner
            ?: accountManager.currentDid.value
            ?: "anonymous"
        blue.catbird.mls.MlsCallbackAccountContext.check(boundOwner)
        return provider.getDatabase(boundOwner)
    }
}
