package blue.catbird.mls

import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.feature.chat.ChatMessageItem
import blue.catbird.feature.chat.toChatItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Everything read from the message store names its sender, whatever type the payload claims. */
class MLSSystemMessagesTest {
    private val self = "did:plc:self"
    private val peer = "did:plc:maya"

    private fun shown(
        payloadJson: String,
        sender: String = peer,
    ): ChatMessageItem =
        MessageEntity
            .fromSdkRow(
                MessageRow(
                    messageId = "m-1",
                    conversationId = "convo",
                    groupId = byteArrayOf(1),
                    epoch = 1,
                    seq = 1,
                    senderDid = sender,
                    senderDeviceId = "device",
                    plaintextJson = payloadJson,
                    createdAtMs = 1000,
                    isOwn = sender == self,
                ),
                self,
            ).toChatItem(self, mapOf(peer to "Maya"))

    @Test
    fun systemTypedTextAndNoticeKeysAreTheSendersOwnMessage() {
        val texts =
            listOf(
                "See you at six",
                "security.unexpected_own_leaf",
                "security.peer_device_added",
                "security.peer_identity_key_changed",
                "security.witness_anomaly",
                "history_boundary.new_member",
                "history_boundary.device_rejoined",
            )
        for (text in texts) {
            for (payload in listOf("""{"version":1,"messageType":"system","text":"$text"}""", text)) {
                val item = shown(payload)
                assertFalse(payload, item.isSystem)
                assertEquals(ParsedMlsMessage.PlainText(text), item.parsedMessage)
                assertEquals("Maya", item.senderName)
            }
        }
    }

    @Test
    fun historyBackupChangeNamesWhoMadeItInFixedWording() {
        fun change(enabled: Boolean) =
            """{"version":1,"messageType":"system","text":"ignored",""" +
                """"historyBackupChange":$enabled,"backupPolicy":1,"noBackup":true}"""

        val off = shown(change(false))
        assertTrue(off.isSystem)
        assertEquals("Maya: History backup turned off", off.text)
        assertEquals("You: History backup turned on", shown(change(true), sender = self).text)
    }

    @Test
    fun incompleteBackupChangeIsAnOrdinaryMessage() {
        val item = shown("""{"version":1,"messageType":"system","text":"hi","historyBackupChange":false}""")
        assertFalse(item.isSystem)
        assertEquals(ParsedMlsMessage.PlainText("hi"), item.parsedMessage)
    }

    @Test
    fun gapRowsNameTheSenderOfTheMissingMessage() {
        assertEquals(
            "Maya: This message couldn't be decrypted on this device",
            shown("""{"version":1,"messageType":"system","text":"message.undecryptable"}""").text,
        )
        assertEquals(
            "Maya: This message is no longer available",
            shown("""{"version":1,"messageType":"system","text":"message.unavailable"}""").text,
        )
    }

    @Test
    fun senderWithoutAKnownNameIsStillNamed() {
        val item =
            shown("""{"version":1,"messageType":"system","text":"message.unavailable"}""", sender = "did:plc:unknownpeer1")
        assertEquals("unknownpeer1: This message is no longer available", item.text)
    }
}
