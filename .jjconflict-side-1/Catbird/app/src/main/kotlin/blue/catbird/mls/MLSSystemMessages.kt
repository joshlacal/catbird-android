package blue.catbird.mls

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal const val MLS_HISTORY_BOUNDARY_NEW_MEMBER = "history_boundary.new_member"
internal const val MLS_HISTORY_BOUNDARY_DEVICE_REJOINED = "history_boundary.device_rejoined"
internal const val MLS_MESSAGE_UNDECRYPTABLE = "message.undecryptable"

private val systemMessageKeys = setOf(
    MLS_HISTORY_BOUNDARY_NEW_MEMBER,
    MLS_HISTORY_BOUNDARY_DEVICE_REJOINED,
    MLS_MESSAGE_UNDECRYPTABLE,
)

internal fun mlsSystemMessageKeyFromText(text: String?): String? =
    text?.takeIf { it in systemMessageKeys }

internal fun mlsSystemMessageKeyFromPayloadJson(payloadJson: String?): String? {
    if (payloadJson.isNullOrBlank()) return null

    return try {
        val payload = Json.parseToJsonElement(payloadJson).jsonObject
        val messageType = payload["messageType"]?.jsonPrimitive?.contentOrNull
        val text = payload["text"]?.jsonPrimitive?.contentOrNull

        if (messageType == "system") mlsSystemMessageKeyFromText(text) else null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: SerializationException) {
        null
    }
}

internal fun mlsSystemMessageDisplayText(systemMessageType: String?, fallbackText: String): String =
    when (systemMessageType ?: mlsSystemMessageKeyFromText(fallbackText)) {
        MLS_HISTORY_BOUNDARY_NEW_MEMBER -> "You joined this conversation"
        MLS_HISTORY_BOUNDARY_DEVICE_REJOINED ->
            "Messages before this point aren't available on this device"
        MLS_MESSAGE_UNDECRYPTABLE -> "This message couldn't be decrypted on this device"
        else -> fallbackText
    }
