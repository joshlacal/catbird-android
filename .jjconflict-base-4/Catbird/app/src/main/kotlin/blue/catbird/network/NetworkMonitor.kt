package blue.catbird.network

import kotlinx.coroutines.flow.Flow

/**
 * Monitors device network connectivity state.
 */
interface NetworkMonitor {
    /**
     * Flow emitting true when the device has active internet connectivity,
     * false otherwise.
     */
    val isOnline: Flow<Boolean>

    /**
     * Synchronously checks if the device currently has active internet connectivity.
     */
    fun isCurrentlyOnline(): Boolean
}
