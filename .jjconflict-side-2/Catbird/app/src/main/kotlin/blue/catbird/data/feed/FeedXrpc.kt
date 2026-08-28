package blue.catbird.data.feed

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

object FeedConstants {
    const val DISCOVER_FEED_URI = "at://did:plc:z72i7hdynmk6r22z27h6tvur/app.bsky.feed.generator/whats-hot"
    const val THE_VIDS_FEED_URI = "at://did:plc:z72i7hdynmk6r22z27h6tvur/app.bsky.feed.generator/thevids"
    const val TRENDING_FEED_URI = "at://did:plc:qrz3lhbyuxbeilrc6nekdqf3/app.bsky.feed.generator/hot-classic"

    val BSKY_FEED_OWNER_DIDS = setOf(
        "did:plc:z72i7hdynmk6r22z27h6tvur", // bsky.app
        "did:plc:qrz3lhbyuxbeilrc6nekdqf3", // trending.bsky.app
        "did:plc:vp2vd66x4nfyfeh63unq62y3", // discover.bsky.app
    )

    val FEEDBACK_FEEDS = setOf(
        DISCOVER_FEED_URI,
        THE_VIDS_FEED_URI,
    )

    val VIDEO_FEED_URIS = setOf(
        THE_VIDS_FEED_URI,
    )

    val KNOWN_SHUTDOWN_FEEDS = setOf<String>()
}

@Serializable
data class XrpcErrorBody(
    val error: String? = null,
    val message: String? = null,
)

data class XrpcError(
    val errorName: String?,
    val message: String?,
    val statusCode: Int?,
) {
    companion object {
        fun parse(responseCode: Int?, errorBodyJson: String?): XrpcError {
            if (errorBodyJson.isNullOrBlank()) {
                return XrpcError(null, null, responseCode)
            }
            return try {
                val json = Json { ignoreUnknownKeys = true }
                val obj = json.parseToJsonElement(errorBodyJson).jsonObject
                val err = obj["error"]?.jsonPrimitive?.contentOrNull
                val msg = obj["message"]?.jsonPrimitive?.contentOrNull
                XrpcError(err, msg, responseCode)
            } catch (e: Exception) {
                XrpcError(null, errorBodyJson, responseCode)
            }
        }
    }
}
