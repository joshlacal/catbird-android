package blue.catbird.mls

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlinx.serialization.json.Json
import java.security.MessageDigest

class MLSImagePayloadTest {

    @Test
    fun testPayloadJsonSerialization() {
        val jsonString = """{"version":1,"messageType":"text","text":"hello image","embed":{"type":"image","data":{"blob_id":"8902d2aa-873b-4860-93a8-43d99fae5e6e","key":"c29tZS1rZXktYmFzZTY0","iv":"c29tZS1pdi1iYXNlNjQ=","sha256":"4392a9","content_type":"image/jpeg","size":12345,"width":100,"height":200,"alt_text":"Alt text description","blurhash":"some_blurhash"}}}"""
        
        val parsed = Json.decodeFromString<MLSMessagePayload>(jsonString)
        assertEquals(1, parsed.version)
        assertEquals("text", parsed.messageType)
        assertEquals("hello image", parsed.text)
        val embed = parsed.embed!!
        assertEquals("image", embed.type)
        assertEquals("8902d2aa-873b-4860-93a8-43d99fae5e6e", embed.data.blobId)
        assertEquals("c29tZS1rZXktYmFzZTY0", embed.data.key)
        assertEquals("c29tZS1pdi1iYXNlNjQ=", embed.data.iv)
        assertEquals("4392a9", embed.data.sha256)
        assertEquals("image/jpeg", embed.data.contentType)
        assertEquals(12345, embed.data.size)
        assertEquals(100, embed.data.width)
        assertEquals(200, embed.data.height)
        assertEquals("Alt text description", embed.data.altText)
        assertEquals("some_blurhash", embed.data.blurhash)

        // Serialize back and verify keys are serialized with snake_case names
        val serialized = Json.encodeToString(MLSMessagePayload.serializer(), parsed)
        assertTrue(serialized.contains("\"blob_id\":"))
        assertTrue(serialized.contains("\"content_type\":"))
        assertTrue(serialized.contains("\"alt_text\":"))
    }

    @Test
    fun testRoundTripEncryptDecrypt() {
        val plaintext = "Hello secure MLS world!".toByteArray(Charsets.UTF_8)
        val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(plaintext)

        val digest = MessageDigest.getInstance("SHA-256")
        val sha256Hex = MLSBlobCrypto.bytesToHex(digest.digest(ciphertext))

        // Valid decrypt
        val recovered = MLSBlobCrypto.decrypt(ciphertext, key, iv, sha256Hex)
        assertArrayEquals(plaintext, recovered)

        // Tampered ciphertext should fail SHA-256 verification (throws IllegalArgumentException)
        val tamperedCiphertext = ciphertext.clone()
        tamperedCiphertext[0] = (tamperedCiphertext[0] + 1).toByte()

        try {
            MLSBlobCrypto.decrypt(tamperedCiphertext, key, iv, sha256Hex)
            fail("Should have thrown exception on SHA-256 mismatch")
        } catch (e: IllegalArgumentException) {
            // expected!
        }

        // Correct hash but tampered ciphertext (fails AEAD integrity verification)
        val correctHashForTampered = MLSBlobCrypto.bytesToHex(digest.digest(tamperedCiphertext))
        try {
            MLSBlobCrypto.decrypt(tamperedCiphertext, key, iv, correctHashForTampered)
            fail("Should have thrown exception on tag verification failure")
        } catch (e: Exception) {
            // expected
        }
    }

    @Test
    fun testReplyToSerializationRoundTrip() {
        // Reply present: exact wire shape "replyTo":{"messageId":"..."}
        val payload = MLSMessagePayload(
            version = 1,
            messageType = "text",
            text = "agreed",
            replyTo = MLSReplyRef(messageId = "9f14c0a1-parent"),
        )
        val serialized = Json.encodeToString(MLSMessagePayload.serializer(), payload)
        assertTrue(
            "expected exact replyTo shape, got: $serialized",
            serialized.contains("\"replyTo\":{\"messageId\":\"9f14c0a1-parent\"}"),
        )

        val roundTripped = Json.decodeFromString<MLSMessagePayload>(serialized)
        assertEquals("agreed", roundTripped.text)
        assertEquals("9f14c0a1-parent", roundTripped.replyTo?.messageId)
    }

