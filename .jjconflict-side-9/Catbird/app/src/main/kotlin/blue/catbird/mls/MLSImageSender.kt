package blue.catbird.mls

import blue.catbird.data.local.db.dao.PendingMessageDao
import blue.catbird.data.local.db.entity.PendingMessageEntity
import blue.catbird.di.DefaultDispatcher
import blue.catbird.di.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MLSImageSender @Inject constructor(
    private val mlsClient: MLSClient,
    private val blobUploader: CanonicalBlobUploader,
    private val pendingMessageDao: PendingMessageDao,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    suspend fun sendImageFor(owner: String, conversationId: String, imageBytes: ByteArray, width: Int,
        height: Int, altText: String?, caption: String) = mlsClient.captureAccountOperation(owner).run {
        sendImage(conversationId, imageBytes, width, height, altText, caption)
    }

    suspend fun sendImage(
        conversationId: String,
        imageBytes: ByteArray,
        width: Int,
        height: Int,
        altText: String?,
        caption: String
    ) = mlsClient.captureAccountOperation().run {
        val operation = this
        withContext(ioDispatcher) {
            Timber.i("Starting MLS image send for convo=$conversationId, size=${imageBytes.size}")

            // 1. Encrypt raw bytes (AES-256-GCM) and hash on CPU-intensive Default dispatcher
            val (ciphertext, key, iv, sha256Hex) = withContext(defaultDispatcher) {
                val (ct, k, ivBytes) = MLSBlobCrypto.encrypt(imageBytes)
                val hash = MLSBlobCrypto.bytesToHex(
                    MessageDigest.getInstance("SHA-256").digest(ct)
                )
                CryptoResult(ct, k, ivBytes, hash)
            }

            // 3. Upload through the canonical signed-request boundary. The current
            // Rust callback has no canonical signing API, so its implementation is
            // explicitly fail-closed rather than falling back to mlsChat.uploadBlob.
            operation.check()
            val blobId = blobUploader.upload(
                CanonicalBlobUploadRequest(
                    conversationId = conversationId,
                    ciphertext = ciphertext,
                    ciphertextSha256Hex = sha256Hex,
                    ciphertextSize = ciphertext.size,
                ),
            )

            operation.check()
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
            val orchestrator = operation.orchestrator
            val result = guardFfi("Orchestrator.sendPayloadResultJson") {
                orchestrator.sendPayloadResultJson(conversationId, payloadJson)
            }

            operation.check()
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

    private data class CryptoResult(
        val ciphertext: ByteArray,
        val key: ByteArray,
        val iv: ByteArray,
        val sha256Hex: String,
    )
}
