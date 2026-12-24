package blue.catbird.mls

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/** Kinds of [ConversationSecurityNotice], which this app builds itself from engine events. */
internal const val MLS_SECURITY_UNEXPECTED_OWN_LEAF = "security.unexpected_own_leaf"
internal const val MLS_SECURITY_PEER_DEVICE_ADDED = "security.peer_device_added"
internal const val MLS_SECURITY_PEER_IDENTITY_KEY_CHANGED = "security.peer_identity_key_changed"

/** Stand-in rows the engine writes at the place of a message this device cannot show. */
private val gapStatusLines =
    mapOf(
        "message.undecryptable" to "This message couldn't be decrypted on this device",
        "message.unavailable" to "This message is no longer available",
    )

/**
 * Fixed wording for the few stored system rows that are a status rather than something a person
 * wrote: a history backup change and the engine's stand-ins for a missing message. The conditions
 * match the ones the engine applies before it acts on a backup change. Null for every other row,
 * whatever its type: that is its sender's own message.
 */
internal fun mlsStatusLineFromPayloadJson(payloadJson: String?): String? {
    val payload =
        payloadJson
            ?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject
    if (payload?.primitive("messageType")?.stringOrNull() != "system") return null
    val backupChange = payload.primitive("historyBackupChange")?.jsonBooleanOrNull()
    val isBackupChange =
        backupChange != null &&
            payload.primitive("backupPolicy")?.takeIf { !it.isString }?.intOrNull == 1 &&
            payload.primitive("noBackup")?.jsonBooleanOrNull() == true
    return when {
        !isBackupChange -> gapStatusLines[payload.primitive("text")?.stringOrNull()]
        backupChange == true -> "History backup turned on"
        else -> "History backup turned off"
    }
}

private fun JsonObject.primitive(key: String): JsonPrimitive? = get(key) as? JsonPrimitive

private fun JsonPrimitive.stringOrNull(): String? = takeIf { it.isString }?.content

private fun JsonPrimitive.jsonBooleanOrNull(): Boolean? = takeIf { !it.isString }?.booleanOrNull

/** Only notices this app builds itself appear without a sender; a stored row always names one. */
internal fun attributedStatusLine(
    line: String,
    isOwn: Boolean,
    senderName: String?,
    senderDid: String,
): String = "${if (isOwn) "You" else senderName ?: senderDid.takeLast(12)}: $line"

internal fun formatPeerDeviceAddedNotice(
    actorLabel: String,
    deviceId: String? = null,
): String {
    val label = actorLabel.trim().ifEmpty { "A member" }
    val suffix =
        deviceId
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { " (${it.takeLast(6)})" }
            .orEmpty()
    return "$label added a new device$suffix"
}

internal fun formatPeerIdentityKeyChangedNotice(actorLabel: String): String {
    val label = actorLabel.trim().ifEmpty { "A member" }
    return "$label's safety key changed. Review and verify their new safety number."
}

internal fun formatUnexpectedOwnLeafNotice(deviceId: String? = null): String {
    val suffix =
        deviceId
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { " (${it.takeLast(6)})" }
            .orEmpty()
    return "An unrecognized device on your account$suffix joined this conversation. Review your devices."
}
