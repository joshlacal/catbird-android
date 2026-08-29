package blue.catbird.domain.model

import blue.catbird.data.local.db.entity.MemberEntity

/**
 * Extension functions for mapping between MemberEntity and Member domain model
 */

/**
 * Convert MemberEntity to domain Member model
 */
fun MemberEntity.toDomain(): Member {
    return Member(
        memberID = memberID,
        conversationID = conversationID,
        did = did,
        handle = handle,
        displayName = displayName,
        avatarURL = avatar,
        leafIndex = leafIndex,
        credentialData = credentialData,
        signaturePublicKey = signaturePublicKey,
        role = role,
        addedAt = addedAt,
        updatedAt = updatedAt,
        isActive = isActive,
        removedAt = removedAt,
        capabilitiesJSON = capabilitiesJSON
    )
}

/**
 * Convert domain Member model to MemberEntity
 */
fun Member.toEntity(currentUserDID: String): MemberEntity {
    return MemberEntity(
        memberID = memberID,
        conversationID = conversationID,
        currentUserDID = currentUserDID,
        did = did,
        handle = handle,
        displayName = displayName,
        avatar = avatarURL,
        leafIndex = leafIndex,
        credentialData = credentialData,
        signaturePublicKey = signaturePublicKey,
        role = role,
        addedAt = addedAt,
        updatedAt = updatedAt,
        isActive = isActive,
        removedAt = removedAt,
        capabilitiesJSON = capabilitiesJSON
    )
}

/**
 * Convert list of MemberEntity to list of domain Member models
 */
fun List<MemberEntity>.toDomain(): List<Member> {
    return map { it.toDomain() }
}
