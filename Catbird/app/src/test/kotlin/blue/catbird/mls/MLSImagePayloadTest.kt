package blue.catbird.mls

import blue.catbird.data.local.db.entity.MessageEntity
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.MessageDigest
import java.util.Date

class MLSImagePayloadTest {
    @Test
    fun testPayloadJsonSerialization() {
        val jsonString =
            """{"version":1,"messageType":"text","text":"hello image",""" +
                """"embed":{"type":"image","data":{"blob_id":"8902d2aa-873b-4860-93a8-43d99fae5e6e",""" +
                """"key":"c29tZS1rZXktYmFzZTY0","iv":"c29tZS1pdi1iYXNlNjQ=","sha256":"4392a9",""" +
                """"content_type":"image/jpeg","size":12345,"width":100,"height":200,""" +
                """"alt_text":"Alt text description","blurhash":"some_blurhash"}}}"""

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

        val serialized = Json.encodeToString(MLSMessagePayload.serializer(), parsed)
        assertTrue(serialized.contains(""""blob_id":"""))
        assertTrue(serialized.contains(""""content_type":"""))
        assertTrue(serialized.contains(""""alt_text":"""))
    }

    @Test
    fun testRoundTripEncryptDecrypt() {
        val plaintext = "Hello secure MLS world!".toByteArray(Charsets.UTF_8)
        val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(plaintext)

        val digest = MessageDigest.getInstance("SHA-256")
        val sha256Hex = MLSBlobCrypto.bytesToHex(digest.digest(ciphertext))

        val recovered = MLSBlobCrypto.decrypt(ciphertext, key, iv, sha256Hex)
        assertArrayEquals(plaintext, recovered)

        val tamperedCiphertext = ciphertext.clone()
        tamperedCiphertext[0] = (tamperedCiphertext[0] + 1).toByte()

        try {
            MLSBlobCrypto.decrypt(tamperedCiphertext, key, iv, sha256Hex)
            fail("Should have thrown exception on SHA-256 mismatch")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        val correctHashForTampered = MLSBlobCrypto.bytesToHex(digest.digest(tamperedCiphertext))
        try {
            MLSBlobCrypto.decrypt(tamperedCiphertext, key, iv, correctHashForTampered)
            fail("Should have thrown exception on tag verification failure")
        } catch (_: Exception) {
            // expected
        }
    }

    @Test
    fun testReplyToSerializationRoundTrip() {
        val payload =
            MLSMessagePayload(
                version = 1,
                messageType = "text",
                text = "agreed",
                replyTo = MLSReplyRef(messageId = "9f14c0a1-parent"),
            )
        val serialized = Json.encodeToString(MLSMessagePayload.serializer(), payload)
        assertTrue(
            "expected exact replyTo shape, got: $serialized",
            serialized.contains(""""replyTo":{"messageId":"9f14c0a1-parent"}"""),
        )

        val roundTripped = Json.decodeFromString<MLSMessagePayload>(serialized)
        assertEquals("agreed", roundTripped.text)
        assertEquals("9f14c0a1-parent", roundTripped.replyTo?.messageId)
    }

    @Test
    fun testReplyToAbsentIsNull() {
        val payload = MLSMessagePayload(version = 1, messageType = "text", text = "hello")
        val serialized = Json.encodeToString(MLSMessagePayload.serializer(), payload)
        assertFalse("plain send must not carry replyTo", serialized.contains("replyTo"))

        val parsedAbsent = parseMlsPayload("""{"version":1,"messageType":"text","text":"hi"}""")
        assertTrue(parsedAbsent.message is ParsedMlsMessage.PlainText)
        assertNull(parsedAbsent.replyTo)
    }

    @Test
    fun testParseMlsPayloadCarriesReplyTo() {
        val replyJson =
            """{"version":1,"messageType":"text","text":"agreed","replyTo":{"messageId":"parent-42"}}"""
        val parsed = parseMlsPayload(replyJson)
        assertTrue(parsed.message is ParsedMlsMessage.PlainText)
        assertEquals("agreed", (parsed.message as ParsedMlsMessage.PlainText).text)
        assertEquals("parent-42", parsed.replyTo?.messageId)

        val replyImageJson =
            """{"version":1,"messageType":"text","text":"pic",""" +
                """"embed":{"type":"image","data":{"blob_id":"b1","key":"k","iv":"iv","sha256":"s",""" +
                """"content_type":"image/jpeg","size":1,"width":1,"height":1}},"replyTo":{"messageId":"parent-99"}}"""
        val parsedImage = parseMlsPayload(replyImageJson)
        assertTrue(parsedImage.message is ParsedMlsMessage.ImageMessage)
        assertEquals("parent-99", parsedImage.replyTo?.messageId)

        val parsedPlain = parseMlsPayload("just text")
        assertTrue(parsedPlain.message is ParsedMlsMessage.PlainText)
        assertNull(parsedPlain.replyTo)

        val malformed = parseMlsPayload("""{"version":1,"messageType":"text","text":"t","replyTo":{}}""")
        assertTrue(malformed.message is ParsedMlsMessage.PlainText)
        assertNull(malformed.replyTo)
    }

    @Test
    fun testParseImageEmbed() {
        val imagePayloadJson =
            """{"version":1,"messageType":"text","text":"caption here",""" +
                """"embed":{"type":"image","data":{"blob_id":"123","key":"key","iv":"iv","sha256":"sha",""" +
                """"content_type":"image/jpeg","size":100,"width":10,"height":20,"alt_text":"alt","blurhash":null}}}"""
        val result1 = parseImageEmbed(imagePayloadJson)
        assertTrue(result1 is ParsedMlsMessage.ImageMessage)
        val imageMsg = result1 as ParsedMlsMessage.ImageMessage
        assertEquals("caption here", imageMsg.caption)
        assertEquals("123", imageMsg.embed.blobId)

        val result2 = parseImageEmbed("Hello there!")
        assertTrue(result2 is ParsedMlsMessage.PlainText)
        assertEquals("Hello there!", (result2 as ParsedMlsMessage.PlainText).text)

        val jsonNoEmbed = """{"version":1,"messageType":"text","text":"Only text here"}"""
        val result3 = parseImageEmbed(jsonNoEmbed)
        assertTrue(result3 is ParsedMlsMessage.PlainText)
        assertEquals("Only text here", (result3 as ParsedMlsMessage.PlainText).text)

        val result4 = parseImageEmbed("{\"version\":1, text:")
        assertTrue(result4 is ParsedMlsMessage.PlainText)
        assertEquals("{\"version\":1, text:", (result4 as ParsedMlsMessage.PlainText).text)
    }

    @Test
    fun testIosPostEmbedDecodesStructuredModelWithImagesAndReplyTo() {
        val iosPostJson =
            """{"version":1,"messageType":"text","text":"look at this",""" +
                """"embed":{"type":"post","data":{""" +
                """"uri":"at://did:plc:alice1234567/app.bsky.feed.post/3kxyz",""" +
                """"cid":"bafyreicid",""" +
                """"author_did":"did:plc:alice1234567",""" +
                """"author_handle":"alice.bsky.social",""" +
                """"author_display_name":"Alice",""" +
                """"author_avatar":"https://cdn.bsky.app/img/avatar.jpg",""" +
                """"text":"Hello from iOS post embed!",""" +
                """"created_at":"2026-12-30T15:04:05Z",""" +
                """"like_count":12,"reply_count":3,"repost_count":4,""" +
                """"images":[{"thumb":"https://cdn.bsky.app/img/thumb1.jpg",""" +
                """"fullsize":"https://cdn.bsky.app/img/full1.jpg","alt":"sunset"}],""" +
                """"future_extra_field":true""" +
                """}},"replyTo":{"messageId":"m1"}}"""

        val parsed = parseMlsPayload(iosPostJson)
        assertEquals("m1", parsed.replyTo?.messageId)
        assertNull(parsed.control)
        assertTrue(parsed.message is ParsedMlsMessage.PostMessage)
        val postMsg = parsed.message as ParsedMlsMessage.PostMessage
        assertEquals("look at this", postMsg.caption)
        assertEquals("at://did:plc:alice1234567/app.bsky.feed.post/3kxyz", postMsg.embed.uri)
        assertEquals("bafyreicid", postMsg.embed.cid)
        assertEquals("did:plc:alice1234567", postMsg.embed.authorDid)
        assertEquals("alice.bsky.social", postMsg.embed.authorHandle)
        assertEquals("Alice", postMsg.embed.authorDisplayName)
        assertEquals("https://cdn.bsky.app/img/avatar.jpg", postMsg.embed.authorAvatar)
        assertEquals("Hello from iOS post embed!", postMsg.embed.text)
        assertEquals("2026-12-30T15:04:05Z", postMsg.embed.createdAt)
        assertEquals(12, postMsg.embed.likeCount)
        assertEquals(3, postMsg.embed.replyCount)
        assertEquals(4, postMsg.embed.repostCount)
        assertEquals(1, postMsg.embed.images.size)
        val singleImage = postMsg.embed.images.single()
        assertEquals("https://cdn.bsky.app/img/thumb1.jpg", singleImage.thumb)
        assertEquals("sunset", singleImage.alt)
    }

    @Test
    fun testMinimalIosPostEmbedDecodesAndSummaryNeverLeaksRawJson() {
        val minimalPostJson =
            """{"version":1,"messageType":"text","text":"",""" +
                """"embed":{"type":"post","data":{"uri":"at://did:plc:alice1234567/app.bsky.feed.post/3kmin",""" +
                """"author_did":"did:plc:alice1234567"}}}"""

        val parsed = parseMlsPayload(minimalPostJson)
        assertTrue(parsed.message is ParsedMlsMessage.PostMessage)
        assertEquals("Shared a post", mlsMessageSummaryText(parsed.message))
    }

    @Test
    fun testIosLinkEmbedDecodesStructuredModelAndDerivesDomainFallback() {
        val iosLinkJson =
            """{"version":1,"messageType":"text","text":"worth reading",""" +
                """"embed":{"type":"link","data":{""" +
                """"url":"https://www.catbird.blue/blog/mls",""" +
                """"title":"Catbird MLS Architecture",""" +
                """"description":"End-to-end encrypted messaging on AT Protocol",""" +
                """"thumbnail_url":"https://catbird.blue/og.png"""" +
                """}}}"""

        val parsed = parseMlsPayload(iosLinkJson)
        assertTrue(parsed.message is ParsedMlsMessage.LinkMessage)
        val linkMsg = parsed.message as ParsedMlsMessage.LinkMessage
        assertEquals("worth reading", linkMsg.caption)
        assertEquals("https://www.catbird.blue/blog/mls", linkMsg.embed.url)
        assertEquals("Catbird MLS Architecture", linkMsg.embed.title)
        assertEquals("End-to-end encrypted messaging on AT Protocol", linkMsg.embed.description)
        assertEquals("https://catbird.blue/og.png", linkMsg.embed.thumbnailUrl)
        assertEquals("catbird.blue", linkMsg.embed.displayDomain)
    }

    @Test
    fun testIosGifEmbedDecodesStructuredModel() {
        val iosGifJson =
            """{"version":1,"messageType":"text","text":"",""" +
                """"embed":{"type":"gif","data":{""" +
                """"tenor_url":"https://tenor.com/view/cat-123",""" +
                """"mp4_url":"https://media.tenor.com/cat.mp4",""" +
                """"title":"Happy Cat",""" +
                """"thumbnail_url":"https://media.tenor.com/cat-thumb.jpg",""" +
                """"width":320,"height":240""" +
                """}}}"""

        val parsed = parseMlsPayload(iosGifJson)
        assertTrue(parsed.message is ParsedMlsMessage.GifMessage)
        val gifMsg = parsed.message as ParsedMlsMessage.GifMessage
        assertEquals("https://tenor.com/view/cat-123", gifMsg.embed.tenorUrl)
        assertEquals("https://media.tenor.com/cat.mp4", gifMsg.embed.mp4Url)
        assertEquals("Happy Cat", gifMsg.embed.title)
        assertEquals("https://media.tenor.com/cat-thumb.jpg", gifMsg.embed.thumbnailUrl)
        assertEquals(320, gifMsg.embed.width)
        assertEquals(240, gifMsg.embed.height)
        assertEquals("GIF: Happy Cat", mlsMessageSummaryText(gifMsg))
    }

    @Test
    fun testIosAudioEmbedDecodesStructuredModelForBothTextAndAudioMessageTypes() {
        for (msgType in listOf("text", "audio")) {
            val iosAudioJson =
                """{"version":1,"messageType":"$msgType","text":"",""" +
                    """"embed":{"type":"audio","data":{""" +
                    """"blob_id":"blob-audio-1","key":"aw==","iv":"aXY=","sha256":"deadbeef",""" +
                    """"content_type":"audio/mp4","size":4096,"duration_ms":3500,""" +
                    """"waveform":[0.1,0.5,0.9],"transcript":"See you soon"""" +
                    """}}}"""

            val parsed = parseMlsPayload(iosAudioJson)
            assertTrue(parsed.message is ParsedMlsMessage.AudioMessage)
            val audioMsg = parsed.message as ParsedMlsMessage.AudioMessage
            assertEquals("blob-audio-1", audioMsg.embed.blobId)
            assertEquals("audio/mp4", audioMsg.embed.contentType)
            assertEquals(4096L, audioMsg.embed.size)
            assertEquals(3500L, audioMsg.embed.durationMs)
            assertEquals(listOf(0.1f, 0.5f, 0.9f), audioMsg.embed.waveform)
            assertEquals("See you soon", audioMsg.embed.transcript)
            assertEquals("Voice message: See you soon", mlsMessageSummaryText(audioMsg))
        }
    }

    @Test
    fun testIosGroupInvitationEmbedValidatesCanonicalReferenceAndRejectsInvalidOnes() {
        val validInviteJson =
            """{"version":1,"messageType":"text","text":"Join our group!",""" +
                """"embed":{"type":"groupInvitation","data":{""" +
                """"authorityDid":"did:web:chat.catbird.blue",""" +
                """"conversationId":"11111111-2222-4333-8444-555555555555",""" +
                """"invitationTransitionId":"66666666-7777-4888-9999-aaaaaaaaaaaa",""" +
                """"invitedByDid":"did:plc:alice1234567",""" +
                """"invitedByDeviceId":"bbbbbbbb-cccc-4ddd-8eee-ffffffffffff",""" +
                """"recipientDid":"did:plc:bob987654321"""" +
                """}}}"""

        val validParsed = parseMlsPayload(validInviteJson)
        assertTrue(validParsed.message is ParsedMlsMessage.GroupInvitationMessage)
        val invite = validParsed.message as ParsedMlsMessage.GroupInvitationMessage
        assertEquals("Join our group!", invite.caption)
        assertEquals("11111111-2222-4333-8444-555555555555", invite.embed.conversationId)
        assertEquals("did:plc:alice1234567", invite.embed.invitedByDid)

        // Non-UUID conversationId or wrong authority falls back safely to UnsupportedAttachment (never raw JSON)
        assertUnsupportedAttachment(
            "groupInvitation",
            """{"authorityDid":"did:web:chat.catbird.blue","conversationId":"not-a-uuid",""" +
                """"invitationTransitionId":"66666666-7777-4888-9999-aaaaaaaaaaaa",""" +
                """"invitedByDid":"did:plc:alice1234567",""" +
                """"invitedByDeviceId":"bbbbbbbb-cccc-4ddd-8eee-ffffffffffff",""" +
                """"recipientDid":"did:plc:bob987654321"}""",
        )
        assertUnsupportedAttachment(
            "groupInvitation",
            """{"authorityDid":"did:web:evil.example",""" +
                """"conversationId":"11111111-2222-4333-8444-555555555555",""" +
                """"invitationTransitionId":"66666666-7777-4888-9999-aaaaaaaaaaaa",""" +
                """"invitedByDid":"did:plc:alice1234567",""" +
                """"invitedByDeviceId":"bbbbbbbb-cccc-4ddd-8eee-ffffffffffff",""" +
                """"recipientDid":"did:plc:bob987654321"}""",
        )
    }

    @Test
    fun testMalformedOrUnknownEmbedsFallBackToUnsupportedAttachmentWithoutRawJson() {
        assertUnsupportedAttachment("image", """{"blob_id":"b"}""")
        assertUnsupportedAttachment("post", """{"cid":"bafy"}""")
        assertUnsupportedAttachment("link", """{"title":"Missing URL"}""")
        assertUnsupportedAttachment("gif", """{"title":"Missing GIF URLs"}""")
        assertUnsupportedAttachment("audio", """{"blob_id":"","key":"k","iv":"i","sha256":"s"}""")
        assertUnsupportedAttachment("futurePoll", """{"question":"Lunch?","options":["A","B"]}""")
    }

    @Test
    fun testAllIosControlPayloadsDecodeCleanlyAndNeverShowRawJsonOrControlText() {
        val reaction =
            parseMlsPayload(
                """{"version":1,"messageType":"reaction","text":"👍",""" +
                    """"reaction":{"messageId":"m1","emoji":"👍","action":"add"}}""",
            )
        assertEquals(ParsedMlsControlMessage.Reaction("m1", "👍", "add"), reaction.control)
        assertEquals(ParsedMlsMessage.UnsupportedAttachment("unknown", ""), reaction.message)

        val edit =
            parseMlsPayload(
                """{"version":1,"messageType":"edit","edit":{"targetMessageId":"m-42","newText":"corrected text"}}""",
            )
        assertEquals(ParsedMlsControlMessage.Edit("m-42", "corrected text"), edit.control)
        assertEquals(ParsedMlsMessage.UnsupportedAttachment("unknown", ""), edit.message)

        val readReceipt =
            parseMlsPayload("""{"version":1,"messageType":"readReceipt","readReceipt":{"messageId":"m1"}}""")
        assertEquals(ParsedMlsControlMessage.ReadReceipt("m1"), readReceipt.control)

        val deliveryAck =
            parseMlsPayload("""{"version":1,"messageType":"deliveryAck","deliveryAck":{"messageId":"m1"}}""")
        assertEquals(ParsedMlsControlMessage.DeliveryAck("m1"), deliveryAck.control)
        assertEquals(ParsedMlsMessage.UnsupportedAttachment("unknown", ""), deliveryAck.message)

        val typing =
            parseMlsPayload("""{"version":1,"messageType":"typing","typing":{"isTyping":true,"ts":1700000000123}}""")
        assertEquals(ParsedMlsControlMessage.Typing(isTyping = true, ts = 1700000000123L), typing.control)

        val recoveryReq =
            parseMlsPayload(
                """{"version":1,"messageType":"recoveryRequest",""" +
                    """"recoveryRequest":{"messageId":"m9","epoch":4,"sequenceNumber":19}}""",
            )
        assertEquals(ParsedMlsControlMessage.RecoveryRequest("m9", 4L, 19L), recoveryReq.control)

        val adminRoster =
            parseMlsPayload(
                """{"version":1,"messageType":"adminRoster",""" +
                    """"adminRoster":{"version":2,"admins":["did:plc:a","did:plc:b"],"hash":"h1"}}""",
            )
        assertEquals(
            ParsedMlsControlMessage.AdminRoster(version = 2, admins = listOf("did:plc:a", "did:plc:b"), hash = "h1"),
            adminRoster.control,
        )

        val adminAction =
            parseMlsPayload(
                """{"version":1,"messageType":"adminAction",""" +
                    """"adminAction":{"action":"promote","targetDid":"did:plc:b","timestamp":"2026-12-31T00:00:00Z","reason":"mod"}}""",
            )
        assertEquals(
            ParsedMlsControlMessage.AdminAction(
                action = "promote",
                targetDid = "did:plc:b",
                timestamp = "2026-12-31T00:00:00Z",
                reason = "mod",
            ),
            adminAction.control,
        )

        val unknownFuture =
            parseMlsPayload("""{"version":1,"messageType":"brandNewFutureType","text":"should not render"}""")
        assertEquals(ParsedMlsControlMessage.UnknownControl("brandNewFutureType"), unknownFuture.control)
        assertEquals(ParsedMlsMessage.UnsupportedAttachment("unknown", ""), unknownFuture.message)
    }

    @Test
    fun testTypedJsonIsLeftAsTyped() {
        val parsed = parseMlsPayload("""{"a":1}""")

        assertNull(parsed.control)
        assertEquals(ParsedMlsMessage.PlainText("""{"a":1}"""), parsed.message)
    }

    @Test
    fun testMessageEntityPreviewTextFormatsStructuredPayloadsWithoutRawJson() {
        val entity =
            MessageEntity(
                messageID = "m-preview",
                currentUserDID = "did:plc:me",
                conversationID = "convo-1",
                senderDID = "did:plc:peer",
                plaintext =
                    """{"version":1,"messageType":"text","text":"",""" +
                        """"embed":{"type":"post","data":{"uri":"at://did:plc:a/app.bsky.feed.post/1",""" +
                        """"author_did":"did:plc:a","author_handle":"maya.bsky.social"}}}""",
                sentAt = Date(1000L),
                epoch = 1L,
                sequenceNumber = 1L,
            )

        assertEquals("Shared a post by @maya.bsky.social", entity.previewText)
        assertFalse(entity.previewText.contains("messageType"))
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
        assertFalse(parsed.message.toString().contains("\"embed\""))
    }
}
