package blue.catbird.domain.model

import java.util.Date

/**
 * Domain model for MLS key packages
 *
 * Represents a key package used for adding members to conversations.
 * This is the domain layer representation for key package data.
 */
data class KeyPackage(
    val keyPackageID: String,
    val userDID: String,
    val keyPackageData: ByteArray,
    val createdAt: Date,
    val expiresAt: Date?,
    val isConsumed: Boolean,
    val consumedAt: Date?
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as KeyPackage

        if (keyPackageID != other.keyPackageID) return false
        if (userDID != other.userDID) return false
        if (!keyPackageData.contentEquals(other.keyPackageData)) return false

        return true
    }

    override fun hashCode(): Int {
        var result = keyPackageID.hashCode()
        result = 31 * result + userDID.hashCode()
        result = 31 * result + keyPackageData.contentHashCode()
        return result
    }

    /**
     * Check if key package is expired
     */
    val isExpired: Boolean
        get() = expiresAt?.let { it.before(Date()) } ?: false

    /**
     * Check if key package is available for use
     */
    val isAvailable: Boolean
        get() = !isConsumed && !isExpired

    /**
     * Size of the key package data in bytes
     */
    val size: Int
        get() = keyPackageData.size
}

/**
 * Statistics for key package management
 */
data class KeyPackageStats(
    val totalCount: Int,
    val availableCount: Int,
    val consumedCount: Int,
    val expiredCount: Int,
    val needsReplenishment: Boolean
) {
    companion object {
        const val MIN_AVAILABLE_COUNT = 10
        const val REPLENISH_THRESHOLD = 5
    }

    /**
     * Check if replenishment is needed
     */
    fun shouldReplenish(): Boolean = availableCount < REPLENISH_THRESHOLD
}

/**
 * Result of key package reconciliation with server
 */
data class ReconciliationResult(
    val localCount: Int,
    val serverCount: Int,
    val uploaded: Int,
    val deleted: Int,
    val errors: List<String>
) {
    /**
     * Check if reconciliation was successful
     */
    val isSuccessful: Boolean
        get() = errors.isEmpty()

    /**
     * Check if counts are now in sync
     */
    val isInSync: Boolean
        get() = localCount == serverCount
}
