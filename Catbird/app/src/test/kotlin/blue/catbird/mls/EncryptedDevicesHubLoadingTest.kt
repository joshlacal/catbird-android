package blue.catbird.mls

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.SessionManager
import blue.catbird.feature.settings.DeviceManagementScreen
import blue.catbird.feature.settings.DeviceManagementViewModel
import blue.catbird.feature.settings.MlsDeviceManagementGateway
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class EncryptedDevicesHubLoadingTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createActiveManager(client: CatbirdMlsClient): MlsSdkManager {
        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("screen-files"),
                databasesDir = tempFolder.newFolder("screen-dbs"),
                keyStore = AndroidKeyStoreBridge.inMemoryForTesting(KeyGenerator.getInstance("AES").generateKey()),
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { null }),
                mlsOptInProvider = { true },
            )
        val status = manager.labyrinthStatusFlow.value.copy(activeDeviceIds = listOf("550e8400-e29b-41d4-a716-446655440000"))
        every { client.labyrinthStatus() } returns status
        manager.setActiveClientForTesting(client, "did:plc:alice123", eligible = true)
        return manager
    }

    @Test
    fun `device hub shares one inventory and only reads the visible tab`() {
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        val manager = createActiveManager(client)
        val session = mockk<SessionManager>()
        every { session.getSession() } returns null
        every { client.listDevices() } returns emptyList()
        every { client.listPasskeyBundlesForRpId(any()) } returns emptyList()
        every { client.listPendingOtcSessions() } returns emptyList()
        every { client.listRecoveryMethods() } returns emptyList()
        val io = Dispatchers.Main.immediate
        val devices = DeviceManagementViewModel(MlsDeviceManagementGateway(manager, session, io))
        val labyrinth = LabyrinthViewModel(manager, mockk<AuthRepository>(relaxed = true), io)

        composeTestRule.setContent {
            MaterialTheme {
                DeviceManagementScreen(onBack = {}, viewModel = devices, labyrinthViewModel = labyrinth)
            }
        }
        composeTestRule.waitForIdle()
        val state = devices.uiState.value
        val device = state.devices.single()
        val shared = labyrinth.ownDevices.value
        assertEquals(device.deviceId, shared.single().deviceId)
        composeTestRule
            .onNodeWithTag("device_row_${device.deviceId}")
            .performScrollTo()
            .assertIsDisplayed()
        verify(exactly = 1) { client.listDevices() }
        verify(exactly = 1) { client.labyrinthStatus() }
        verify(exactly = 0) { client.listRecoveryMethods() }
        verify(exactly = 0) { client.listPasskeyBundlesForRpId(any()) }
        verify(exactly = 0) { client.listPendingOtcSessions() }

        composeTestRule.onNodeWithTag("hub_tab_pair").performClick()
        composeTestRule.waitForIdle()
        verify(exactly = 1) { client.listPendingOtcSessions() }
        verify(exactly = 0) { client.listRecoveryMethods() }
        verify(exactly = 0) { client.listPasskeyBundlesForRpId(any()) }

        composeTestRule.onNodeWithTag("hub_tab_recovery").performClick()
        composeTestRule.waitForIdle()
        verify(exactly = 1) { client.listPasskeyBundlesForRpId(LabyrinthPasskeyManager.RP_ID) }
        verify(exactly = 1) { client.listRecoveryMethods() }
        verify(exactly = 1) { client.listDevices() }

        composeTestRule.onNodeWithTag("hub_tab_devices").performClick()
        composeTestRule.onNodeWithContentDescription("Refresh devices and backup").performClick()
        composeTestRule.waitForIdle()
        verify(exactly = 2) { client.listDevices() }
        verify(exactly = 2) { client.labyrinthStatus() }
        verify(exactly = 1) { client.listPasskeyBundlesForRpId(any()) }
        verify(exactly = 1) { client.listPendingOtcSessions() }
        verify(exactly = 1) { client.listRecoveryMethods() }
    }

    @Test
    fun `recovery read from a replaced client cannot populate the hub`() {
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        val manager = createActiveManager(client)
        val nextClient = mockk<CatbirdMlsClient>(relaxed = true)
        every { client.listRecoveryMethods() } answers {
            manager.setActiveClientForTesting(nextClient, "did:plc:bob")
            emptyList()
        }
        val devices = DeviceManagementViewModel(MlsDeviceManagementGateway(manager, mockk<SessionManager>(), Dispatchers.Main.immediate))
        composeTestRule.runOnUiThread { devices.refreshRecoveryMethods() }
        val state = devices.uiState.value
        assertFalse(state.isLoadingRecoveryMethods)
        assertFalse(state.recoveryMethodsFailed)
        assertTrue(state.recoveryMethods.isEmpty())
    }

    @Test
    fun `opening Recovery directly fetches recovery methods but skips pairing sessions`() {
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        val manager = createActiveManager(client)
        val io = Dispatchers.Main.immediate
        val gateway = MlsDeviceManagementGateway(manager, mockk<SessionManager>(relaxed = true), io)
        val devices = DeviceManagementViewModel(gateway)
        val labyrinth = LabyrinthViewModel(manager, mockk<AuthRepository>(relaxed = true), io)
        composeTestRule.setContent {
            MaterialTheme {
                LabyrinthBackupScreen(onBack = {}, viewModel = labyrinth, deviceViewModel = devices)
            }
        }
        composeTestRule.waitForIdle()
        verify(exactly = 1) { client.listDevices() }
        verify(exactly = 1) { client.listRecoveryMethods() }
        verify(exactly = 1) { client.listPasskeyBundlesForRpId(LabyrinthPasskeyManager.RP_ID) }
        verify(exactly = 0) { client.listPendingOtcSessions() }
    }
}
