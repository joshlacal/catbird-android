package blue.catbird.data.local.db.dao

import androidx.room.*
import blue.catbird.data.local.db.entity.MemberEntity
import kotlinx.coroutines.flow.Flow

/**
 * DAO for group member database operations
 *
 * Manages conversation membership and member metadata
 */
@Dao
interface MemberDao {

    /**
     * Get all members for a conversation as a Flow
     */
    @Query("SELECT * FROM members WHERE conversationID = :conversationID ORDER BY addedAt ASC")
    fun getMembers(conversationID: String): Flow<List<MemberEntity>>

    /**
     * Get all active members for a conversation
     */
    @Query("SELECT * FROM members WHERE conversationID = :conversationID AND isActive = 1 ORDER BY addedAt ASC")
    fun getActiveMembers(conversationID: String): Flow<List<MemberEntity>>

    /**
     * Get all active members for a conversation (suspend version)
     */
    @Query("SELECT * FROM members WHERE conversationID = :conversationID AND isActive = 1 ORDER BY addedAt ASC")
    suspend fun getActiveMembersList(conversationID: String): List<MemberEntity>

    /**
     * Get all members (active and inactive) for a conversation (suspend version)
     */
    @Query("SELECT * FROM members WHERE conversationID = :conversationID ORDER BY addedAt ASC")
    suspend fun getMembersList(conversationID: String): List<MemberEntity>

    /**
     * Get a specific member by ID
     */
    @Query("SELECT * FROM members WHERE memberID = :memberID LIMIT 1")
    suspend fun getMember(memberID: String): MemberEntity?

    /**
     * Get member by DID in a conversation
     */
    @Query("SELECT * FROM members WHERE conversationID = :conversationID AND did = :did LIMIT 1")
    suspend fun getMemberByDID(conversationID: String, did: String): MemberEntity?

    /**
     * Get member by leaf index
     */
    @Query("SELECT * FROM members WHERE conversationID = :conversationID AND leafIndex = :leafIndex LIMIT 1")
    suspend fun getMemberByLeafIndex(conversationID: String, leafIndex: Int): MemberEntity?

    /**
     * Check if member exists
     */
    @Query("SELECT EXISTS(SELECT 1 FROM members WHERE memberID = :memberID)")
    suspend fun memberExists(memberID: String): Boolean

    /**
     * Insert a new member
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMember(member: MemberEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMemberAbort(member: MemberEntity)

    /**
     * Insert multiple members
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMembers(members: List<MemberEntity>)

    /**
     * Update an existing member
     */
    @Update
    suspend fun updateMember(member: MemberEntity)

    /**
     * Delete a member
     */
    @Delete
    suspend fun deleteMember(member: MemberEntity)

    /**
     * Delete member by ID
     */
    @Query("DELETE FROM members WHERE memberID = :memberID")
    suspend fun deleteMemberById(memberID: String)

    /**
     * Mark member as removed
     */
    @Query("UPDATE members SET isActive = 0, removedAt = :removedAt, updatedAt = :updatedAt WHERE memberID = :memberID")
    suspend fun markAsRemoved(memberID: String, removedAt: java.util.Date, updatedAt: java.util.Date)

    /**
     * Update member profile information
     */
    @Query("UPDATE members SET handle = :handle, displayName = :displayName, avatar = :avatar, updatedAt = :updatedAt WHERE memberID = :memberID")
    suspend fun updateProfileInfo(memberID: String, handle: String?, displayName: String?, avatar: String?, updatedAt: java.util.Date)

    @Query(
        """
        UPDATE members
        SET handle = :handle, displayName = :displayName, avatar = :avatar, updatedAt = :updatedAt
        WHERE did = :did AND currentUserDID = :ownerUserDID
        """,
    )
    suspend fun updateProfileInfoByDidForUser(
        ownerUserDID: String,
        did: String,
        handle: String?,
        displayName: String?,
        avatar: String?,
        updatedAt: java.util.Date,
    ): Int

    /**
     * Update member role
     */
    @Query("UPDATE members SET role = :role, updatedAt = :updatedAt WHERE memberID = :memberID")
    suspend fun updateRole(memberID: String, role: String, updatedAt: java.util.Date)

    @Query("UPDATE members SET role = :role, updatedAt = :updatedAt WHERE conversationID = :conversationId AND did = :did")
    suspend fun updateRole(conversationId: String, did: String, role: String, updatedAt: java.util.Date)

    @Query("UPDATE members SET isActive = 0, removedAt = :updatedAt, updatedAt = :updatedAt WHERE conversationID = :conversationId AND did = :did")
    suspend fun deactivateMember(conversationId: String, did: String, updatedAt: java.util.Date)

    /**
     * Get member count for a conversation
     */
    @Query("SELECT COUNT(*) FROM members WHERE conversationID = :conversationID")
    suspend fun getMemberCount(conversationID: String): Int

    /**
     * Get active member count for a conversation
     */
    @Query("SELECT COUNT(*) FROM members WHERE conversationID = :conversationID AND isActive = 1")
    suspend fun getActiveMemberCount(conversationID: String): Int

    /**
     * Get admin members for a conversation
     */
    @Query("SELECT * FROM members WHERE conversationID = :conversationID AND role = 'admin' AND isActive = 1")
    fun getAdminMembers(conversationID: String): Flow<List<MemberEntity>>

    /**
     * Delete all members for a conversation
     */
    @Query("DELETE FROM members WHERE conversationID = :conversationID")
    suspend fun deleteAllMembersForConversation(conversationID: String)

    /**
     * Delete all members for a user
     */
    @Query("DELETE FROM members WHERE currentUserDID = :userDID")
    suspend fun deleteAllMembersForUser(userDID: String)
}
