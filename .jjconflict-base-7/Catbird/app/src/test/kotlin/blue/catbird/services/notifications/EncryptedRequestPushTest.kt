package blue.catbird.services.notifications

import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class EncryptedRequestPushTest {
    private val did = "did:plc:recipient"
    private val id = "d1b6b282-4aaf-4dc7-ab4f-6ed34cd8406d"
    private fun payload() = mapOf("type" to "mls_message_request", "protocol_version" to "2",
        "request_id" to id, "convo_id" to id, "message_id" to id, "event_id" to id,
        "recipient_account" to MessageDigest.getInstance("SHA-256").digest(did.encodeToByteArray())
            .joinToString("") { "%02x".format(it) })
    @Test fun `push is scoped to exact current recipient without exposing plaintext`() {
        val parsed = requireNotNull(EncryptedRequestPush.parse(payload()))
        assertTrue(parsed.belongsTo(did))
        assertFalse(parsed.belongsTo("did:plc:other"))
        assertFalse(parsed.belongsTo(null))
        assertNull(EncryptedRequestPush.parse(payload() + ("message_id" to "not-canonical")))
        assertNull(EncryptedRequestPush.parse(payload() + ("protocol_version" to "1")))
    }
}
