package blue.catbird.mls

import blue.catbird.petrel.core.types.DID
import kotlinx.serialization.json.*

private val invitationFields = setOf("authorityDid", "conversationId", "invitationTransitionId", "invitedByDid", "invitedByDeviceId", "recipientDid")

internal fun invitationReferenceJson(reference: GroupInvitationReference): JsonObject = buildJsonObject {
    put("authorityDid", reference.authorityDid); put("conversationId", reference.conversationId)
    put("invitationTransitionId", reference.invitationTransitionId); put("invitedByDid", reference.invitedByDid)
    put("invitedByDeviceId", reference.invitedByDeviceId); put("recipientDid", reference.recipientDid)
}

/** Shape validation and navigation only. Rust verifies invitation authority before any send. */
internal fun parseInvitationReference(value: JsonElement): GroupInvitationReference {
    val obj = value.jsonObject
    require(obj.keys == invitationFields)
    fun text(key: String) = obj.getValue(key).jsonPrimitive.content
    require(text("authorityDid") == "did:web:chat.catbird.blue")
    for (key in listOf("conversationId", "invitationTransitionId", "invitedByDeviceId")) require(ConversationIdentity.isCanonicalStableID(text(key)))
    for (key in listOf("invitedByDid", "recipientDid")) {
        require(!text(key).contains('#') && !text(key).contains('?'))
        require(DID.parse(text(key)).toString() == text(key))
    }
    return GroupInvitationReference(text("authorityDid"), text("conversationId"), text("invitationTransitionId"),
        text("invitedByDid"), text("invitedByDeviceId"), text("recipientDid"))
}

internal fun invitationNotePayload(text: String, reference: GroupInvitationReference): String {
    require(text.isNotBlank() && text.toByteArray(Charsets.UTF_8).size <= 16_384)
    val data = invitationReferenceJson(reference)
    parseInvitationReference(data)
    return buildJsonObject {
        put("version", 1); put("messageType", "text"); put("text", text)
        put("embed", buildJsonObject { put("type", "groupInvitation"); put("data", data) })
    }.toString()
}
