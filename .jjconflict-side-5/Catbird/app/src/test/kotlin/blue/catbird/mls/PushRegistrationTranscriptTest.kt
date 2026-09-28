package blue.catbird.mls

import blue.catbird.data.local.db.entity.PushRegistrationIntentEntity
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PushRegistrationTranscriptTest {
    private val vector = Json.parseToJsonElement(requireNotNull(javaClass.getResource("/push-registration-vector.json")).readText()).jsonObject
    private val body = vector.getValue("body").jsonObject
    private fun fromHex(value: String) = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val publicKey get() = fromHex(vector.getValue("publicKeyHex").jsonPrimitive.content)

    @Test fun `canonical transcript and digest match the shared independently signed vector`() {
        val bytes = PushRegistrationTranscript.bytes(body)
        assertEquals(vector.getValue("transcriptHex").jsonPrimitive.content, PushRegistrationTranscript.hex(bytes))
        assertEquals(vector.getValue("digestHex").jsonPrimitive.content, PushRegistrationTranscript.hex(PushRegistrationTranscript.digest(bytes)))
        assertArrayEquals(PushRegistrationTranscript.digest(vector.getValue("testOnlyToken").jsonPrimitive.content.toByteArray()),
            PushRegistrationTranscript.decodeBytes(body.getValue("tokenSha256")))
        val encodedPublicKey = fromHex("302a300506032b6570032100") + publicKey
        val verifier = java.security.Signature.getInstance("Ed25519")
        verifier.initVerify(java.security.KeyFactory.getInstance("Ed25519").generatePublic(java.security.spec.X509EncodedKeySpec(encodedPublicKey)))
        verifier.update(bytes)
        assertTrue(verifier.verify(fromHex(vector.getValue("signatureHex").jsonPrimitive.content)))
    }

    @Test fun `foreign domains noncanonical UUIDs and out of range generations are rejected`() {
        for ((key, value) in listOf("signatureDomain" to JsonPrimitive("CATBIRD-CHAT-CREATE\u0000"),
            "actorDeviceId" to JsonPrimitive("00112233-4455-4677-8899-AABBCCDDEEFF"),
            "tokenGeneration" to JsonPrimitive(0), "authGeneration" to JsonPrimitive(9_007_199_254_740_992L))) {
            assertThrows(IllegalArgumentException::class.java) { PushRegistrationTranscript.bytes(JsonObject(body + (key to value))) }
        }
    }

    private fun intent() = PushRegistrationIntentEntity(body.getValue("actorDid").jsonPrimitive.content,
        body.getValue("actorDeviceId").jsonPrimitive.content, "fcm", "blue.catbird",
        body.getValue("registrationId").jsonPrimitive.content, 3, body.getValue("keyId").jsonPrimitive.content,
        7, "token-digest", true, body.toString(), "retained-input", vector.getValue("digestHex").jsonPrimitive.content,
        "unknown", 0)
    private fun acknowledgement() = buildJsonObject {
        put("pushBinding", buildJsonObject { put("body", body); put("bindingDigest", PushRegistrationTranscript.byteObject(fromHex(intent().bindingDigest))) })
        put("device", buildJsonObject {
            put("deviceId", intent().deviceID); put("keyId", intent().keyID); put("authGeneration", 7); put("status", "active")
            put("signaturePublicKey", PushRegistrationTranscript.byteObject(publicKey))
        })
    }

    @Test fun `acknowledgement requires exact body digest and current device identity`() {
        val ack = acknowledgement()
        validatePushRegistrationAcknowledgement(intent(), publicKey, ack.toString().toByteArray())
        val forgedDevice = JsonObject(ack.getValue("device").jsonObject + ("authGeneration" to JsonPrimitive(8)))
        assertThrows(IllegalStateException::class.java) {
            validatePushRegistrationAcknowledgement(intent(), publicKey, JsonObject(ack + ("device" to forgedDevice)).toString().toByteArray())
        }
        val forgedBinding = JsonObject(ack.getValue("pushBinding").jsonObject + ("bindingDigest" to PushRegistrationTranscript.byteObject(ByteArray(32))))
        assertThrows(IllegalStateException::class.java) {
            validatePushRegistrationAcknowledgement(intent(), publicKey, JsonObject(ack + ("pushBinding" to forgedBinding)).toString().toByteArray())
        }
    }
}
