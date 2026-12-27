package blue.catbird.feature.chat.voice

import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.mls.MLSBlobCrypto
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSReplyRef
import blue.catbird.mls.MlsSdkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Encodes a recorded 16-bit LE mono PCM file to Ogg/Opus via `MlsSdkManager.prepareVoiceMessage`,
 * uploads it once via `uploadConversationAttachment` (no double encryption), and sends the
 * encrypted MLS audio embed message. Always deletes [pcmFile] in `finally`.
 */
suspend fun sendEncryptedVoiceMessage(
    sdkManager: MlsSdkManager,
    mlsClient: MLSClient,
    conversationId: String,
    pcmFile: File,
    sampleRate: Int,
    replyTo: MLSReplyRef? = null,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
): MessageEntity =
    withContext(ioDispatcher) {
        try {
            val prepared =
                sdkManager.prepareVoiceMessage(
                    pcmPath = pcmFile.absolutePath,
                    sampleRate = sampleRate.toUInt(),
                )
            val uploaded =
                sdkManager.uploadConversationAttachment(
                    conversationId = conversationId,
                    plaintext = prepared.opusData,
                    mimeType = VOICE_CONTENT_TYPE,
                )
            val embed =
                MLSAudioEmbedData(
                    blobId = uploaded.locator,
                    key = MLSBlobCrypto.base64Encode(uploaded.symmetricKey),
                    iv = MLSBlobCrypto.base64Encode(uploaded.iv),
                    sha256 = MLSBlobCrypto.bytesToHex(uploaded.ciphertextSha256),
                    contentType = uploaded.mimeType.ifBlank { VOICE_CONTENT_TYPE },
                    size = uploaded.ciphertextSize.toLong(),
                    durationMs = prepared.durationMs.toLong(),
                    waveform = prepared.waveform,
                )
            mlsClient.sendPayloadJson(
                conversationId = conversationId,
                payloadJson = encodeVoiceMessagePayload(embed = embed, replyTo = replyTo),
            )
        } finally {
            runCatching {
                if (pcmFile.exists()) {
                    pcmFile.delete()
                }
            }
        }
    }

@Suppress("TooGenericExceptionCaught")
suspend fun sendVoiceMessageResult(
    sdkManager: MlsSdkManager,
    mlsClient: MLSClient,
    conversationId: String,
    pcmFile: File,
    sampleRate: Int,
    replyTo: MLSReplyRef?,
    ioDispatcher: CoroutineDispatcher,
): Result<MessageEntity> =
    try {
        Result.success(
            sendEncryptedVoiceMessage(
                sdkManager = sdkManager,
                mlsClient = mlsClient,
                conversationId = conversationId,
                pcmFile = pcmFile,
                sampleRate = sampleRate,
                replyTo = replyTo,
                ioDispatcher = ioDispatcher,
            ),
        )
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (e: Exception) {
        Result.failure(e)
    }
