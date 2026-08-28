package blue.catbird.data.repository

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MembershipEventDao
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MembershipEventEntity
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.model.Member
import blue.catbird.domain.model.toDomain
import blue.catbird.mls.MLSClient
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
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MemberRepositoryImpl @Inject constructor(
    private val memberDao: MemberDao,
    private val membershipEventDao: MembershipEventDao,
    private val conversationDao: ConversationDao,
    private val mlsClient: MLSClient,
    private val sessionManager: SessionManager,
    private val atProtoClient: ATProtoClient,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : MemberRepository {

    override fun observeActiveMembers(conversationId: String): Flow<List<Member>> =
        memberDao.getActiveMembers(conversationId).map { it.toDomain() }

    override fun observeAllMembers(conversationId: String): Flow<List<Member>> =
        memberDao.getMembers(conversationId).map { it.toDomain() }

    override fun observeAdminMembers(conversationId: String): Flow<List<Member>> =
        memberDao.getAdminMembers(conversationId).map { it.toDomain() }

    override suspend fun getActiveMembers(conversationId: String): List<Member> =
        withContext(ioDispatcher) {
            memberDao.getActiveMembersList(conversationId).toDomain()
        }

    override suspend fun getMember(conversationId: String, did: String): Member? =
        withContext(ioDispatcher) {
            memberDao.getMemberByDID(conversationId, did)?.toDomain()
        }

    override suspend fun promoteToAdmin(conversationId: String, memberDid: String): Result<Unit> =
        withContext(ioDispatcher) {
            runCatching {
                val currentUserDid = sessionManager.getSession()?.did
                    ?: throw IllegalStateException("No active user session")

                val target = memberDao.getMemberByDID(conversationId, memberDid)
                    ?: throw IllegalArgumentException("Member not found in conversation")

                if (target.role == MemberEntity.ROLE_ADMIN) {
                    return@runCatching // Already admin
                }

                val now = Date()
                val convo = conversationDao.getConversation(conversationId)
                val currentEpoch = convo?.epoch?.toLong() ?: 0L

                // 1. Update local DB role
                memberDao.updateRole(conversationId, memberDid, MemberEntity.ROLE_ADMIN, now)

                // 2. Insert audit event
                membershipEventDao.insert(
                    MembershipEventEntity(
                        conversationID = conversationId,
                        currentUserDID = currentUserDid,
                        memberDID = memberDid,
                        actorDID = currentUserDid,
                        eventType = MembershipEventEntity.EVENT_PROMOTED,
                        timestamp = now,
                        epoch = currentEpoch,
                    )
                )

                Timber.i("Promoted member $memberDid to admin in $conversationId")
            }
        }

    override suspend fun demoteFromAdmin(conversationId: String, memberDid: String): Result<Unit> =
        withContext(ioDispatcher) {
            runCatching {
                val currentUserDid = sessionManager.getSession()?.did
                    ?: throw IllegalStateException("No active user session")

                val admins = memberDao.getActiveMembersList(conversationId)
                    .filter { it.role == MemberEntity.ROLE_ADMIN }

                if (admins.size <= 1 && admins.any { it.did == memberDid }) {
                    throw IllegalStateException("Cannot demote the last remaining admin in the group")
                }

                val now = Date()
                val convo = conversationDao.getConversation(conversationId)
                val currentEpoch = convo?.epoch?.toLong() ?: 0L

                // 1. Update local DB role
                memberDao.updateRole(conversationId, memberDid, MemberEntity.ROLE_MEMBER, now)

                // 2. Insert audit event
                membershipEventDao.insert(
                    MembershipEventEntity(
                        conversationID = conversationId,
                        currentUserDID = currentUserDid,
                        memberDID = memberDid,
                        actorDID = currentUserDid,
                        eventType = MembershipEventEntity.EVENT_DEMOTED,
                        timestamp = now,
                        epoch = currentEpoch,
                    )
                )

                Timber.i("Demoted member $memberDid from admin in $conversationId")
            }
        }

    override suspend fun removeMember(conversationId: String, memberDid: String): Result<Unit> =
        withContext(ioDispatcher) {
            runCatching {
                val currentUserDid = sessionManager.getSession()?.did
                    ?: throw IllegalStateException("No active user session")

                // 1. Execute MLS Commit via FFI
                val bridge = mlsClient.getClientBridge()
                try {
                    guardFfi("CatbirdClientBridge.removeParticipants") {
                        bridge.removeParticipants(conversationId, listOf(memberDid))
                    }
                } catch (e: Exception) {
                    val msg = e.message.orEmpty().lowercase()
                    if (!msg.contains("no members found to remove") && !msg.contains("no valid members")) {
                        throw e
                    }
                    Timber.w("Target $memberDid is a roster ghost without ratchet leaf; applying local deactivation fallback")
                }

                // 2. Update local state
                val now = Date()
                val convo = conversationDao.getConversation(conversationId)
                val newEpoch = (convo?.epoch?.toLong() ?: 0L) + 1L

                memberDao.deactivateMember(conversationId, memberDid, now)
                membershipEventDao.insert(
                    MembershipEventEntity(
                        conversationID = conversationId,
                        currentUserDID = currentUserDid,
                        memberDID = memberDid,
                        actorDID = currentUserDid,
                        eventType = MembershipEventEntity.EVENT_REMOVED,
                        timestamp = now,
                        epoch = newEpoch,
                    )
                )

                Timber.i("Successfully removed member $memberDid from $conversationId")
            }
        }

    override suspend fun leaveGroup(conversationId: String): Result<Unit> =
        withContext(ioDispatcher) {
            runCatching {
                val currentUserDid = sessionManager.getSession()?.did
                    ?: throw IllegalStateException("No active user session")

                // 1. Execute MLS leave commit
                val bridge = mlsClient.getClientBridge()
                guardFfi("CatbirdClientBridge.leaveConversation") {
                    bridge.leaveConversation(conversationId)
                }

                // 2. Mark conversation inactive and deactivate self
                val now = Date()
                conversationDao.updateActiveStatus(conversationId, false, now)
                memberDao.deactivateMember(conversationId, currentUserDid, now)

                membershipEventDao.insert(
                    MembershipEventEntity(
                        conversationID = conversationId,
                        currentUserDID = currentUserDid,
                        memberDID = currentUserDid,
                        actorDID = currentUserDid,
                        eventType = MembershipEventEntity.EVENT_LEFT,
                        timestamp = now,
                        epoch = 0L,
                    )
                )

                Timber.i("Successfully left group conversation $conversationId")
            }
        }

    override suspend fun addMembers(conversationId: String, memberDids: List<String>): Result<Unit> =
        withContext(ioDispatcher) {
            runCatching {
                val currentUserDid = sessionManager.getSession()?.did
                    ?: throw IllegalStateException("No active user session")

                val bridge = mlsClient.getClientBridge()
                guardFfi("CatbirdClientBridge.addParticipants") {
                    bridge.addParticipants(conversationId, memberDids)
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
