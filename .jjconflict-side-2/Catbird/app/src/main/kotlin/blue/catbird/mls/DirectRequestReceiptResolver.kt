package blue.catbird.mls

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

/** Resolves only the coordinator DID selected by Rust, through the pinned public-address transport. */
@Singleton
class DirectRequestReceiptResolver @Inject constructor(
    private val transport: DeviceRecordHttpTransport,
) {
    suspend fun document(expectedAuthorityDid: String): ByteArray {
        require(expectedAuthorityDid.startsWith("did:web:")) { "Request receipt authority must be did:web" }
        val document = transport.get(didDocumentUrl(expectedAuthorityDid), 1024 * 1024)
        require(Json.parseToJsonElement(document.decodeToString()).jsonObject["id"]
            ?.jsonPrimitive?.content == expectedAuthorityDid) {
            "Request receipt authority document has the wrong owner"
        }
        // Rust validates the exact versioned method, curve and receipt signature.
        return document
    }
}
