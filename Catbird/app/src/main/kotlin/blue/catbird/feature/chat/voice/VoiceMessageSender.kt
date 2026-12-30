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

/**
 * Encodes a recorded 16-bit LE mono PCM file to Ogg/Opus via `MlsSdkManager.prepareVoiceMessage`,
 * uploads it once via `uploadConversationAttachment` (no double encryption), and sends the
 * encrypted MLS audio embed message. Callers retain ownership of [RecordedVoiceClip.pcmFile] so
 * failed sends can be retried without re-recording.
 */
suspend fun sendEncryptedVoiceMessage(
    sdkManager: MlsSdkManager,
    mlsClient: MLSClient,
    conversationId: String,
    clip: RecordedVoiceClip,
    verifyActiveOwner: () -> Boolean,
    replyTo: MLSReplyRef? = null,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
): MessageEntity =
    withContext(ioDispatcher) {
        fun verifyOwnerStillMatches(): Boolean =
            verifyActiveOwner() &&
                clip.belongsTo(
                    accountDid = sdkManager.currentDidOrNull().orEmpty(),
                    conversationId = conversationId,
                )

        if (!verifyOwnerStillMatches()) throw StaleVoiceClipOwnerException()
        val prepared =
            sdkManager.prepareVoiceMessage(
                pcmPath = clip.pcmFile.absolutePath,
                sampleRate = clip.sampleRate.toUInt(),
            )
        if (!verifyOwnerStillMatches()) throw StaleVoiceClipOwnerException()
        val uploaded =
            sdkManager.uploadConversationAttachment(
                conversationId = conversationId,
                plaintext = prepared.opusData,
                mimeType = VOICE_CONTENT_TYPE,
            )
        if (!verifyOwnerStillMatches()) throw StaleVoiceClipOwnerException()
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
    }

@Suppress("TooGenericExceptionCaught")
suspend fun sendVoiceMessageResult(
    sdkManager: MlsSdkManager,
    mlsClient: MLSClient,
    conversationId: String,
    clip: RecordedVoiceClip,
    replyTo: MLSReplyRef?,
    ioDispatcher: CoroutineDispatcher,
    verifyActiveOwner: () -> Boolean,
): Result<MessageEntity> =
    try {
        Result.success(
            sendEncryptedVoiceMessage(
                sdkManager = sdkManager,
                mlsClient = mlsClient,
                conversationId = conversationId,
                clip = clip,
                verifyActiveOwner = verifyActiveOwner,
                replyTo = replyTo,
                ioDispatcher = ioDispatcher,
            ),
        )
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (e: Exception) {
        Result.failure(e)
    }