    @Test
    fun testReplyToAbsentIsNull() {
        // A plain message must not emit replyTo and must decode to null.
        val payload = MLSMessagePayload(version = 1, messageType = "text", text = "hello")
        val serialized = Json.encodeToString(MLSMessagePayload.serializer(), payload)
        assertTrue("plain send must not carry replyTo", !serialized.contains("replyTo"))

        val parsedAbsent = parseMlsPayload("""{"version":1,"messageType":"text","text":"hi"}""")
        assertTrue(parsedAbsent.message is ParsedMlsMessage.PlainText)
        assertEquals(null, parsedAbsent.replyTo)
    }

    @Test
    fun testParseMlsPayloadCarriesReplyTo() {
        // Reply present -> parsed replyTo populated.
        val replyJson =
            """{"version":1,"messageType":"text","text":"agreed","replyTo":{"messageId":"parent-42"}}"""
        val parsed = parseMlsPayload(replyJson)
        assertTrue(parsed.message is ParsedMlsMessage.PlainText)
        assertEquals("agreed", (parsed.message as ParsedMlsMessage.PlainText).text)
        assertEquals("parent-42", parsed.replyTo?.messageId)

        // Reply + image embed -> both survive.
        val replyImageJson = """{"version":1,"messageType":"text","text":"pic","embed":{"type":"image","data":{"blob_id":"b1","key":"k","iv":"iv","sha256":"s","content_type":"image/jpeg","size":1,"width":1,"height":1}},"replyTo":{"messageId":"parent-99"}}"""
        val parsedImage = parseMlsPayload(replyImageJson)
        assertTrue(parsedImage.message is ParsedMlsMessage.ImageMessage)
        assertEquals("parent-99", parsedImage.replyTo?.messageId)

        // Non-JSON -> plain, null replyTo, no throw.
        val parsedPlain = parseMlsPayload("just text")
        assertTrue(parsedPlain.message is ParsedMlsMessage.PlainText)
        assertEquals(null, parsedPlain.replyTo)

        // Malformed replyTo (missing messageId) must decode tolerantly to a
        // plain message rather than throwing.
        val malformed = parseMlsPayload("""{"version":1,"messageType":"text","text":"t","replyTo":{}}""")
        assertTrue(malformed.message is ParsedMlsMessage.PlainText)
        assertEquals(null, malformed.replyTo)
    }

    @Test
    fun testParseImageEmbed() {
        // 1. Valid image payload -> ImageMessage
        val imagePayloadJson = """{"version":1,"messageType":"text","text":"caption here","embed":{"type":"image","data":{"blob_id":"123","key":"key","iv":"iv","sha256":"sha","content_type":"image/jpeg","size":100,"width":10,"height":20,"alt_text":"alt","blurhash":null}}}"""
        val result1 = parseImageEmbed(imagePayloadJson)
        assertTrue(result1 is ParsedMlsMessage.ImageMessage)
        val imageMsg = result1 as ParsedMlsMessage.ImageMessage
        assertEquals("caption here", imageMsg.caption)
        assertEquals("123", imageMsg.embed.blobId)

        // 2. Plain text -> PlainText
        val result2 = parseImageEmbed("Hello there!")
        assertTrue(result2 is ParsedMlsMessage.PlainText)
        assertEquals("Hello there!", (result2 as ParsedMlsMessage.PlainText).text)

        // 3. JSON without embed -> PlainText with the payload's text field
        val jsonNoEmbed = """{"version":1,"messageType":"text","text":"Only text here"}"""
        val result3 = parseImageEmbed(jsonNoEmbed)
        assertTrue(result3 is ParsedMlsMessage.PlainText)
        assertEquals("Only text here", (result3 as ParsedMlsMessage.PlainText).text)

        // 4. Invalid JSON resembling JSON -> PlainText with raw input
        val result4 = parseImageEmbed("{\"version\":1, text:")
        assertTrue(result4 is ParsedMlsMessage.PlainText)
        assertEquals("{\"version\":1, text:", (result4 as ParsedMlsMessage.PlainText).text)
    }

