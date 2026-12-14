package blue.catbird.mls

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal const val MLS_HISTORY_BOUNDARY_NEW_MEMBER = "history_boundary.new_member"
internal const val MLS_HISTORY_BOUNDARY_DEVICE_REJOINED = "history_boundary.device_rejoined"
internal const val MLS_MESSAGE_UNDECRYPTABLE = "message.undecryptable"
internal const val MLS_SECURITY_UNEXPECTED_OWN_LEAF = "security.unexpected_own_leaf"
internal const val MLS_SECURITY_PEER_DEVICE_ADDED = "security.peer_device_added"
internal const val MLS_SECURITY_PEER_IDENTITY_KEY_CHANGED = "security.peer_identity_key_changed"
internal const val MLS_SECURITY_WITNESS_ANOMALY = "security.witness_anomaly"

private val systemMessageKeys = setOf(
    MLS_HISTORY_BOUNDARY_NEW_MEMBER,
    MLS_HISTORY_BOUNDARY_DEVICE_REJOINED,
    MLS_MESSAGE_UNDECRYPTABLE,
    MLS_SECURITY_UNEXPECTED_OWN_LEAF,
    MLS_SECURITY_PEER_DEVICE_ADDED,
    MLS_SECURITY_PEER_IDENTITY_KEY_CHANGED,
    MLS_SECURITY_WITNESS_ANOMALY,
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
        MLS_SECURITY_UNEXPECTED_OWN_LEAF ->
            fallbackText.takeIf { it.isNotBlank() && it != MLS_SECURITY_UNEXPECTED_OWN_LEAF }
                ?: "An unrecognized device on your account joined this conversation"
        MLS_SECURITY_PEER_DEVICE_ADDED ->
            fallbackText.takeIf { it.isNotBlank() && it != MLS_SECURITY_PEER_DEVICE_ADDED }
                ?: "A member added a new device"
        MLS_SECURITY_PEER_IDENTITY_KEY_CHANGED ->
            fallbackText.takeIf { it.isNotBlank() && it != MLS_SECURITY_PEER_IDENTITY_KEY_CHANGED }
                ?: "A member's safety key changed"
        MLS_SECURITY_WITNESS_ANOMALY ->
            fallbackText.takeIf { it.isNotBlank() && it != MLS_SECURITY_WITNESS_ANOMALY }
                ?: "Transparency witness detected a device directory mismatch"
        else -> fallbackText
    }

internal fun formatPeerDeviceAddedNotice(
    actorLabel: String,
    deviceId: String? = null,
): String {
    val label = actorLabel.trim().ifEmpty { "A member" }
    val suffix = deviceId?.trim()?.takeIf { it.isNotEmpty() }?.let { " (${it.takeLast(6)})" }.orEmpty()
    return "$label added a new device$suffix"
}

internal fun formatPeerIdentityKeyChangedNotice(actorLabel: String): String {
    val label = actorLabel.trim().ifEmpty { "A member" }
    return "$label's safety key changed. Review and verify their new safety number."
}

internal fun formatUnexpectedOwnLeafNotice(deviceId: String? = null): String {
    val suffix = deviceId?.trim()?.takeIf { it.isNotEmpty() }?.let { " (${it.takeLast(6)})" }.orEmpty()
    return "An unrecognized device on your account$suffix joined this conversation. Review your devices."
}
