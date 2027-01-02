package blue.catbird.feature.chat.voice

import blue.catbird.mls.MLSReplyRef
import blue.catbird.mls.ParsedMlsMessage
import blue.catbird.mls.parseMlsPayload
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val VOICE_CONTENT_TYPE = "audio/ogg; codecs=opus"
const val MAX_VOICE_DURATION_MS = 300_000L
const val MIN_VOICE_DURATION_MS = 500L
const val VOICE_WAVEFORM_BARS = 64
const val VOICE_SAMPLE_RATE_HZ = 48_000

/**
 * Type alias preserving source compatibility for callers importing [MLSAudioEmbedData]
 * from `blue.catbird.feature.chat.voice` while sharing the unified MLS domain model.
 */
typealias MLSAudioEmbedData = blue.catbird.mls.MLSAudioEmbedData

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
 * `embed.type == "audio"` (supporting both iOS `messageType == "text"` and
 * Android `messageType == "audio"`) and the required attachment fields are present.
 * Returns `null` for non-audio or malformed payloads. Never throws.
 */
fun parseVoiceEmbed(rawText: String): MLSAudioEmbedData? {
    return (parseMlsPayload(rawText).message as? ParsedMlsMessage.AudioMessage)?.embed
}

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
