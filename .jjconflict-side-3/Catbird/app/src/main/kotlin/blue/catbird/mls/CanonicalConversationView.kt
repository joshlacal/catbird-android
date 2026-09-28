package blue.catbird.mls

import blue.catbird.petrel.generated.BlueCatbirdChatDefsConversationState
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsMemberRole
import kotlinx.serialization.json.Json

/** Keep the server's complete consent snapshot together with its coordinates.
 * Local rows contribute presentation metadata only; admission is validated in Rust.
 */
internal fun BlueCatbirdChatDefsConversationState.toCanonicalFfiView(
    localDisplay: FfiConversationView? = null,
): FfiConversationView {
    if (!ConversationIdentity.isCanonicalStableID(coordinates.conversationId) ||
        coordinates.groupId.data.size != 32 || coordinates.epoch < 0 ||
        coordinates.generation < 0 || coordinates.stateVersion < 0 || snapshotSeq < 0 ||
        (localDisplay != null && localDisplay.conversationId != coordinates.conversationId)
    ) {
        throw OrchestratorBridgeException.InvalidInput("Canonical conversation state has invalid coordinates")
    }
    val canonicalGroupId = MLSBlobCrypto.bytesToHex(coordinates.groupId.data)
    val display = localDisplay?.takeIf { it.groupId == canonicalGroupId }
    return FfiConversationView(
        groupId = canonicalGroupId,
        conversationId = coordinates.conversationId,
        epoch = coordinates.epoch.toULong(),
        members = participants.map { participant ->
            FfiMemberView(
                did = participant.userDid.toString(),
                role = when (participant.role) {
                    BlueCatbirdChatDefsDefsMemberRole.value_admin -> "admin"
                    BlueCatbirdChatDefsDefsMemberRole.value_member -> "member"
                },
            )
        },
        name = display?.name,
        description = display?.description,
        avatarUrl = display?.avatarUrl,
        // Canonical inventory has no conversation creation/update timestamp.
        // The local row's bookkeeping clock is not server provenance.
        createdAt = null,
        updatedAt = null,
        canonicalStateJson = Json.encodeToString(BlueCatbirdChatDefsConversationState.serializer(), this),
    )
}

/** Server policy controls whether to offer consent; it never enables sending or imports a Welcome. */
internal fun BlueCatbirdChatDefsConversationState.isPendingGroupInvitation(conversationID: String, owner: String): Boolean {
    if (coordinates.conversationId != conversationID || coordinates.lifecycle.name != "value_active" ||
        conversationKind.name != "value_group" || directRequest != null) return false
    val participant = participants.singleOrNull { it.userDid.toString() == owner } ?: return false
    return participant.status.name == "value_pending" && participant.role.name == "value_member" &&
        participant.leafCount == 0 && participant.invitationProvenance != null
}
