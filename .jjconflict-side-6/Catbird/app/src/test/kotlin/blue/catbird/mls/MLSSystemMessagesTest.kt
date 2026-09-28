package blue.catbird.mls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MLSSystemMessagesTest {
    @Test
    fun historyBoundaryDeviceRejoinedUsesIosDisplayText() {
        assertEquals(
            "Messages before this point aren't available on this device",
            mlsSystemMessageDisplayText("history_boundary.device_rejoined", "history_boundary.device_rejoined"),
        )
    }

    @Test
    fun historyBoundaryNewMemberUsesIosDisplayText() {
        assertEquals(
            "You joined this conversation",
            mlsSystemMessageDisplayText("history_boundary.new_member", "history_boundary.new_member"),
        )
    }

    @Test
    fun systemKeyCanBeReadFromPayloadJson() {
        val payloadJson = """{"version":1,"messageType":"system","text":"history_boundary.device_rejoined"}"""

        assertEquals("history_boundary.device_rejoined", mlsSystemMessageKeyFromPayloadJson(payloadJson))
    }

    @Test
    fun nonSystemPayloadJsonDoesNotBecomeSystemMessage() {
        val payloadJson = """{"version":1,"messageType":"text","text":"history_boundary.device_rejoined"}"""

        assertNull(mlsSystemMessageKeyFromPayloadJson(payloadJson))
    }
}
