package blue.catbird.feature.settings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DeviceManagementViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `refresh loads devices from gateway`() = runTest {
        val gateway = FakeDeviceManagementGateway(
            devices = listOf(
                DeviceManagementDevice(
                    deviceId = "device-1",
                    deviceName = "Phone",
                    mlsDid = "did:plc:alice#device-1",
                    registeredAt = "2026-06-14T20:00:00Z",
                ),
            ),
        )
        val viewModel = DeviceManagementViewModel(gateway)

        viewModel.refresh()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertNull(state.error)
        assertEquals(listOf("device-1"), state.devices.map { it.deviceId })
    }

    @Test
    fun `remove device calls gateway and removes it from state`() = runTest {
        val gateway = FakeDeviceManagementGateway(
            devices = listOf(
                DeviceManagementDevice(
                    deviceId = "device-1",
                    deviceName = "Phone",
                    mlsDid = "did:plc:alice#device-1",
                    registeredAt = null,
                ),
                DeviceManagementDevice(
                    deviceId = "device-2",
                    deviceName = "Tablet",
                    mlsDid = "did:plc:alice#device-2",
                    registeredAt = null,
                ),
            ),
        )
        val viewModel = DeviceManagementViewModel(gateway)
        viewModel.refresh()
        advanceUntilIdle()

        viewModel.removeDevice("device-1")
        advanceUntilIdle()

        assertEquals(listOf("device-1"), gateway.removedDeviceIds)
        assertEquals(listOf("device-2"), viewModel.uiState.value.devices.map { it.deviceId })
    }

    @Test
    fun `remove failure keeps device and surfaces error`() = runTest {
        val gateway = FakeDeviceManagementGateway(
            devices = listOf(
                DeviceManagementDevice(
                    deviceId = "device-1",
                    deviceName = "Phone",
                    mlsDid = "did:plc:alice#device-1",
                    registeredAt = null,
                ),
            ),
            removeResult = Result.failure(IllegalStateException("server rejected removal")),
        )
        val viewModel = DeviceManagementViewModel(gateway)
        viewModel.refresh()
        advanceUntilIdle()

        viewModel.removeDevice("device-1")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.devices.any { it.deviceId == "device-1" })
        assertEquals("server rejected removal", state.error)
    }

    @Test
    fun `removeDevice blocks self-removal on current device without calling gateway`() = runTest {
        val gateway = FakeDeviceManagementGateway(
            devices = listOf(
                DeviceManagementDevice(
                    deviceId = "self-device",
                    deviceName = "Pixel 9 Pro",
                    mlsDid = "did:plc:alice#self-device",
                    registeredAt = "2026-11-10T12:00:00.123Z",
                    isCurrentDevice = true,
                ),
            ),
        )
        val viewModel = DeviceManagementViewModel(gateway)
        viewModel.refresh()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.devices.single().canRevoke)
        viewModel.removeDevice("self-device")
        advanceUntilIdle()

        assertTrue("Gateway must never be invoked for current device", gateway.removedDeviceIds.isEmpty())
        assertTrue(viewModel.uiState.value.devices.any { it.deviceId == "self-device" })
        assertTrue(viewModel.uiState.value.error.orEmpty().contains("Sign out"))
    }

    private class FakeDeviceManagementGateway(
        private val devices: List<DeviceManagementDevice>,
        private val removeResult: Result<Unit> = Result.success(Unit),
    ) : DeviceManagementGateway {
        val removedDeviceIds = mutableListOf<String>()

        override suspend fun listDevices(): Result<List<DeviceManagementDevice>> =
            Result.success(devices.filterNot { it.deviceId in removedDeviceIds })

        override suspend fun removeDevice(deviceId: String): Result<Unit> {
            return removeResult.onSuccess {
                removedDeviceIds += deviceId
            }
        }
    }
}
