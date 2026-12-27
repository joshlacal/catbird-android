package blue.catbird.mls

import android.content.Context
import android.net.Uri
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.di.IoDispatcher
import blue.catbird.services.media.ImageCompressor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Encrypts and uploads image attachments into the conversation ATProto Space via
 * `CatbirdMlsClient.uploadConversationAttachment` (`com.atproto.space.uploadBlob` +
 * `blue.catbird.partridge.attachmentManifest`), embedding the canonical Space locator
 * `"{spaceURI}|{repoDID}|{cid}"` (`FC-07`; mls-ds `uploadBlob` is retired).
 */
@Singleton
class MLSImageSender
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val mlsClient: MLSClient,
        private val imageCompressor: ImageCompressor,
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) {
        private val json =
            Json {
                encodeDefaults = true
                ignoreUnknownKeys = true
            }

        suspend fun sendImage(
            conversationId: String,
            imageUri: Uri,
            caption: String = "",
            altText: String? = null,
            replyToMessageId: String? = null,
        ): MessageEntity =
            withContext(ioDispatcher) {
                val compressed =
                    imageCompressor
                        .compressImage(imageUri, maxDimension = 2048, maxBytes = 1_000_000)
                        .getOrThrow()
                sendImage(
                    conversationId = conversationId,
                    imageBytes = compressed.bytes,
                    width = compressed.width.coerceAtLeast(1),
                    height = compressed.height.coerceAtLeast(1),
                    altText = altText,
                    caption = caption,
                    contentType = "image/jpeg",
                    replyToMessageId = replyToMessageId,
                )
            }

        suspend fun sendImage(
            conversationId: String,
            imageBytes: ByteArray,
            width: Int,
            height: Int,
            altText: String? = null,
            caption: String = "",
            contentType: String = "image/jpeg",
            replyToMessageId: String? = null,
        ): MessageEntity =
            withContext(ioDispatcher) {
                val uploaded =
                    mlsClient.sdkManager().uploadConversationAttachment(
                        conversationId = conversationId,
                        plaintext = imageBytes,
                        mimeType = contentType,
                    )
                val sha256Hex = MLSBlobCrypto.bytesToHex(uploaded.ciphertextSha256)

                val embed =
                    MLSImageEmbedData(
                        blobId = uploaded.locator,
                        key = MLSBlobCrypto.base64Encode(uploaded.symmetricKey),
                        iv = MLSBlobCrypto.base64Encode(uploaded.iv),
                        sha256 = sha256Hex,
                        contentType = uploaded.mimeType.ifBlank { contentType },
                        size = uploaded.ciphertextSize.toInt(),
                        width = width.coerceAtLeast(1),
                        height = height.coerceAtLeast(1),
                        altText = altText,
                    )
                val payload =
                    MLSMessagePayload(
                        version = 1,
                        messageType = "image",
                        text = caption,
                        embed = MLSImageEmbedWrapper(data = embed),
                        replyTo = replyToMessageId?.let { MLSReplyRef(messageId = it) },
                    )
                mlsClient.sendPayloadJson(conversationId, json.encodeToString(payload))
            }
    }
