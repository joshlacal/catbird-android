package blue.catbird.services.mls

import blue.catbird.mls.KeychainAccess

/**
 * Bridges Rust KeychainAccess callbacks to Android secure storage.
 */
class MLSKeychainAccessBridge(
    private val secureStorage: SecureStorage
) : KeychainAccess {
    override suspend fun read(key: String): ByteArray? {
        return secureStorage.readKeychainValue(key)
    }

    override suspend fun write(key: String, value: ByteArray) {
        secureStorage.writeKeychainValue(key, value)
    }

    override suspend fun delete(key: String) {
        secureStorage.deleteKeychainValue(key)
    }
}
