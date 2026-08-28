package blue.catbird.data.repository

import blue.catbird.domain.model.Member
import kotlinx.coroutines.flow.Flow

interface MemberRepository {
    fun observeActiveMembers(conversationId: String): Flow<List<Member>>
    fun observeAllMembers(conversationId: String): Flow<List<Member>>
    fun observeAdminMembers(conversationId: String): Flow<List<Member>>
    suspend fun getActiveMembers(conversationId: String): List<Member>
    suspend fun getMember(conversationId: String, did: String): Member?
    suspend fun promoteToAdmin(conversationId: String, memberDid: String): Result<Unit>
    suspend fun demoteFromAdmin(conversationId: String, memberDid: String): Result<Unit>
    suspend fun removeMember(conversationId: String, memberDid: String): Result<Unit>
    suspend fun leaveGroup(conversationId: String): Result<Unit>
    suspend fun addMembers(conversationId: String, memberDids: List<String>): Result<Unit>
}
