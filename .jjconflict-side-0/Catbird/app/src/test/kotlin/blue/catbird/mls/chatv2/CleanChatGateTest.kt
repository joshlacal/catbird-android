package blue.catbird.mls.chatv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanChatGateTest {

    private val deviceId = "e9a27f41-d4a6-4507-8687-b921733ec41a"

    @Test
    fun `a fresh gate is blocked, not permissive`() {
        val gate = CleanChatGate()
        assertFalse(gate.isCapable())
        assertFalse(gate.isSendAllowed())
        assertEquals(
            CleanChatCapability.Blocked(BlockReason.NOT_YET_EVALUATED),
            gate.capability(),
        )
    }

    @Test
    fun `capability must name a canonical device`() {
        val gate = CleanChatGate()
        for (bad in listOf("", "not-a-uuid", "E9A27F41-D4A6-4507-8687-B921733EC41A")) {
            assertTrue(
                "$bad must not be accepted as a device id",
                runCatching { gate.markCapable(bad) }.isFailure,
            )
        }
        assertFalse("a rejected device id must leave the gate closed", gate.isCapable())
    }

    @Test
    fun `capability is bound to the device that established it`() {
        val gate = CleanChatGate()
        gate.markCapable(deviceId)
        assertTrue(gate.isSendAllowed())
        assertEquals(CleanChatCapability.Capable(deviceId), gate.capability())
    }

    @Test
    fun `an ordinary operation failure never closes the gate`() {
        val gate = CleanChatGate()
        gate.markCapable(deviceId)
        for (name in listOf("StaleCoordinates", "BlobNotFound", "RateLimited", "NotMember")) {
            assertFalse(
                "$name is a call failure, not a capability failure",
                gate.observe(ChatProtocolError.from(name)),
            )
        }
        assertTrue("chat must survive a failed send", gate.isSendAllowed())
    }

    @Test
    fun `capability-relevant failures close the gate with their own reason`() {
        val expected = mapOf(
            "CutoverRequired" to BlockReason.SERVER_NOT_CUT_OVER,
            "DeviceRevoked" to BlockReason.DEVICE_REVOKED,
            "DeviceNotRegistered" to BlockReason.DEVICE_NOT_ENROLLED,
            "ChatDeviceNotAuthorized" to BlockReason.DEVICE_NOT_AUTHORIZED,
            "AuthenticationGenerationConflict" to BlockReason.REBIND_REQUIRED,
        )
        for ((name, reason) in expected) {
            val gate = CleanChatGate()
            gate.markCapable(deviceId)
            assertTrue("$name must close the gate", gate.observe(ChatProtocolError.from(name)))
            assertEquals(CleanChatCapability.Blocked(reason), gate.capability())
            assertFalse("$name must disable sending", gate.isSendAllowed())
        }
    }

    @Test
    fun `an unrecognized error keeps its exact name rather than being collapsed`() {
        val error = ChatProtocolError.from("SomeFutureServerError", "hi")
        assertTrue(error is ChatProtocolError.Other)
        assertEquals("SomeFutureServerError", error.errorName)
    }

    @Test
    fun `authorizeDevice opens gate when initially NOT_YET_EVALUATED`() {
        val gate = CleanChatGate()
        assertTrue(gate.authorizeDevice(deviceId))
        assertTrue(gate.isCapable())
        assertTrue(gate.isSendAllowed())
        assertEquals(CleanChatCapability.Capable(deviceId), gate.capability())
    }

    @Test
    fun `authorizeDevice opens gate when initially blocked with DEVICE_NOT_ENROLLED`() {
        val gate = CleanChatGate()
        gate.block(BlockReason.DEVICE_NOT_ENROLLED)
        assertFalse(gate.isSendAllowed())

        assertTrue(gate.authorizeDevice(deviceId))
        assertTrue(gate.isCapable())
        assertTrue(gate.isSendAllowed())
        assertEquals(CleanChatCapability.Capable(deviceId), gate.capability())
    }

    @Test
    fun `authorizeDevice fails closed when blocked with terminal reasons`() {
        for (terminal in listOf(BlockReason.DEVICE_REVOKED, BlockReason.SERVER_NOT_CUT_OVER, BlockReason.DEVICE_NOT_AUTHORIZED)) {
            val gate = CleanChatGate()
            gate.block(terminal)
            assertFalse(gate.authorizeDevice(deviceId))
            assertFalse(gate.isSendAllowed())
            assertEquals(CleanChatCapability.Blocked(terminal), gate.capability())
        }
    }

    @Test
    fun `authorizeDevice fails closed on invalid or blank device UUID`() {
        val gate = CleanChatGate()
        for (bad in listOf("", "   ", "not-a-uuid", "E9A27F41-D4A6-4507-8687-B921733EC41A")) {
            assertFalse(gate.authorizeDevice(bad))
            assertFalse(gate.isSendAllowed())
        }
    }

    @Test
    fun `authorizeDevice fails closed when already capable for a different device UUID`() {
        val gate = CleanChatGate()
        val otherDevice = "11111111-1111-4111-8111-111111111111"
        assertTrue(gate.authorizeDevice(deviceId))
        assertFalse(gate.authorizeDevice(otherDevice))
        assertEquals(CleanChatCapability.Capable(deviceId), gate.capability())
    }

    @Test
    fun `authorizeFromDeviceBinding authorizes device when observedJkt is null or blank`() {
        val gateNull = CleanChatGate()
        assertTrue(gateNull.authorizeFromDeviceBinding(deviceId, observedJkt = null))
        assertTrue(gateNull.isSendAllowed())

        val gateBlank = CleanChatGate()
        assertTrue(gateBlank.authorizeFromDeviceBinding(deviceId, observedJkt = ""))
        assertTrue(gateBlank.isSendAllowed())
    }

    @Test
    fun `block cannot overwrite or downgrade terminal blocks`() {
        val terminalReasons = listOf(
            BlockReason.DEVICE_REVOKED,
            BlockReason.SERVER_NOT_CUT_OVER,
            BlockReason.INVALID_IDENTITY,
        )
        for (terminal in terminalReasons) {
            val gate = CleanChatGate()
            gate.block(terminal)
            assertEquals(CleanChatCapability.Blocked(terminal), gate.capability())

            // Attempt to downgrade to non-terminal reason
            gate.block(BlockReason.DEVICE_NOT_ENROLLED)
            assertEquals("Terminal block $terminal must not be overwritten", CleanChatCapability.Blocked(terminal), gate.capability())

            // Attempt to authorize
            assertFalse("Terminal block $terminal must not transition to capable", gate.authorizeDevice(deviceId))
            assertFalse(gate.isSendAllowed())

            // Attempt markCapable
            gate.markCapable(deviceId)
            assertEquals("Terminal block $terminal must not transition via markCapable", CleanChatCapability.Blocked(terminal), gate.capability())
            assertFalse(gate.isSendAllowed())
        }
    }
}
