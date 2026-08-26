package blue.catbird.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android [ConnectivityManager.NetworkCallback] implementation of [NetworkMonitor].
 * Emits network availability changes reactively and tracks validated internet capabilities.
 */
@Singleton
class NetworkMonitorImpl @Inject constructor(
    @ApplicationContext private val context: Context
) : NetworkMonitor {

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _isOnline = MutableStateFlow(isCurrentlyOnline())
    override val isOnline: Flow<Boolean> = _isOnline.asStateFlow()

    private val activeValidNetworks = HashSet<Network>()
    private val lock = Any()

    init {
        registerNetworkCallback()
    }

    private fun registerNetworkCallback() {
        val cm = connectivityManager ?: return
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()

            cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    Timber.d("Network available: $network")
                    synchronized(lock) {
                        activeValidNetworks.add(network)
                        _isOnline.value = true
                    }
                }

                override fun onLost(network: Network) {
                    Timber.d("Network lost: $network")
                    synchronized(lock) {
                        activeValidNetworks.remove(network)
                        _isOnline.value = activeValidNetworks.isNotEmpty() || isCurrentlyOnline()
                    }
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    capabilities: NetworkCapabilities
                ) {
                    val isNotSuspended = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)
                    } else {
                        true
                    }
                    val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                            (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) || isNotSuspended)
                    synchronized(lock) {
                        if (hasInternet) {
                            activeValidNetworks.add(network)
                            _isOnline.value = true
                        } else {
                            activeValidNetworks.remove(network)
                            _isOnline.value = activeValidNetworks.isNotEmpty() || isCurrentlyOnline()
                        }
                    }
                }
            })
        } catch (e: Exception) {
            Timber.e(e, "Failed to register network callback")
        }
    }

    override fun isCurrentlyOnline(): Boolean {
        val cm = connectivityManager ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
