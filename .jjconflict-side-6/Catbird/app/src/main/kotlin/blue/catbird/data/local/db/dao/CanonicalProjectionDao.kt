package blue.catbird.data.local.db.dao

import androidx.room.*
import blue.catbird.data.local.db.entity.*

@Dao
interface CanonicalProjectionDao {
    @Query("SELECT * FROM canonical_conversation_projections WHERE ownerUserDID = :owner AND conversationID = :id")
    suspend fun view(owner: String, id: String): CanonicalProjectionEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putView(view: CanonicalProjectionEntity)
    @Query("SELECT * FROM canonical_alias_proofs WHERE ownerUserDID = :owner AND aliasID = :id")
    suspend fun alias(owner: String, id: String): CanonicalAliasProofEntity?
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun putAlias(proof: CanonicalAliasProofEntity)
    @Query("SELECT * FROM native_group_incarnations WHERE ownerUserDID = :owner AND groupID = :group")
    suspend fun nativeGroup(owner: String, group: String): NativeGroupIncarnationEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putNativeGroup(state: NativeGroupIncarnationEntity)
    @Query("UPDATE native_group_incarnations SET active = 0 WHERE ownerUserDID = :owner AND groupID = :group")
    suspend fun retireNativeGroup(owner: String, group: String)
}
