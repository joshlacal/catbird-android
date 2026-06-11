package blue.catbird.services.mls

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.*
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.Bytes
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Date
import java.util.UUID
import android.util.Base64

/**
 * Manages device registration and identity for MLS multi-device support.
 */
public class MLSDeviceManager(
    private val apiClient: ATProtoClient,
    private val mlsAPIClient: MLSAPIClient,
    private val mlsClient: MLSClient,
    private val context: Context
    ) {
    companion object {
        private const val TAG = "MLSDeviceManager"
        private const val PREFS_NAME = "blue.catbird.mls.device_info"
        private const val DEVICE_INFO_KEY = "device_info_by_user"
        private const val SIGNATURE_PRIVATE_KEY_KEY = "blue.catbird.mls.signature_private_key"
        private const val SIGNATURE_PUBLIC_KEY_KEY = "blue.catbird.mls.signature_public_key"
        private const val DEVICE_UUID_KEY = "blue.catbird.mls.device_uuid"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val SIGNATURE_KEY_ALIAS = "blue.catbird.mls.device_signature_ed25519"
        private val ED25519_PUBLIC_KEY_PREFIX = byteArrayOf(
            0x30.toByte(), 0x2a.toByte(), 0x30.toByte(), 0x05.toByte(),
            0x06.toByte(), 0x03.toByte(), 0x2b.toByte(), 0x65.toByte(),
            0x70.toByte(), 0x03.toByte(), 0x21.toByte(), 0x00.toByte()
        )
        private const val ED25519_PUBLIC_KEY_LENGTH = 32

        private const val MIN_KEY_PACKAGES = 10
        private const val TARGET_KEY_PACKAGES = 50
        private const val INITIAL_KEY_PACKAGE_COUNT = 50
        private const val BATCH_SIZE = 5
        private const val KEY_PACKAGE_EXPIRY_DAYS = 90
    }

    @Serializable
    data class DeviceInfo(
        val deviceId: String,
        val mlsDid: String,
        val deviceUUID: String?,
        val registeredAt: Long
    )

    @Serializable
    private data class RemovePushTokenResponse(
        val success: Boolean = false
    )

    private val deviceInfoCache = mutableMapOf<String, DeviceInfo>()
    private val cacheMutex = Mutex()
    private val registrationMutex = Mutex()

    private val encryptedPrefs by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    init {
        loadDeviceInfoFromStorage()
        Log.i(TAG, "MLSDeviceManager initialized with ${deviceInfoCache.size} cached devices")
    }

    suspend fun ensureDeviceRegistered(
        userDid: String,
        pushToken: String? = null
    ): String = registrationMutex.withLock {
        val normalizedUserDid = normalizeUserDid(userDid)

        val existingInfo = cacheMutex.withLock {
            deviceInfoCache[normalizedUserDid]
        }

        if (existingInfo != null) {
            try {
                val devicePackageCount = mlsAPIClient.getDeviceKeyPackageCount(existingInfo.deviceId)
                if (devicePackageCount != null) {
                    if (devicePackageCount == 0) {
                        Log.i(
                            TAG,
                            "Cached device ${existingInfo.deviceId} has 0 server key packages; keeping registration and allowing replenish"
                        )
                    }
                    return@withLock existingInfo.mlsDid
                }

                Log.w(
                    TAG,
                    "Cached device ${existingInfo.deviceId} is missing from the server device list; re-registering"
                )
                cacheMutex.withLock {
                    deviceInfoCache.remove(normalizedUserDid)
                    saveDeviceInfoToStorage()
                }
            } catch (e: Exception) {
                throw MLSError.NetworkError(
                    "Failed to verify cached MLS device ${existingInfo.deviceId}",
                    e
                )
            }
        }

        val deviceUUID = getOrCreateDeviceUUID()
        val deviceName = getDeviceName()
        val signaturePublicKey = getOrCreateSignaturePublicKey()

        val keyPackageCount = INITIAL_KEY_PACKAGE_COUNT
        val keyPackageItems = mutableListOf<BlueCatbirdMlsChatRegisterDeviceKeyPackageItem>()

        for (i in 1..keyPackageCount) {
            val keyPackageData = mlsClient.createKeyPackage(
                userDID = userDid,
                identity = normalizedUserDid
            )

            val expirationDate = Date(System.currentTimeMillis() + KEY_PACKAGE_EXPIRY_DAYS * 24 * 60 * 60 * 1000L)

            val keyPackageItem = BlueCatbirdMlsChatRegisterDeviceKeyPackageItem(
                keyPackage = Bytes(keyPackageData),
                cipherSuite = MLSAPIClient.DEFAULT_CIPHER_SUITE,
                expires = ATProtocolDate(expirationDate.toISOString())
            )
            keyPackageItems.add(keyPackageItem)
        }

        val maxRetries = 3
        var lastError: Exception? = null

        for (attempt in 1..maxRetries) {
            try {
                val (responseCode, output) = mlsAPIClient.registerDevice(
                    deviceName = deviceName,
                    deviceUUID = deviceUUID,
                    keyPackages = keyPackageItems,
                    signaturePublicKey = signaturePublicKey,
                    pushToken = pushToken
                )

                if (responseCode != 200 || output == null) {
                    val responseError = MLSAPIError.HttpError(
                        statusCode = responseCode,
                        message = "Failed to register MLS device"
                    )
                    lastError = responseError
                    if (attempt < maxRetries) {
                        kotlinx.coroutines.delay(attempt * 2000L)
                        continue
                    } else {
                        throw responseError
                    }
                }

                val deviceInfo = DeviceInfo(
                    deviceId = output.deviceId,
                    mlsDid = output.mlsDid,
                    deviceUUID = deviceUUID,
                    registeredAt = System.currentTimeMillis()
                )

                storeDeviceCredentials(normalizedUserDid, deviceInfo)
                return@withLock output.mlsDid
            } catch (e: Exception) {
                lastError = e
                try {
                    mlsClient.clearStorage(userDid)
                } catch (clearError: Exception) {
                }

                if (attempt < maxRetries) {
                    kotlinx.coroutines.delay(attempt * 2000L)
                }
            }
        }

        deleteSignatureKey()
        throw lastError ?: MLSError.OperationFailed
    }

    suspend fun getDeviceInfo(userDid: String): DeviceInfo? = cacheMutex.withLock {
        val normalized = normalizeUserDid(userDid)
        deviceInfoCache[normalized]
    }

    suspend fun reregisterDevice(userDid: String): String {
        val normalizedUserDid = normalizeUserDid(userDid)
        cacheMutex.withLock {
            deviceInfoCache.remove(normalizedUserDid)
            saveDeviceInfoToStorage()
        }

        mlsClient.clearStorage(userDid)
        return ensureDeviceRegistered(userDid)
    }

    suspend fun recoverFromKeyPackageDesync(userDid: String) {
        val mlsDid = reregisterDevice(userDid)
    }

    suspend fun registerPushToken(userDid: String, pushToken: String): Boolean {
        if (pushToken.isBlank()) {
            Log.w(TAG, "Skipping push token registration because the token is blank")
            return false
        }

        val normalizedUserDid = normalizeUserDid(userDid)
        val existingInfo = getDeviceInfo(normalizedUserDid)

        if (existingInfo == null) {
            ensureDeviceRegistered(normalizedUserDid, pushToken)
            Log.i(TAG, "Registered device and push token for $normalizedUserDid")
            return true
        }

        val (responseCode, output) = mlsAPIClient.registerDevice(
            deviceName = getDeviceName(),
            deviceUUID = existingInfo.deviceUUID ?: getOrCreateDeviceUUID(),
            keyPackages = emptyList(),
            signaturePublicKey = ByteArray(0),
            pushToken = pushToken
        )

        if (responseCode == 404) {
            cacheMutex.withLock {
                deviceInfoCache.remove(normalizedUserDid)
                saveDeviceInfoToStorage()
            }
            ensureDeviceRegistered(normalizedUserDid, pushToken)
            Log.i(TAG, "Recovered stale device registration while updating push token")
            return true
        }

        if (responseCode !in 200..299 || output == null) {
            if (responseCode == 0) {
                throw MLSError.NetworkError("Failed to update push token (network unavailable)")
            }
            throw MLSAPIError.HttpError(
                statusCode = responseCode,
                message = "Failed to update push token"
            )
        }

        storeDeviceCredentials(
            normalizedUserDid,
            DeviceInfo(
                deviceId = output.deviceId,
                mlsDid = output.mlsDid,
                deviceUUID = existingInfo.deviceUUID ?: getOrCreateDeviceUUID(),
                registeredAt = existingInfo.registeredAt
            )
        )

        Log.i(TAG, "Updated push token for device ${output.deviceId}")
        return true
    }

    suspend fun removePushToken(userDid: String): Boolean {
        val normalizedUserDid = normalizeUserDid(userDid)
        val deviceInfo = getDeviceInfo(normalizedUserDid) ?: run {
            Log.i(TAG, "Skipping push token removal because no device info is cached for $normalizedUserDid")
            return false
        }

        val payload = buildJsonObject {
            put("action", "removeToken")
            put("deviceId", deviceInfo.deviceId)
        }

        val (responseCode, output) = apiClient.networkService.performRequest<RemovePushTokenResponse>(
            method = "POST",
            endpoint = "blue.catbird.mlsChat.registerDevice",
            headers = mapOf(
                "Content-Type" to "application/json",
                "Accept" to "application/json"
            ),
            body = payload.toString()
        )

        if (responseCode !in 200..299) {
            if (responseCode == 0) {
                throw MLSError.NetworkError("Failed to remove push token (network unavailable)")
            }
            throw MLSAPIError.HttpError(
                statusCode = responseCode,
                message = "Failed to remove push token"
            )
        }

        Log.i(TAG, "Removed push token for device ${deviceInfo.deviceId}")
        return output?.success ?: true
    }

    suspend fun monitorAndReplenishBundles(userDid: String): Pair<Int, Int> {
        ensureDeviceRegistered(userDid)
        val deviceInfo = getDeviceInfo(userDid) ?: throw MLSError.ConfigurationError
        val availableForDevice = try {
            mlsAPIClient.getDeviceKeyPackageCount(deviceInfo.deviceId)
                ?: throw MLSError.OperationFailed
        } catch (e: Exception) {
            throw MLSError.NetworkError("Failed to get stats", e)
        }

        if (availableForDevice >= MIN_KEY_PACKAGES) {
            return Pair(availableForDevice, 0)
        }

        val needed = TARGET_KEY_PACKAGES - availableForDevice
        var uploaded = 0

        while (uploaded < needed) {
            val batchSize = minOf(BATCH_SIZE, needed - uploaded)
            val batch = mutableListOf<MLSKeyPackageUploadData>()

            for (i in 1..batchSize) {
                val keyPackageData = mlsClient.createKeyPackage(
                    userDID = userDid,
                    identity = normalizeUserDid(userDid)
                )

                val expirationDate = Date(System.currentTimeMillis() + KEY_PACKAGE_EXPIRY_DAYS * 24 * 60 * 60 * 1000L)

                batch.add(MLSKeyPackageUploadData(
                    keyPackage = Base64.encodeToString(keyPackageData, Base64.NO_WRAP),
                    cipherSuite = MLSAPIClient.DEFAULT_CIPHER_SUITE,
                    expires = expirationDate.toISOString(),
                    idempotencyKey = UUID.randomUUID().toString()
                ))
            }

            try {
                mlsAPIClient.publishKeyPackagesBatch(
                    packages = batch,
                    deviceId = deviceInfo.deviceId
                )

                uploaded += batch.size
            } catch (e: Exception) {
                throw MLSError.NetworkError("Failed to upload batch", e)
            }
        }

        val finalAvailable = availableForDevice + uploaded
        return Pair(finalAvailable, uploaded)
    }

    suspend fun reconcileKeyPackagesWithServer(userDid: String): Triple<Int, Int, Boolean> {
        val serverStats = try {
            mlsAPIClient.getKeyPackageStats()
        } catch (e: Exception) {
            throw MLSError.NetworkError("Failed to query server", e)
        }

        val localBundles = try {
            mlsClient.getKeyPackageBundleCount(userDid)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to get local key package count", e)
            0
        }
        val serverAvailable = serverStats.available

        val desyncDetected = when {
            localBundles == 0 && serverAvailable > 0 -> true
            localBundles > 0 && serverAvailable == 0 -> true
            localBundles != serverAvailable -> true
            else -> false
        }

        return Triple(serverAvailable, localBundles, desyncDetected)
    }

    private suspend fun deleteDevice(userDid: String): Int {
        val normalizedUserDid = normalizeUserDid(userDid)
        val deviceInfo = getDeviceInfo(normalizedUserDid) ?: return 0

        val (responseCode, _) = apiClient.blue.catbird.mlschat.listDevices(
            BlueCatbirdMlsChatListDevicesParameters()
        )
        if (responseCode != 200) {
            Log.w(TAG, "Device cleanup request failed for ${deviceInfo.deviceId}: HTTP $responseCode")
        }
        return 0
    }

    private fun normalizeUserDid(userDid: String): String = userDid.trim()

    private fun getDeviceName(): String {
        return android.os.Build.MODEL ?: "Android Device"
    }

    private fun getOrCreateDeviceUUID(): String {
        val stored = encryptedPrefs.getString(DEVICE_UUID_KEY, null)
        if (stored != null) {
            return stored
        }

        val androidId = android.provider.Settings.Secure.getString(
            context.contentResolver,
            android.provider.Settings.Secure.ANDROID_ID
        )

        val uuid = androidId ?: UUID.randomUUID().toString()
        encryptedPrefs.edit().putString(DEVICE_UUID_KEY, uuid).apply()
        return uuid
    }

    private fun getOrCreateSignaturePublicKey(): ByteArray {
        val storedPublicKey = encryptedPrefs.getString(SIGNATURE_PUBLIC_KEY_KEY, null)
        if (storedPublicKey != null) {
            val publicKeyBytes = Base64.decode(storedPublicKey, Base64.DEFAULT)
            if (publicKeyBytes.size == ED25519_PUBLIC_KEY_LENGTH) {
                return publicKeyBytes
            }

            Log.w(
                TAG,
                "Discarding stored MLS signature public key with unexpected length ${publicKeyBytes.size}"
            )
            deleteSignatureKey()
        }

        getStoredKeystoreEd25519PublicKey()?.let { publicKeyBytes ->
            persistSignaturePublicKey(publicKeyBytes)
            return publicKeyBytes
        }

        generateKeystoreEd25519PublicKey()?.let { publicKeyBytes ->
            persistSignaturePublicKey(publicKeyBytes)
            return publicKeyBytes
        }

        val fallbackPublicKey = ByteArray(ED25519_PUBLIC_KEY_LENGTH).also {
            SecureRandom().nextBytes(it)
        }
        Log.w(
            TAG,
            "AndroidKeyStore Ed25519 unavailable on API ${Build.VERSION.SDK_INT}; using persisted 32-byte MLS device signature identifier"
        )
        persistSignaturePublicKey(fallbackPublicKey)
        return fallbackPublicKey
    }

    private fun generateKeystoreEd25519PublicKey(): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return null
        }

        return try {
            val generator = KeyPairGenerator.getInstance(
                "Ed25519",
                ANDROID_KEYSTORE
            )
            val spec = KeyGenParameterSpec.Builder(
                SIGNATURE_KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            ).build()
            generator.initialize(spec)
            extractEd25519PublicKey(generator.generateKeyPair().public.encoded)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to generate AndroidKeyStore Ed25519 device key", e)
            null
        }
    }

    private fun getStoredKeystoreEd25519PublicKey(): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return null
        }

        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val certificate = keyStore.getCertificate(SIGNATURE_KEY_ALIAS) ?: return null
            extractEd25519PublicKey(certificate.publicKey.encoded)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load stored AndroidKeyStore Ed25519 device key", e)
            null
        }
    }

    private fun persistSignaturePublicKey(publicKeyBytes: ByteArray) {
        encryptedPrefs.edit()
            .remove(SIGNATURE_PRIVATE_KEY_KEY)
            .putString(
                SIGNATURE_PUBLIC_KEY_KEY,
                Base64.encodeToString(publicKeyBytes, Base64.NO_WRAP)
            )
            .apply()
    }

    private fun extractEd25519PublicKey(encodedPublicKey: ByteArray): ByteArray {
        if (encodedPublicKey.size != ED25519_PUBLIC_KEY_PREFIX.size + ED25519_PUBLIC_KEY_LENGTH) {
            throw MLSError.StorageError(
                "Unexpected Ed25519 public key length: ${encodedPublicKey.size}"
            )
        }

        val prefix = encodedPublicKey.copyOfRange(0, ED25519_PUBLIC_KEY_PREFIX.size)
        if (!prefix.contentEquals(ED25519_PUBLIC_KEY_PREFIX)) {
            throw MLSError.StorageError("Unexpected Ed25519 public key encoding")
        }

        return encodedPublicKey.copyOfRange(
            ED25519_PUBLIC_KEY_PREFIX.size,
            encodedPublicKey.size
        )
    }

    private fun deleteSignatureKey() {
        encryptedPrefs.edit()
            .remove(SIGNATURE_PRIVATE_KEY_KEY)
            .remove(SIGNATURE_PUBLIC_KEY_KEY)
            .apply()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                if (keyStore.containsAlias(SIGNATURE_KEY_ALIAS)) {
                    keyStore.deleteEntry(SIGNATURE_KEY_ALIAS)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to delete AndroidKeyStore Ed25519 device key", e)
            }
        }
    }

    private suspend fun storeDeviceCredentials(userDid: String, deviceInfo: DeviceInfo) {
        cacheMutex.withLock {
            deviceInfoCache[userDid] = deviceInfo
            saveDeviceInfoToStorage()
        }
    }

    private fun loadDeviceInfoFromStorage() {
        try {
            val jsonString = encryptedPrefs.getString(DEVICE_INFO_KEY, null) ?: return
            val deviceInfoMap = json.decodeFromString<Map<String, DeviceInfo>>(jsonString)
            deviceInfoCache.putAll(deviceInfoMap)
        } catch (e: Exception) {
        }
    }

    private fun saveDeviceInfoToStorage() {
        try {
            val jsonString = json.encodeToString(deviceInfoCache)
            encryptedPrefs.edit().putString(DEVICE_INFO_KEY, jsonString).apply()
        } catch (e: Exception) {
        }
    }
}
