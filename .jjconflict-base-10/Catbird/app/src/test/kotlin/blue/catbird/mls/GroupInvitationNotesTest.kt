package blue.catbird.mls

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class GroupInvitationNotesTest {
    private val reference = GroupInvitationReference("did:web:chat.catbird.blue",
        "11111111-1111-4111-9111-111111111111", "22222222-2222-4222-9222-222222222222",
        "did:plc:aaaaaaaaaaaaaaaaaaaaaaaa", "33333333-3333-4333-9333-333333333333",
        "did:plc:bbbbbbbbbbbbbbbbbbbbbbbb")

    @Test fun typedNoteDisplaysLiteralTextAndOnlyCanonicalGroupNavigation() {
        val text = "<b>Welcome</b> https://example.invalid/?accept=true"
        val payload = invitationNotePayload(text, reference)
        val parsed = parseMlsPayload(payload).message as ParsedMlsMessage.PlainText
        assertEquals(text, parsed.text)
        assertEquals(reference, parsed.invitation)
        assertNull(parseMlsPayload(payload).replyTo)
    }

    @Test fun malformedReferencesKeepTextWithoutNavigationOrRawJson() {
        val root = Json.parseToJsonElement(invitationNotePayload("A saved note", reference)).jsonObject
        val bad = listOf(
            invitationReferenceJson(reference.copy(authorityDid = "did:web:evil.invalid")),
            invitationReferenceJson(reference.copy(conversationId = "https://evil.invalid")),
            JsonObject(invitationReferenceJson(reference) + ("url" to JsonPrimitive("https://evil.invalid"))),
        )
        for (data in bad) {
            val wire = JsonObject(root + ("embed" to buildJsonObject { put("type", "groupInvitation"); put("data", data) }))
            val parsed = parseMlsPayload(wire.toString()).message as ParsedMlsMessage.PlainText
            assertEquals("A saved note", parsed.text)
            assertNull(parsed.invitation)
        }
        val withControl = JsonObject(root + ("messageType" to JsonPrimitive("reaction")))
        assertNull((parseMlsPayload(withControl.toString()).message as ParsedMlsMessage.PlainText).invitation)
    }

    @Test fun noteTextLimitUsesUtf8Bytes() {
        invitationNotePayload("🙂".repeat(4096), reference)
        assertThrows(IllegalArgumentException::class.java) { invitationNotePayload("🙂".repeat(4097), reference) }
        assertThrows(IllegalArgumentException::class.java) { invitationNotePayload("  ", reference) }
    }
}
