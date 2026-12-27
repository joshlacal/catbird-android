package blue.catbird.feature.chat.voice

import blue.catbird.mls.MLSReplyRef
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

const val VOICE_CONTENT_TYPE = "audio/ogg; codecs=opus"
const val MAX_VOICE_DURATION_MS = 300_000L
const val MIN_VOICE_DURATION_MS = 500L
const val VOICE_WAVEFORM_BARS = 64
const val VOICE_SAMPLE_RATE_HZ = 48_000

/**
 * First-class encrypted voice message attachment matching `catbird-mls`
 * `MLSAudioEmbed` wire format (`snake_case` JSON inside `embed.type == "audio"`).
 */
@Serializable
data class MLSAudioEmbedData(
    @SerialName("blob_id") val blobId: String,
    val key: String,
    val iv: String,
    val sha256: String,
    @SerialName("content_type") val contentType: String = VOICE_CONTENT_TYPE,
    val size: Long,
    @SerialName("duration_ms") val durationMs: Long,
    val waveform: List<Float> = emptyList(),
    val transcript: String? = null,
)

@Serializable
data class MLSAudioEmbedWrapper(
    val type: String = "audio",
    val data: MLSAudioEmbedData,
)

@Serializable
data class MLSAudioMessagePayload(
    val version: Int = 1,
    val messageType: String = "audio",
    val text: String = "",
    val embed: MLSAudioEmbedWrapper,
    val replyTo: MLSReplyRef? = null,
)

private val voiceJson =
    Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

/**
 * Parses an inbound MLS message JSON payload into [MLSAudioEmbedData] when
 * `embed.type == "audio"` and the required attachment fields are present.
 * Returns `null` for non-audio or malformed payloads. Never throws.
 */
fun parseVoiceEmbed(rawText: String): MLSAudioEmbedData? {
    val trimmed = rawText.trimStart()
    val root =
        trimmed
            .takeIf { it.startsWith("{") }
            ?.let { runCatching { voiceJson.parseToJsonElement(it) }.getOrNull() as? JsonObject }
    val embed = root?.get("embed") as? JsonObject
    val isAudio = (embed?.get("type") as? JsonPrimitive)?.takeIf { it.isString }?.content == "audio"
    val parsed =
        if (isAudio) {
            embed["data"]?.let { runCatching { voiceJson.decodeFromJsonElement<MLSAudioEmbedData>(it) }.getOrNull() }
        } else {
            null
        }
    return parsed?.takeIf(MLSAudioEmbedData::hasRequiredFields)
}

private fun MLSAudioEmbedData.hasRequiredFields(): Boolean = listOf(blobId, key, iv, sha256).all(String::isNotBlank)

/**
 * Encodes an [MLSAudioEmbedData] into the cross-platform MLS audio message JSON payload.
 */
fun encodeVoiceMessagePayload(
    embed: MLSAudioEmbedData,
    caption: String = "",
    replyTo: MLSReplyRef? = null,
): String {
    val payload =
        MLSAudioMessagePayload(
            version = 1,
            messageType = "audio",
            text = caption,
            embed = MLSAudioEmbedWrapper(type = "audio", data = embed),
            replyTo = replyTo,
        )
    return voiceJson.encodeToString(payload)
}
