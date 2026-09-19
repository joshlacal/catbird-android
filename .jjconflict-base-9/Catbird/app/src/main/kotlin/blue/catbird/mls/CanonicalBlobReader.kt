package blue.catbird.mls

import blue.catbird.data.auth.SessionManager
import blue.catbird.mls.chatv2.CanonicalChatClient
import blue.catbird.mls.chatv2.ChatWireContract
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.BlueCatbirdChatPrepareBlobUploadOutput
import kotlinx.serialization.json.Json
import java.util.UUID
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
class PetrelCanonicalBlobUploader @Inject constructor(
    private val canonicalClient: CanonicalChatClient,
    private val sessionManager: SessionManager,
    private val credentialStore: MLSCredentialStore,
) : CanonicalBlobUploader {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    override suspend fun upload(request: CanonicalBlobUploadRequest): String {
        val did = sessionManager.getSession()?.did
            ?: throw IllegalStateException("Not authenticated")
        MlsCallbackAccountContext.check(did)
        val deviceId = credentialStore.getServerDeviceId(did)
            ?: credentialStore.getDeviceUuid(did)
            ?: throw IllegalStateException("Device ID not registered")

        val blobId = UUID.randomUUID().toString().lowercase()

        // 1. Prepare signed upload request
        val prepBody = buildString {
            append("{\"blobId\":\"")
            append(blobId)
            append("\",\"conversationId\":\"")
            append(request.conversationId)
            append("\",\"ciphertextSha256\":\"")
            append(request.ciphertextSha256Hex)
            append("\",\"ciphertextSize\":")
            append(request.ciphertextSize)
            append(",\"purpose\":\"attachment\"}")
        }.encodeToByteArray()

        MlsCallbackAccountContext.check(did)
        val prepResponse = canonicalClient.callSigned(
            did = did,
            nsid = "blue.catbird.chat.prepareBlobUpload",
            operation = CleanChatOperationFfi.PREPARE_BLOB_UPLOAD,
            bodyJson = prepBody,
        )
        if (prepResponse.status !in 200..299 || prepResponse.body.isBlank()) {
            throw IllegalStateException("prepareBlobUpload failed with HTTP ${prepResponse.status}")
        }
        val prepOutput = json.decodeFromString<BlueCatbirdChatPrepareBlobUploadOutput>(prepResponse.body)
        val uploadTicket = prepOutput.upload.uploadTicket

        // 2. Binary octet-stream POST to blue.catbird.chat.uploadBlob
        MlsCallbackAccountContext.check(did)
        val uploadResponse = canonicalClient.call(
            did = did,
            nsid = "blue.catbird.chat.uploadBlob",
            method = "POST",
            body = request.ciphertext,
            queryItems = listOf(
                "actorDeviceId" to deviceId,
                "uploadTicket" to uploadTicket,
            ),
        )
        if (uploadResponse.status !in 200..299) {
            throw IllegalStateException("uploadBlob failed with HTTP ${uploadResponse.status}")
        }

        MlsCallbackAccountContext.check(did)
        return blobId
    }
}

@Singleton
class PetrelCanonicalBlobReader @Inject constructor(
    private val client: ATProtoClient,
    private val credentialStore: MLSCredentialStore,
) : CanonicalBlobReader {
    override suspend fun getBlob(blobId: String): ByteArray? {
        val did = client.getDid()?.takeIf { it.isNotBlank() } ?: return null
        MlsCallbackAccountContext.check(did)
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
        MlsCallbackAccountContext.check(did)
        return response.data
    }
}
