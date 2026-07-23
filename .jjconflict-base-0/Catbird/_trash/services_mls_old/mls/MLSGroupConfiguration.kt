package blue.catbird.services.mls

import blue.catbird.mls.GroupConfig

/**
 * MLS Group Configuration
 *
 * Mirrors iOS MLSGroupConfiguration for consistent group behavior across platforms.
 * Controls message ordering, out-of-order tolerance, and epoch management.
 *
 * Configuration parameters:
 * - maxPastEpochs: How many past epochs to retain for out-of-order message processing
 * - outOfOrderTolerance: Maximum generation gap for accepting out-of-order messages
 * - maximumForwardDistance: Maximum epochs ahead to allow (prevents DoS via epoch skip)
 * - useCiphertext: Whether to use ciphertext messages (vs plaintext for debugging)
 */
data class MLSGroupConfiguration(
    /**
     * Maximum number of past epochs to retain
     *
     * Controls memory usage and ability to decrypt delayed messages.
     * Higher values allow more out-of-order message tolerance but use more memory.
     *
     * Default: 5 epochs
     */
    val maxPastEpochs: UInt = 5u,

    /**
     * Out-of-order tolerance for message generations
     *
     * Maximum generation gap allowed for accepting messages within the same epoch.
     * Prevents accepting messages that are too far out of order.
     *
     * Default: 10 messages
     */
    val outOfOrderTolerance: UInt = 10u,

    /**
     * Maximum forward distance in epochs
     *
     * Prevents denial-of-service attacks via epoch exhaustion.
     * Limits how far ahead a member can advance the group epoch.
     *
     * Default: 2000 epochs
     */
    val maximumForwardDistance: UInt = 2000u,

    /**
     * Maximum allowed lifetime for leaf nodes in seconds.
     * 0 disables validation.
     */
    val maxLeafLifetimeSeconds: ULong = 7_776_000uL,

    /**
     * Whether to use ciphertext messages
     *
     * When true, uses encrypted MLSCiphertext messages (production).
     * When false, uses plaintext MLSPlaintext messages (debugging only).
     *
     * Default: true (always use encryption in production)
     */
    val useCiphertext: Boolean = true
) {
    companion object {
        /**
         * Default production configuration
         *
         * Balanced settings for typical usage:
         * - 5 past epochs (tolerates ~5 epoch transitions of delayed messages)
         * - 10 message out-of-order tolerance per epoch
         * - 2000 epoch forward distance limit
         * - Ciphertext enabled
         */
        fun default() = MLSGroupConfiguration()

        /**
         * Strict configuration for high-security scenarios
         *
         * Minimal tolerance for out-of-order messages:
         * - 1 past epoch only
         * - 2 message out-of-order tolerance
         * - 100 epoch forward distance
         * - Ciphertext enabled
         */
        fun strict() = MLSGroupConfiguration(
            maxPastEpochs = 1u,
            outOfOrderTolerance = 2u,
            maximumForwardDistance = 100u,
            useCiphertext = true
        )

        /**
         * Relaxed configuration for unreliable networks
         *
         * High tolerance for message delays and reordering:
         * - 10 past epochs
         * - 50 message out-of-order tolerance
         * - 5000 epoch forward distance
         * - Ciphertext enabled
         */
        fun relaxed() = MLSGroupConfiguration(
            maxPastEpochs = 10u,
            outOfOrderTolerance = 50u,
            maximumForwardDistance = 5000u,
            useCiphertext = true
        )

        /**
         * Debug configuration (TESTING ONLY)
         *
         * Plaintext messages for inspection:
         * - 5 past epochs
         * - 10 message out-of-order tolerance
         * - 2000 epoch forward distance
         * - Ciphertext DISABLED (plaintext messages)
         *
         * WARNING: Only use for local testing, never in production!
         */
        fun debug() = MLSGroupConfiguration(
            maxPastEpochs = 5u,
            outOfOrderTolerance = 10u,
            maximumForwardDistance = 2000u,
            useCiphertext = false
        )
    }

    /**
     * Convert to UniFFI GroupConfig for Rust interop
     */
    fun toFFI(groupName: String? = null, groupDescription: String? = null): GroupConfig {
        return GroupConfig(
            maxPastEpochs = maxPastEpochs,
            outOfOrderTolerance = outOfOrderTolerance,
            maximumForwardDistance = maximumForwardDistance,
            maxLeafLifetimeSeconds = maxLeafLifetimeSeconds,
            groupName = groupName,
            groupDescription = groupDescription
        )
    }

    /**
     * Validate configuration parameters
     *
     * @throws IllegalArgumentException if configuration is invalid
     */
    fun validate() {
        require(maxPastEpochs > 0u) { "maxPastEpochs must be greater than 0" }
        require(outOfOrderTolerance > 0u) { "outOfOrderTolerance must be greater than 0" }
        require(maximumForwardDistance > 0u) { "maximumForwardDistance must be greater than 0" }
        require(maximumForwardDistance >= maxPastEpochs) {
            "maximumForwardDistance must be >= maxPastEpochs"
        }
    }

    /**
     * Check if configuration is suitable for production
     */
    fun isProductionReady(): Boolean {
        return useCiphertext && maxPastEpochs <= 10u
    }

    override fun toString(): String {
        return "MLSGroupConfiguration(maxPastEpochs=$maxPastEpochs, " +
            "outOfOrderTolerance=$outOfOrderTolerance, " +
            "maximumForwardDistance=$maximumForwardDistance, " +
            "useCiphertext=$useCiphertext)"
    }
}
