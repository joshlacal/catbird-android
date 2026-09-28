package blue.catbird.data.local.db.entity

import androidx.room.Entity

/** All payloads remain inside the account's SQLCipher database. */
@Entity(tableName = "canonical_conversation_projections", primaryKeys = ["ownerUserDID", "conversationID"])
data class CanonicalProjectionEntity(val ownerUserDID: String, val conversationID: String, val viewJSON: String)

@Entity(tableName = "canonical_alias_proofs", primaryKeys = ["ownerUserDID", "aliasID"])
data class CanonicalAliasProofEntity(val ownerUserDID: String, val aliasID: String, val proofJSON: String)

/** Native callback evidence, never inferred from an HTTP inventory epoch. */
@Entity(tableName = "native_group_incarnations", primaryKeys = ["ownerUserDID", "groupID"])
data class NativeGroupIncarnationEntity(val ownerUserDID: String, val groupID: String, val conversationID: String,
    val epoch: Long, val membersJSON: String, val active: Boolean = true)
