package blue.catbird.mls

import blue.catbird.data.local.db.dao.PendingMessageDao
import blue.catbird.data.local.db.entity.PendingMessageEntity
import blue.catbird.di.IoDispatcher
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.blue
import blue.catbird.petrel.generated.BlueCatbirdMlsChatUploadBlobInput
import blue.catbird.petrel.generated.BlueCatbirdMlsChatUploadBlobParameters
import blue.catbird.petrel.generated.uploadBlob
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MLSImageSender @Inject constructor(
    private val mlsClient: MLSClient,
    private val atProtoClient: ATProtoClient,
    private val pendingMessageDao: PendingMessageDao,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher
) {
    suspend fun sendImage(
        conversationId: String,
        imageBytes: ByteArray,
        width: Int,
        height: Int,
        altText: String?,
        caption: String
    ) = withContext(ioDispatcher) {
        Timber.i("Starting MLS image send for convo=$conversationId, size=${imageBytes.size}")

        // 1. Encrypt raw bytes (AES-256-GCM)
        val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(imageBytes)

        // 2. Hash ciphertext||tag
        val sha256Hex = MLSBlobCrypto.bytesToHex(
            MessageDigest.getInstance("SHA-256").digest(ciphertext)
        )

        // 3. Upload encrypted blob via ATProto/XRPC
        val input = BlueCatbirdMlsChatUploadBlobInput(data = ciphertext)
        val params = BlueCatbirdMlsChatUploadBlobParameters(convoId = conversationId)
        val response = atProtoClient.blue.catbird.mlsChat.uploadBlob(input, params)

        val output = response.data ?: throw Exception(
            "Failed to upload blob: HTTP ${response.responseCode} ${response.errorBody ?: ""}"
        )
        val blobId = output.blobId

        // 4. Build payload JSON matching verified wire contract
        val embedData = MLSImageEmbedData(
            blobId = blobId,
            key = MLSBlobCrypto.base64Encode(key),
            iv = MLSBlobCrypto.base64Encode(iv),
            sha256 = sha256Hex,
            contentType = "image/jpeg",
            size = imageBytes.size,
            width = width,
            height = height,
            altText = altText,
            blurhash = null
        )
        val payload = MLSMessagePayload(
            version = 1,
            messageType = "text",
            text = caption,
            embed = MLSImageEmbedWrapper(type = "image", data = embedData)
        )
        val payloadJson = Json.encodeToString(MLSMessagePayload.serializer(), payload)

        // 5. Send message payload via OrchestratorBridge
        val orchestrator = mlsClient.getOrchestrator()
        val result = guardFfi("Orchestrator.sendPayloadResultJson") {
            orchestrator.sendPayloadResultJson(conversationId, payloadJson)
        }

        // 6. Track in PendingMessageDao for self-deduplication
        val plaintextHash = MLSBlobCrypto.bytesToHex(
            MessageDigest.getInstance("SHA-256").digest(payloadJson.toByteArray())
        )
        pendingMessageDao.insert(
            PendingMessageEntity(
                messageId = result.message.id,
                conversationId = conversationId,
                plaintextHash = plaintextHash
            )
        )

        Timber.i("Successfully sent MLS image message: id=${result.message.id}")
    }
}
