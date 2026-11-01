package blue.catbird.data.repository

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MembershipEventEntity
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.model.Member
import blue.catbird.domain.model.toDomain
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.guardFfi
import blue.catbird.petrel.client.ATProtoClient
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MemberRepositoryImpl @Inject constructor(
    private val mlsSdkManager: MlsSdkManager,
    private val mlsClient: MLSClient,
    private val sessionManager: SessionManager,
    private val atProtoClient: ATProtoClient,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : MemberRepository {

    override fun observeActiveMembers(conversationId: String): Flow<List<Member>> =
        mlsSdkManager.observeActiveMembers(conversationId).map { it.toDomain() }

    override fun observeAllMembers(conversationId: String): Flow<List<Member>> =
        mlsSdkManager.observeMembers(conversationId).map { it.toDomain() }

    override fun observeAdminMembers(conversationId: String): Flow<List<Member>> =
        mlsSdkManager.observeAdminMembers(conversationId).map { it.toDomain() }

    override suspend fun getActiveMembers(conversationId: String): List<Member> =
        withContext(ioDispatcher) {
            mlsSdkManager.getActiveMembersSnapshot(conversationId).toDomain()
        }

    override suspend fun getMember(conversationId: String, did: String): Member? =
        withContext(ioDispatcher) {
            mlsSdkManager.getMemberSnapshot(conversationId, did)?.toDomain()
        }

    override suspend fun promoteToAdmin(conversationId: String, memberDid: String): Result<Unit> =
        withContext(ioDispatcher) {
            runCatching {
                val currentUserDid = sessionManager.getSession()?.did
                    ?: throw IllegalStateException("No active user session")

                val target = mlsSdkManager.getMemberSnapshot(conversationId, memberDid)
                    ?: throw IllegalArgumentException("Member not found in conversation")

                if (target.role == MemberEntity.ROLE_ADMIN) {
                    return@runCatching
                }

                mlsSdkManager.updateMemberRoleLocal(
                    conversationId = conversationId,
                    memberDid = memberDid,
                    role = MemberEntity.ROLE_ADMIN,
                    actorDid = currentUserDid,
                    eventType = MembershipEventEntity.EVENT_PROMOTED,
                )

                Timber.i("Promoted member $memberDid to admin in $conversationId")
            }
        }

    override suspend fun demoteFromAdmin(conversationId: String, memberDid: String): Result<Unit> =
        withContext(ioDispatcher) {
            runCatching {
                val currentUserDid = sessionManager.getSession()?.did
                    ?: throw IllegalStateException("No active user session")

                val admins = mlsSdkManager.getActiveMembersSnapshot(conversationId)
                    .filter { it.role == MemberEntity.ROLE_ADMIN }

                if (admins.size <= 1 && admins.any { it.did == memberDid }) {
                    throw IllegalStateException("Cannot demote the last remaining admin in the group")
                }

                mlsSdkManager.updateMemberRoleLocal(
                    conversationId = conversationId,
                    memberDid = memberDid,
                    role = MemberEntity.ROLE_MEMBER,
                    actorDid = currentUserDid,
                    eventType = MembershipEventEntity.EVENT_DEMOTED,
                )

                Timber.i("Demoted member $memberDid from admin in $conversationId")
            }
        }

    override suspend fun removeMember(conversationId: String, memberDid: String): Result<Unit> =
        withContext(ioDispatcher) {
            runCatching {
                val currentUserDid = sessionManager.getSession()?.did
                    ?: throw IllegalStateException("No active user session")

                try {
                    guardFfi("MLSClient.removeMembers") {
                        mlsClient.removeMembers(conversationId, listOf(memberDid))
                    }
                } catch (e: Exception) {
                    val msg = e.message.orEmpty().lowercase()
                    if (!msg.contains("no members found to remove") && !msg.contains("no valid members")) {
                        throw e
                    }
                    Timber.w("Target $memberDid is a roster ghost without ratchet leaf; applying local deactivation fallback")
                }

                mlsSdkManager.deactivateMemberLocal(
                    conversationId = conversationId,
                    memberDid = memberDid,
                    actorDid = currentUserDid,
                    eventType = MembershipEventEntity.EVENT_REMOVED,
                )

                Timber.i("Successfully removed member $memberDid from $conversationId")
            }
        }

    override suspend fun leaveGroup(conversationId: String): Result<Unit> =
        withContext(ioDispatcher) {
            runCatching {
                val currentUserDid = sessionManager.getSession()?.did
                    ?: throw IllegalStateException("No active user session")

                guardFfi("MLSClient.leaveConversation") {
                    mlsClient.leaveConversation(conversationId)
                }

                mlsSdkManager.markConversationLeftLocal(conversationId, currentUserDid)

                Timber.i("Successfully left group conversation $conversationId")
            }
        }

    override suspend fun addMembers(conversationId: String, memberDids: List<String>): Result<Unit> =
        withContext(ioDispatcher) {
            runCatching {
                sessionManager.getSession()?.did
                    ?: throw IllegalStateException("No active user session")

                guardFfi("MLSClient.addMembers") {
                    mlsClient.addMembers(conversationId, memberDids)
                }

                Timber.i("Successfully added ${memberDids.size} members to $conversationId")
            }
        }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class MemberRepositoryModule {
    @Binds
    @Singleton
    abstract fun bindMemberRepository(impl: MemberRepositoryImpl): MemberRepository
}
