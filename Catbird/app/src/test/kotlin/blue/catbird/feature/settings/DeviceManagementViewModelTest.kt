package blue.catbird.feature.settings

import blue.catbird.mls.PendingLabyrinthRecoveryNotice
import kotlinx.coroutines.CompletableDeferred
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
        assertEquals("We couldn't remove this device right now. Please try again.", state.error)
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

    @Test
    fun `approveDevice transitions pending peer device to active and blocks self-approval`() = runTest {
        val gateway = FakeDeviceManagementGateway(
            devices = listOf(
                DeviceManagementDevice(
                    deviceId = "self-device",
                    deviceName = "Pixel 9 Pro",
                    mlsDid = "did:plc:alice#self-device",
                    registeredAt = "2026-11-10T12:00:00.000Z",
                    isCurrentDevice = true,
                    status = blue.catbird.mls.OwnDeviceLifecycleState.PENDING_APPROVAL,
                ),
                DeviceManagementDevice(
                    deviceId = "pending-laptop",
                    deviceName = "New Laptop",
                    mlsDid = "did:plc:alice#pending-laptop",
                    registeredAt = "2026-11-14T12:00:00.000Z",
                    isCurrentDevice = false,
                    status = blue.catbird.mls.OwnDeviceLifecycleState.PENDING_APPROVAL,
                ),
            ),
        )
        val viewModel = DeviceManagementViewModel(gateway)
        viewModel.refresh()
        advanceUntilIdle()

        val initial = viewModel.uiState.value.devices.associateBy { it.deviceId }
        assertFalse("Current device must never expose canApprove", initial.getValue("self-device").canApprove)
        assertTrue("Pending peer device must expose canApprove", initial.getValue("pending-laptop").canApprove)

        // Self-approval attempt is blocked client-side without invoking gateway
        viewModel.approveDevice("self-device")
        advanceUntilIdle()
        assertTrue(gateway.approvedDeviceIds.isEmpty())

        // Approving pending peer device invokes gateway and updates status to ACTIVE
        viewModel.approveDevice("pending-laptop")
        advanceUntilIdle()
        assertEquals(listOf("pending-laptop"), gateway.approvedDeviceIds)
        val approved = viewModel.uiState.value.devices.first { it.deviceId == "pending-laptop" }
        assertEquals(blue.catbird.mls.OwnDeviceLifecycleState.ACTIVE, approved.status)
        assertFalse(approved.canApprove)
        assertNull(viewModel.uiState.value.approvingDeviceId)
    }

    @Test
    fun `orphaned native recovery attention requires durable regeneration before acknowledgement`() = runTest {
        val orphaned = PendingLabyrinthRecoveryNotice(
            accountDid = "did:plc:alice",
            replacementRecoveryCode = null,
            rekeyedPasskeyCount = 1,
            recoveryNeedsAttention = true,
            replacementRecoveryCodeDurablyStored = false,
        )
        val repaired = orphaned.copy(
            replacementRecoveryCode = "FRESH-RECOVERY-CODE",
            replacementRecoveryCodeDurablyStored = true,
            generation = 2uL,
        )
        val gateway = FakeDeviceManagementGateway(
            devices = emptyList(),
            initialRecoveryNotice = orphaned,
            generateResult = Result.success(repaired),
        )
        val viewModel = DeviceManagementViewModel(gateway)

        viewModel.acknowledgeRecoveryNotice(orphaned)
        advanceUntilIdle()
        assertEquals(0, gateway.acknowledgementCount)
        assertTrue(viewModel.uiState.value.error.orEmpty().contains("Generate"))

        viewModel.generateReplacementRecoveryCode()
        advanceUntilIdle()
        assertEquals(repaired, viewModel.uiState.value.pendingRecoveryNotice)

        viewModel.acknowledgeRecoveryNotice(repaired)
        advanceUntilIdle()
        assertEquals(1, gateway.acknowledgementCount)
        assertNull(viewModel.uiState.value.pendingRecoveryNotice)
    }

    @Test
    fun `removeRecoveryMethod retires target method ID from ui state`() = runTest {
        val oldHex = "0102030405060708090a0b0c0d0e0f10"
        val newHex = "f1f2f3f4f5f6f7f8f9fafbfcfdfeff00"
        val gateway = FakeDeviceManagementGateway(
            devices = emptyList(),
            recoveryMethods = listOf(
                DeviceManagementRecoveryMethod(vdeviceIdHex = oldHex, mechanism = "code", createdAtMs = 100L),
                DeviceManagementRecoveryMethod(vdeviceIdHex = newHex, mechanism = "code", createdAtMs = 200L),
            ),
        )
        val viewModel = DeviceManagementViewModel(gateway)
        viewModel.refreshRecoveryMethods()
        advanceUntilIdle()
        assertEquals(listOf(oldHex, newHex), viewModel.uiState.value.recoveryMethods.map { it.vdeviceIdHex })

        viewModel.removeRecoveryMethod(oldHex.uppercase())
        advanceUntilIdle()
        assertEquals(listOf(oldHex), gateway.removedRecoveryMethodIds)
        assertEquals(listOf(newHex), viewModel.uiState.value.recoveryMethods.map { it.vdeviceIdHex })
        assertNull(viewModel.uiState.value.removingRecoveryMethodId)
    }

    private class FakeDeviceManagementGateway(
        private val devices: List<DeviceManagementDevice>,
        private val recoveryMethods: List<DeviceManagementRecoveryMethod> = emptyList(),
        private val removeResult: Result<Unit> = Result.success(Unit),
        private val approveResult: Result<Unit> = Result.success(Unit),
        initialRecoveryNotice: PendingLabyrinthRecoveryNotice? = null,
        private val generateResult: Result<PendingLabyrinthRecoveryNotice> =
            Result.failure(UnsupportedOperationException("Recovery generation not configured")),
    ) : DeviceManagementGateway {
        val removedDeviceIds = mutableListOf<String>()
        val removedRecoveryMethodIds = mutableListOf<String>()
        val approvedDeviceIds = mutableListOf<String>()
        var acknowledgementCount = 0
            private set
        override val recoveryNoticeFlow = kotlinx.coroutines.flow.MutableStateFlow(initialRecoveryNotice)
        override suspend fun listDevices(): Result<List<DeviceManagementDevice>> =
            Result.success(
                devices
                    .filterNot { it.deviceId in removedDeviceIds }
                    .map { dev ->
                        if (dev.deviceId in approvedDeviceIds) {
                            dev.copy(
                                status = blue.catbird.mls.OwnDeviceLifecycleState.ACTIVE,
                                canApprove = false,
                            )
                        } else {
                            dev
                        }
                    },
            )

        override suspend fun approveDevice(deviceId: String): Result<Unit> {
            return approveResult.onSuccess {
                approvedDeviceIds += deviceId
            }
        }

        override suspend fun removeDevice(
            deviceId: String,
        ): Result<blue.catbird.mls.PendingLabyrinthRecoveryNotice?> =
            removeResult.map {
                removedDeviceIds += deviceId
                null
            }

        override suspend fun listRecoveryMethods(): Result<List<DeviceManagementRecoveryMethod>> =
            Result.success(recoveryMethods.filterNot { it.vdeviceIdHex in removedRecoveryMethodIds })

        override suspend fun removeRecoveryMethod(
            vdeviceIdHex: String,
        ): Result<blue.catbird.mls.PendingLabyrinthRecoveryNotice?> =
            removeResult.map {
                removedRecoveryMethodIds += vdeviceIdHex
                recoveryNoticeFlow.value
            }

        override suspend fun generateReplacementRecoveryCode(): Result<PendingLabyrinthRecoveryNotice> =
            generateResult.onSuccess { recoveryNoticeFlow.value = it }

        override suspend fun acknowledgeRecoveryNotice(expected: PendingLabyrinthRecoveryNotice): Result<Unit> {
            acknowledgementCount++
            recoveryNoticeFlow.value = null
            return Result.success(Unit)
        }
    }

    @Test
    fun `waiting for recovery never blocks device inventory and retries recover from failures`() =
        runTest {
            val device = DeviceManagementDevice("phone", "Phone", "did:plc:alice#phone", null)
            val method = DeviceManagementRecoveryMethod("ff", "code", 1L)
            val release = CompletableDeferred<Unit>()
            var attempts = 0
            val gateway =
                object : DeviceManagementGateway by FakeDeviceManagementGateway(listOf(device)) {
                    override suspend fun listRecoveryMethods(): Result<List<DeviceManagementRecoveryMethod>> {
                        attempts++
                        release.await()
                        return if (attempts == 1) Result.failure(IllegalStateException("offline")) else Result.success(listOf(method))
                    }
                }
            val viewModel = DeviceManagementViewModel(gateway)

            viewModel.refreshRecoveryMethods()
            viewModel.refreshRecoveryMethods()
            viewModel.refresh()
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.isLoadingRecoveryMethods)
            assertFalse(viewModel.uiState.value.isLoading)
            assertEquals(listOf(device), viewModel.uiState.value.devices)
            assertEquals(1, attempts)

            release.complete(Unit)
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.recoveryMethodsFailed)
            assertFalse(viewModel.uiState.value.isLoadingRecoveryMethods)
            viewModel.refreshRecoveryMethods()
            advanceUntilIdle()
            assertEquals(2, attempts)
            assertFalse(viewModel.uiState.value.recoveryMethodsFailed)
            assertEquals(listOf(method), viewModel.uiState.value.recoveryMethods)
        }

    @Test
    fun `a slow account cannot restore devices or methods after switching accounts`() =
        runTest {
            val revision = kotlinx.coroutines.flow.MutableStateFlow(1L)
            val slow = CompletableDeferred<Unit>()
            val alice = DeviceManagementDevice("old", "Phone", "did:plc:alice#old", null)
            val bob = DeviceManagementDevice("new", "Tablet", "did:plc:bob#new", null)
            val oldMethod = DeviceManagementRecoveryMethod("aa", "code", 1L)
            val newMethod = DeviceManagementRecoveryMethod("bb", "code", 2L)
            var hold = false
            val gateway =
                object : DeviceManagementGateway by FakeDeviceManagementGateway(emptyList()) {
                    override val deviceSessionRevision = revision

                    override suspend fun listDevices(): Result<List<DeviceManagementDevice>> {
                        val device = if (revision.value == 1L) alice else bob
                        if (hold) slow.await()
                        return Result.success(listOf(device))
                    }

                    override suspend fun listRecoveryMethods(): Result<List<DeviceManagementRecoveryMethod>> {
                        val method = if (revision.value == 1L) oldMethod else newMethod
                        if (hold) slow.await()
                        return Result.success(listOf(method))
                    }
                }
            val model = DeviceManagementViewModel(gateway)

            fun refresh() {
                model.refresh()
                model.refreshRecoveryMethods()
            }
            refresh()
            advanceUntilIdle()
            val first = model.uiState.value
            assertEquals(listOf(alice), first.devices)
            assertEquals(listOf(oldMethod), first.recoveryMethods)
            hold = true
            refresh()
            advanceUntilIdle()
            revision.value++
            advanceUntilIdle()
            assertEquals(DeviceManagementUiState(), model.uiState.value)
            hold = false
            refresh()
            advanceUntilIdle()
            slow.complete(Unit)
            advanceUntilIdle()
            val last = model.uiState.value
            assertEquals(listOf(bob), last.devices)
            assertEquals(listOf(newMethod), last.recoveryMethods)
        }

    @Test
    fun `a cancelled recovery refresh drops old rows and permits retry`() =
        runTest {
            val method = DeviceManagementRecoveryMethod("aa", "code", 1L)
            var cancel = false
            val gateway =
                object : DeviceManagementGateway by FakeDeviceManagementGateway(emptyList()) {
                    override suspend fun listRecoveryMethods(): Result<List<DeviceManagementRecoveryMethod>> {
                        if (cancel) throw kotlinx.coroutines.CancellationException()
                        return Result.success(listOf(method))
                    }
                }
            val model = DeviceManagementViewModel(gateway)
            model.refreshRecoveryMethods()
            advanceUntilIdle()
            cancel = true
            model.refreshRecoveryMethods()
            advanceUntilIdle()
            assertEquals(DeviceManagementUiState(), model.uiState.value)
            cancel = false
            model.refreshRecoveryMethods()
            advanceUntilIdle()
            val recovered = model.uiState.value
            assertEquals(listOf(method), recovered.recoveryMethods)
        }
}
