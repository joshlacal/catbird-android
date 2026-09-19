package blue.catbird.mls

import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** Canonical binary transcript specified by the shared push-registration vector. */
internal object PushRegistrationTranscript {
    const val DOMAIN = "CATBIRD-CHAT-PUSH-BINDING\u0000"
    const val AUTHORITY = "did:web:chat.catbird.blue"
    const val MAX_GENERATION = 9_007_199_254_740_991L
    private val fields = setOf("protocolVersion", "signatureDomain", "authorityDid", "actorDid", "actorDeviceId",
        "keyId", "authGeneration", "registrationId", "provider", "appId", "tokenGeneration", "tokenSha256", "enabled", "signedAt")

    fun bytes(body: JsonObject): ByteArray {
        require(body.keys == fields)
        fun text(name: String) = body.getValue(name).jsonPrimitive.content
        fun generation(name: String) = body.getValue(name).jsonPrimitive.long.also { require(it in 1..MAX_GENERATION) }
        require(text("protocolVersion") == "2" && text("signatureDomain") == DOMAIN && text("authorityDid") == AUTHORITY)
        require(text("actorDid").startsWith("did:") && text("actorDid").length in 12..261 && !text("actorDid").contains(Regex("[#?]")))
        require(text("provider") in setOf("apns", "fcm"))
        require(text("keyId").matches(Regex("[A-Za-z0-9_-]{43}")))
        require(text("appId").length in 1..128 && text("appId").all { it.code in 33..126 })
        require(text("signedAt").matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\\.[0-9]{3}Z")))
        Instant.parse(text("signedAt"))
        val digest = decodeBytes(body.getValue("tokenSha256"))
        require(digest.size == 32)
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { stream ->
            fun writeText(value: String) { val encoded = value.toByteArray(Charsets.UTF_8); stream.writeInt(encoded.size); stream.write(encoded) }
            fun writeUuid(value: String) {
                require(ConversationIdentity.isCanonicalStableID(value))
                val uuid = UUID.fromString(value)
                stream.writeLong(uuid.mostSignificantBits); stream.writeLong(uuid.leastSignificantBits)
            }
            stream.write(DOMAIN.toByteArray(Charsets.UTF_8))
            writeText(text("protocolVersion")); writeText(text("authorityDid")); writeText(text("actorDid"))
            writeUuid(text("actorDeviceId")); writeText(text("keyId")); stream.writeLong(generation("authGeneration"))
            writeUuid(text("registrationId")); writeText(text("provider")); writeText(text("appId"))
            stream.writeLong(generation("tokenGeneration")); stream.write(digest)
            stream.writeByte(if (body.getValue("enabled").jsonPrimitive.boolean) 1 else 0)
            writeText(text("signedAt"))
        }
        return output.toByteArray()
    }

    fun byteObject(bytes: ByteArray): JsonObject = buildJsonObject { put("\$bytes", Base64.getEncoder().encodeToString(bytes)) }
    fun decodeBytes(value: JsonElement): ByteArray {
        val objectValue = value.jsonObject
        require(objectValue.keys == setOf("\$bytes"))
        return Base64.getDecoder().decode(objectValue.getValue("\$bytes").jsonPrimitive.content)
    }
    fun digest(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
}
