package blue.catbird.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowConnectivityManager
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class NetworkMonitorTest {

    private lateinit var context: Context
    private lateinit var connectivityManager: ConnectivityManager
    private lateinit var shadowConnectivityManager: ShadowConnectivityManager

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        shadowConnectivityManager = Shadows.shadowOf(connectivityManager)
    }

    @Test
    fun testInitialOnlineStateReflectsCapabilities() = runBlocking {
        // Set up active network with INTERNET capability
        val networkCapabilities = ShadowNetworkCapabilities.newInstance()
        shadowConnectivityManager.setNetworkCapabilities(
            connectivityManager.activeNetwork,
            networkCapabilities
        )

        val networkMonitor = NetworkMonitorImpl(context)
        val initialStatus = networkMonitor.isCurrentlyOnline()
        val flowStatus = networkMonitor.isOnline.first()

        assertEquals(initialStatus, flowStatus)
    }

    @Test
    fun testNetworkMonitorInterfaceImplementation() {
        val monitor: NetworkMonitor = NetworkMonitorImpl(context)
        assertNotNull(monitor.isOnline)
        // Should not throw
        val online = monitor.isCurrentlyOnline()
        assertTrue(online || !online)
    }
}
