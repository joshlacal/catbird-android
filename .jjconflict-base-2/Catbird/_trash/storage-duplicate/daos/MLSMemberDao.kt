package blue.catbird.storage.daos

import androidx.room.*
import blue.catbird.storage.entities.MLSMemberEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MLSMemberDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMember(member: MLSMemberEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMembers(members: List<MLSMemberEntity>)

    @Query("SELECT * FROM mls_members WHERE conversationID = :conversationId AND did = :did")
    suspend fun getMember(conversationId: String, did: String): MLSMemberEntity?

    @Query("SELECT * FROM mls_members WHERE conversationID = :conversationId ORDER BY leafIndex ASC")
    suspend fun getMembersForConversation(conversationId: String): List<MLSMemberEntity>

    @Query("SELECT * FROM mls_members WHERE conversationID = :conversationId ORDER BY leafIndex ASC")
    fun getMembersForConversationFlow(conversationId: String): Flow<List<MLSMemberEntity>>

    @Query("SELECT * FROM mls_members WHERE conversationID = :conversationId AND isActive = 1")
    suspend fun getActiveMembers(conversationId: String): List<MLSMemberEntity>

    @Update
    suspend fun updateMember(member: MLSMemberEntity)

    @Query("DELETE FROM mls_members WHERE conversationID = :conversationId AND did = :did")
    suspend fun deleteMember(conversationId: String, did: String)

    @Query("DELETE FROM mls_members WHERE conversationID = :conversationId")
    suspend fun deleteMembersForConversation(conversationId: String)
    
    @Query("UPDATE mls_members SET isActive = 0, removedAt = :removedAt WHERE conversationID = :conversationId AND did = :did")
    suspend fun deactivateMember(conversationId: String, did: String, removedAt: Long)

    @Query("UPDATE mls_members SET handle = :handle, displayName = :displayName, avatar = :avatar WHERE did = :did")
    suspend fun updateProfileInfo(did: String, handle: String?, displayName: String?, avatar: String?)
}
