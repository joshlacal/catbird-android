package blue.catbird.domain.model

import java.util.Date

/**
 * Domain model for conversation members
 *
 * Represents a member in an MLS conversation.
 * This is the domain layer representation, separate from database entities.
 *
 * Use this model in ViewModels and UI layers instead of MemberEntity.
 */
data class Member(
    val memberID: String,
    val conversationID: String,
    val did: String,
    val handle: String?,
    val displayName: String?,
    val avatarURL: String?,
    val leafIndex: Int,
    val credentialData: ByteArray?,
    val signaturePublicKey: ByteArray?,
    val role: String,
    val addedAt: Date,
    val updatedAt: Date,
    val isActive: Boolean,
    val removedAt: Date?,
    val capabilitiesJSON: ByteArray?
) {
    /**
     * Get the best display name for the member
     */
    val effectiveDisplayName: String
        get() = displayName ?: handle ?: did.substringAfter("did:plc:").take(8)

    /**
     * Check if member is an admin
     */
    val isAdmin: Boolean
        get() = role == "admin" || role == "owner"

    /**
     * Check if member can be removed
     */
    val canBeRemoved: Boolean
        get() = isActive && role != "owner"

    /**
     * Short identifier for display
     */
    val shortDID: String
        get() = did.substringAfter("did:plc:").take(8)

    companion object {
        const val ROLE_OWNER = "owner"
        const val ROLE_ADMIN = "admin"
        const val ROLE_MEMBER = "member"
    }
}
