package blue.catbird.services.mls

import android.util.Log
import blue.catbird.petrel.core.types.ATProtocolDate
import java.time.Instant
import java.util.Date
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Manages MLS key packages: creation, persistence, and server synchronization.
 * Ported from iOS MLSKeyPackageManager.swift
 */
class MLSKeyPackageManager(
    private val client: MLSClient,
    private val apiClient: MLSAPIClient
) {
    companion object {
        private const val TAG = "MLSKeyPackageManager"
        private const val DEFAULT_CIPHER_SUITE = MLSAPIClient.DEFAULT_CIPHER_SUITE
        private const val KEY_PACKAGE_REFRESH_INTERVAL_MS = 300 * 1000L // 300 seconds per spec §10
        private const val MIN_REFRESH_INTERVAL_MS = 300 * 1000L // 5 minutes
    }

    // State
    private var lastKeyPackageRefresh: Long? = null
    private var replenishmentCooldownUntil: Long? = null
    private val mutex = Mutex()

    // Exhausted key packages cache (DID -> Set of hashes)
    private val exhaustedKeyPackageHashes = mutableMapOf<String, MutableSet<String>>()

    /**
     * Mark a key package hash as exhausted for a specific DID
     */
    fun markKeyPackageExhausted(hash: String, forDid: String) {
        synchronized(exhaustedKeyPackageHashes) {
            val exhausted = exhaustedKeyPackageHashes.getOrPut(forDid) { mutableSetOf() }
            exhausted.add(hash)
            Log.d(TAG, "MARKED EXHAUSTED: ${hash.take(8)} for $forDid")
        }
    }

    /**
     * Clear exhausted key packages for a DID (e.g. after refresh)
     */
    fun clearExhaustedKeyPackages(forDid: String) {
        synchronized(exhaustedKeyPackageHashes) {
            if (exhaustedKeyPackageHashes.remove(forDid) != null) {
                Log.d(TAG, "Cleared exhausted key packages for $forDid")
            }
        }
    }

    /**
     * Smart key package refresh (preferred method)
     */
    suspend fun checkAndRefillKeyPackages(userDID: String) {
        mutex.withLock {
        Log.d(TAG, "🔍 Checking if key package refresh is needed (smart monitoring)")

        val deviceInfo = client.getDeviceInfo(userDID) ?: run {
            client.ensureDeviceRegistered(userDID)
            client.getDeviceInfo(userDID)
        } ?: throw MLSError.ConfigurationError

        val now = System.currentTimeMillis()

        // Check cooldown
        replenishmentCooldownUntil?.let { cooldown ->
            if (now < cooldown) {
                val remaining = (cooldown - now) / 1000
                Log.w(TAG, "⏸️ Replenishment in cooldown for another ${remaining}s - skipping")
                return
            } else {
                replenishmentCooldownUntil = null
            }
        }

        // Check refresh interval (unless first time)
        val availableForDevice = try {
            apiClient.getDeviceKeyPackageCount(deviceInfo.deviceId) ?: 0
        } catch (e: Exception) {
            Log.w(TAG, "⚠️ Failed to fetch key package stats: ${e.message}")
            return
        }

        val isFirstTime = availableForDevice == 0
        if (isFirstTime) {
            Log.i(TAG, "🆕 First-time registration detected (0 packages on server) - bypassing rate limit")
        } else {
            lastKeyPackageRefresh?.let { last ->
                val timeSinceLast = now - last
                if (timeSinceLast < MIN_REFRESH_INTERVAL_MS) {
                    Log.i(TAG, "⏱️ Too soon since last refresh (${timeSinceLast / 1000}s ago), skipping")
                    return
                }
            }
        }

        // Check inventory levels (spec §10: threshold=10, target=50)
        val threshold = 10
        if (availableForDevice >= threshold) {
            Log.d(TAG, "Key packages are sufficient for device ${deviceInfo.deviceId}: $availableForDevice >= $threshold")
            lastKeyPackageRefresh = now
            return
        }

        Log.w(TAG, "Key package count for device ${deviceInfo.deviceId} ($availableForDevice) below threshold ($threshold) - replenishing...")

        // Calculate needed amount (target 50 per spec §10)
        val count = 50 - availableForDevice
        try {
            uploadKeyPackageBatchSmart(userDID, count)
            lastKeyPackageRefresh = System.currentTimeMillis()
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error during replenishment: ${e.message}")
            // Don't throw, just log
        }
    }
    }

    /**
     * Smart batch upload
     */
    suspend fun uploadKeyPackageBatchSmart(userDID: String, count: Int = 100) {
        Log.i(TAG, "🔄 Starting smart key package replenishment (requested count: $count)...")

        val cachedDeviceInfo = client.getDeviceInfo(userDID)
        val mlsDid = cachedDeviceInfo?.mlsDid ?: client.ensureDeviceRegistered(userDID)
        val deviceInfo = cachedDeviceInfo ?: client.getDeviceInfo(userDID) ?: throw MLSError.ConfigurationError
        Log.i(TAG, "📱 Device registered for replenishment: ${deviceInfo.deviceId} ($mlsDid)")

        val generateCount = count.coerceIn(1, 100)
        Log.i(TAG, "📦 Generating $generateCount key packages")

        val packages = mutableListOf<MLSKeyPackageUploadData>()
        val expiryTime = System.currentTimeMillis() + (30L * 24 * 60 * 60 * 1000)
        val expiryDate = java.util.Date(expiryTime)
        val expiryString = toISO8601String(expiryDate)

        for (i in 0 until generateCount) {
            try {
                // Generate locally (persisted to SQLite by Rust)
                val keyPackageBytes = client.createKeyPackage(userDID)
                val keyPackageBase64 = android.util.Base64.encodeToString(keyPackageBytes, android.util.Base64.NO_WRAP)

                packages.add(MLSKeyPackageUploadData(
                    keyPackage = keyPackageBase64,
                    cipherSuite = DEFAULT_CIPHER_SUITE,
                    expires = expiryString,
                    idempotencyKey = UUID.randomUUID().toString().lowercase()
                ))
            } catch (e: Exception) {
                Log.e(TAG, "Failed to generate key package $i: ${e.message}")
                break
            }
        }

        if (packages.isEmpty()) {
            Log.w(TAG, "No packages generated, aborting upload")
            return
        }

        Log.i(TAG, "📤 Uploading ${packages.size} packages to server")

        try {
            val result = apiClient.publishKeyPackagesBatch(
                packages = packages,
                deviceId = deviceInfo.deviceId
            )
            Log.i(TAG, "✅ Batch upload complete: ${result.succeeded} succeeded, ${result.failed} failed")

            if (result.succeeded > 0) {
                clearExhaustedKeyPackages(userDID)
            }
            
            // Handle logical rate limits if needed (based on errors)
        } catch (e: Exception) {
            if (e is MLSAPIError && e.message?.contains("429") == true) {
                 handleRateLimit()
            } else if (e.message?.contains("429") == true) {
                handleRateLimit()
            }
            throw e
        }
    }

    private fun handleRateLimit() {
        val cooldownMs = 300 * 1000L // 5 minutes
        replenishmentCooldownUntil = System.currentTimeMillis() + cooldownMs
        Log.w(TAG, "⚠️ Rate limited. Pausing replenishment for ${cooldownMs/1000}s")
    }

    private fun toISO8601String(date: java.util.Date): String {
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
        sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return sdf.format(date)
    }
}
