package blue.catbird.mls

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import javax.inject.Inject
import javax.inject.Singleton

/** Resolves configured authority through HTTPS, never a key URL supplied by a receipt. */
@Singleton
class DirectRequestReceiptResolver @Inject constructor(
    private val transport: DeviceRecordHttpTransport,
) {
    suspend fun document(): ByteArray {
        val document = transport.get(
            "https://chat.catbird.blue/.well-known/did.json".toHttpUrl(),
            1024 * 1024,
        )
        require(Json.parseToJsonElement(document.decodeToString()).jsonObject["id"]
            ?.jsonPrimitive?.content == "did:web:chat.catbird.blue") {
            "Request receipt authority document has the wrong owner"
        }
        // Rust validates the exact versioned method, curve and receipt signature.
        return document
    }
}