    @Test
    fun testPostAttachmentKeepsCaptionAndReplyToWithoutShowingJson() {
        val parsed =
            parseMlsPayload(
                """{"version":1,"messageType":"text","text":"look at this",""" +
                    """"embed":{"type":"post","data":{"uri":"at://did:plc:a/app.bsky.feed.post/3k",""" +
                    """"author_did":"did:plc:a"}},"replyTo":{"messageId":"m1"}}""",
            )

        assertEquals("m1", parsed.replyTo?.messageId)
        assertTrue(!parsed.message.toString().contains("\"embed\""))
    }

    @Test
    fun testPostAttachmentIsUnsupported() {
        assertUnsupportedAttachment(
            "post",
            """{"uri":"at://did:plc:a/app.bsky.feed.post/3k","cid":"bafy","author_did":"did:plc:a","author_handle":"a.test"}""",
        )
    }

    @Test
    fun testLinkAttachmentIsUnsupported() {
        assertUnsupportedAttachment(
            "link",
            """{"url":"https://example.com","title":"Example","thumbnail_url":"https://example.com/t.jpg","domain":"example.com"}""",
        )
    }

    @Test
    fun testGifAttachmentIsUnsupported() {
        assertUnsupportedAttachment(
            "gif",
            """{"tenor_url":"https://tenor.example/g","mp4_url":"https://tenor.example/g.mp4","width":200,"height":100}""",
        )
    }

    @Test
    fun testAudioAttachmentIsUnsupported() {
        assertUnsupportedAttachment(
            "audio",
            """{"blob_id":"b","key":"aw==","iv":"aXY=","sha256":"h","content_type":"audio/mp4",""" +
                """"size":10,"duration_ms":1000,"waveform":[0.1,0.5]}""",
        )
    }

    @Test
    fun testGroupInvitationAttachmentIsUnsupported() {
        assertUnsupportedAttachment(
            "groupInvitation",
            """{"authorityDid":"did:web:chat.catbird.blue","conversationId":"c","invitationTransitionId":"t",""" +
                """"invitedByDid":"did:plc:a","invitedByDeviceId":"d","recipientDid":"did:plc:b"}""",
        )
    }

    @Test
    fun testImageWithMissingFieldsIsUnsupported() {
        assertUnsupportedAttachment("image", """{"blob_id":"b"}""")
    }

    @Test
    fun testControlPayloadWithoutTextNeverShowsJson() {
        val parsed = parseMlsPayload("""{"version":1,"messageType":"deliveryAck","deliveryAck":{"messageId":"m1"}}""")

        assertEquals(ParsedMlsMessage.UnsupportedAttachment("unknown", ""), parsed.message)
    }

    @Test
    fun testTypedJsonIsLeftAsTyped() {
        val parsed = parseMlsPayload("""{"a":1}""")

        assertEquals(ParsedMlsMessage.PlainText("""{"a":1}"""), parsed.message)
    }

    @Test
    fun testUnsupportedAttachmentLabels() {
        val names =
            mapOf(
                "post" to "Shared a post",
                "link" to "Shared a link",
                "gif" to "Sent a GIF",
                "audio" to "Voice message",
                "groupInvitation" to "Group invitation",
                "image" to "Photo unavailable",
                "somethingNew" to "Unsupported message",
            )

        names.forEach { (type, name) ->
            assertEquals("$name\nOpen Catbird on another device to view it", unsupportedAttachmentLabel(type))
        }
    }

    private fun assertUnsupportedAttachment(
        type: String,
        data: String,
    ) {
        val parsed =
            parseMlsPayload(
                """{"version":1,"messageType":"text","text":"look at this",""" +
                    """"embed":{"type":"$type","data":$data},"replyTo":{"messageId":"m1"}}""",
            )

        assertEquals(ParsedMlsMessage.UnsupportedAttachment(type, "look at this"), parsed.message)
        assertEquals("m1", parsed.replyTo?.messageId)
        assertTrue(!parsed.message.toString().contains("\"embed\""))
    }
}
