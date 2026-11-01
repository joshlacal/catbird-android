package blue.catbird.data.local.db.entity

import java.util.Date

/**
 * In-memory UI view-model projection for an MLS group member (Room MLS tables are retired).
 */
data class MemberEntity(
    val memberID: String,
    val conversationID: String,
    val currentUserDID: String,
    val did: String,
    val handle: String? = null,
    val displayName: String? = null,
    val avatar: String? = null,
    val leafIndex: Int,
    val credentialData: ByteArray? = null,
    val signaturePublicKey: ByteArray? = null,
    val addedAt: Date,
    val updatedAt: Date,
    val removedAt: Date? = null,
    val isActive: Boolean = true,
    val role: String = ROLE_MEMBER,
    val capabilitiesJSON: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as MemberEntity
        if (memberID != other.memberID) return false
        if (conversationID != other.conversationID) return false
        if (currentUserDID != other.currentUserDID) return false
        if (did != other.did) return false
        return true
    }

    override fun hashCode(): Int {
        var result = memberID.hashCode()
        result = 31 * result + conversationID.hashCode()
        result = 31 * result + currentUserDID.hashCode()
        result = 31 * result + did.hashCode()
        return result
    }

    companion object {
        const val ROLE_MEMBER = "member"
        const val ROLE_ADMIN = "admin"
        const val ROLE_MODERATOR = "moderator"
    }
}
