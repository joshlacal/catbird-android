package blue.catbird.mls

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.mls.chatv2.ChatWireContract
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The only blob-read dependency exposed to MLS image/metadata consumers.
 *
 * The old `blue.catbird.mlsChat.getBlob` procedure is deliberately not part of
 * this interface. The implementation below calls the closed canonical
 * endpoint table with the ordinary gateway session and per-DID device header;
 * a future Rust/UniFFI adapter can replace it without reopening legacy call
 * sites.
 */
interface CanonicalBlobReader {
    suspend fun getBlob(blobId: String): ByteArray?
}

/** Opaque request data that the Rust lane will sign before upload. */
data class CanonicalBlobUploadRequest(
    val conversationId: String,
    val ciphertext: ByteArray,
    val ciphertextSha256Hex: String,
    val ciphertextSize: Int,
)

interface CanonicalBlobUploader {
    suspend fun upload(request: CanonicalBlobUploadRequest): String
}

/**
 * Explicit migration stop: v1 callbacks do not provide the canonical signed
 * blob-upload request, so uploading through the old procedure is forbidden.
 */
class CanonicalChatBindingUnavailableException(
    val operation: String,
) : IllegalStateException(
    "Canonical chat binding unavailable for $operation; waiting for catbird-mls FFI propagation",
)

@Singleton
class UnavailableCanonicalBlobUploader @Inject constructor() : CanonicalBlobUploader {
    override suspend fun upload(request: CanonicalBlobUploadRequest): String {
        throw CanonicalChatBindingUnavailableException("blobUpload")
    }
}

@Singleton
class PetrelCanonicalBlobReader @Inject constructor(
    private val client: ATProtoClient,
    private val credentialStore: MLSCredentialStore,
) : CanonicalBlobReader {
    override suspend fun getBlob(blobId: String): ByteArray? {
        val did = client.getDid()?.takeIf { it.isNotBlank() } ?: return null
        val deviceId = credentialStore.getDeviceUuid(did)?.takeIf { it.isNotBlank() } ?: return null
        val endpoint = "${ChatWireContract.NSID_PREFIX}.getBlob"
        check(ChatWireContract.isKnownEndpoint(endpoint)) {
            "Canonical blob endpoint is not in the closed chat contract"
        }
        val response = client.networkService.performRequest<ByteArray>(
            method = "GET",
            endpoint = endpoint,
            queryParams = mapOf(
                "actorDeviceId" to deviceId,
                "blobId" to blobId,
            ),
            headers = mapOf(
                "Accept" to "application/octet-stream",
                ChatWireContract.DEVICE_ID_HEADER to deviceId,
            ),
        )
        return response.data
    }
}
