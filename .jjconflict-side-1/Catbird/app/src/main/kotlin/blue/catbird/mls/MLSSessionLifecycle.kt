package blue.catbird.mls

import blue.catbird.di.IoDispatcher
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Login/session restore entry point for the MLS startup contract.
 *
 * This is intentionally independent from [MLSInitializer]'s foreground lifecycle
 * observer so auth can await MLS readiness before publishing Authenticated state.
 */
@Singleton
class MLSSessionLifecycle @Inject constructor(
    private val deviceManager: MLSDeviceManager,
    private val keyPackageManager: MLSKeyPackageManager,
    private val syncEngine: MLSSyncEngine,
    private val mlsClient: MLSClient,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    suspend fun initializeForAuthenticatedUser(userDid: String, sessionRevision: Long): Boolean = withContext(ioDispatcher) {
        Timber.i("MLS session lifecycle: preparing ${userDid.take(16)}...")

        deviceManager.ensureDeviceRegistered(userDid, sessionRevision)
        Timber.i("MLS session lifecycle: device registered")

        keyPackageManager.replenishIfNeeded()
        Timber.i("MLS session lifecycle: key packages checked")

        if (!verifyKeyPackagesPublished()) {
            Timber.e(
                "MLS session lifecycle aborted: device has 0 key packages on server " +
                    "after replenish. Authenticated MLS state will not be published."
            )
            return@withContext false
        }

        syncEngine.syncWithServer(fullSync = true)
        Timber.i("MLS session lifecycle: initial full sync complete")
        true
    }

    private suspend fun verifyKeyPackagesPublished(): Boolean {
        repeat(KEY_PACKAGE_VERIFY_ATTEMPTS) { attempt ->
            val count = mlsClient.getServerKeyPackageCount()
            if (count > 0u) {
                Timber.i("MLS session lifecycle: verified $count key packages published")
                return true
            }

            Timber.w(
                "MLS session lifecycle: 0 key packages on server, " +
                    "attempt ${attempt + 1}/$KEY_PACKAGE_VERIFY_ATTEMPTS"
            )
            if (attempt < KEY_PACKAGE_VERIFY_ATTEMPTS - 1) {
                delay(KEY_PACKAGE_VERIFY_DELAY_MS)
            }
        }
        return false
    }

    private companion object {
        const val KEY_PACKAGE_VERIFY_ATTEMPTS = 3
        const val KEY_PACKAGE_VERIFY_DELAY_MS = 1_000L
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface MLSSessionLifecycleEntryPoint {
    fun mlsSessionLifecycle(): MLSSessionLifecycle
}
