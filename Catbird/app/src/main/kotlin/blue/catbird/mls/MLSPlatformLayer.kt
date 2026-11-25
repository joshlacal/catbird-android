package blue.catbird.mls

import blue.catbird.di.DatabaseProvider
import blue.catbird.data.local.db.MLSDatabase
import android.os.Looper
import blue.catbird.BuildConfig
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MembershipEventDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.dao.OwnCommitDao
import blue.catbird.data.local.db.dao.PendingMessageDao
import blue.catbird.data.local.db.dao.RecoveryStateDao
import blue.catbird.data.local.db.dao.SequencerReceiptDao
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MembershipEventEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.local.db.entity.PendingLocalDeleteEntity
import blue.catbird.data.local.db.entity.PendingMessageEntity
import blue.catbird.data.local.db.entity.SequencerReceiptEntity
import blue.catbird.data.local.db.entity.RecoveryBackoffEntity
import blue.catbird.data.local.db.entity.RecoveryGlobalStateEntity
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.blue
import blue.catbird.mls.chatv2.ChatWireContract
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.Bytes
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.BlueCatbirdChatDefsConversationInventoryItem
import blue.catbird.petrel.generated.BlueCatbirdChatDefsConversationState
import blue.catbird.petrel.generated.BlueCatbirdChatDefsParticipantView
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsMemberRole
import blue.catbird.petrel.generated.BlueCatbirdChatGetConversationsParameters
import blue.catbird.petrel.generated.BlueCatbirdChatGetConversationStateParameters
import blue.catbird.petrel.generated.BlueCatbirdChatGetPendingWelcomesParameters
import blue.catbird.petrel.generated.BlueCatbirdChatGetPendingWelcomesOutputItemsUnion
import blue.catbird.petrel.generated.BlueCatbirdChatGetEntriesParameters
import blue.catbird.petrel.generated.BlueCatbirdChatGetBlobParameters
import blue.catbird.petrel.generated.BlueCatbirdChatGetOwnDevicesParameters
import blue.catbird.petrel.generated.BlueCatbirdChatGetDevicesParameters
import blue.catbird.petrel.generated.BlueCatbirdChatUploadBlobInput
import blue.catbird.petrel.generated.BlueCatbirdChatUploadBlobParameters
import blue.catbird.petrel.generated.getConversations
import blue.catbird.petrel.generated.getConversationState
import blue.catbird.petrel.generated.getPendingWelcomes
import blue.catbird.petrel.generated.getEntries
import blue.catbird.petrel.generated.getBlob
import blue.catbird.petrel.generated.getOwnDevices
import blue.catbird.petrel.generated.getDevices
import blue.catbird.petrel.generated.uploadBlob
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsParticipantStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import android.util.Base64
import java.time.Instant
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.Date
import java.util.UUID
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

internal fun assertMlsCallbackNotMainThread(
    isDebugBuild: Boolean = BuildConfig.DEBUG,
    isMainThread: Boolean = Looper.getMainLooper()?.thread === Thread.currentThread(),
) {
    if (!isMainThread) return

    val error = IllegalStateException("MLSPlatformLayer called on main thread")
    Timber.e(error, "MLS on Main")
    if (isDebugBuild) {
        throw error
    }
}

/**
 * Kotlin-side signal for an HTTP 429 from `commitGroupChange` (and similar
 * MLS endpoints). NOT a UniFFI variant: the sealed `OrchestratorBridgeException`
 * is generated from the Rust enum, so we can't add new variants here.
 *
 * Instead, the platform layer continues to throw
 * `OrchestratorBridgeException.ServerException(429u, body)` across the FFI
 * (so the Rust orchestrator's `is_rate_limited` path keeps attempt slots
 * intact — see `catbird-mls/src/orchestrator/recovery.rs:1272-1279`), AND
 * surfaces this typed exception inside Kotlin via
 * [parseRateLimitedException] so callers / retry schedulers can read
 * `retryAfterSeconds` and `scope` directly from the structured body without
 * regex-parsing a human message.
 *
 * Server body shape (from `mls-ds/server/.../commit_group_change.rs`):
 *   {"error":"RateLimited","message":"…","retryAfterSeconds":6,"scope":"convo"}
 */
internal class RateLimitedException(
    val retryAfterSeconds: Int,
    val scope: String,
    val body: String,
) : Exception("RateLimited: retry after ${retryAfterSeconds}s (scope=$scope)")

/**
 * Kotlin-side signal for an HTTP 423 `GroupFrozen` response. The server emits
 * a typed body with `retryAfterSeconds`; Android consumes it so recovery and UI
 * retry behavior honor the freeze window instead of polling at the generic
 * 30-second recovery floor.
 */
internal class GroupFrozenException(
    val retryAfterSeconds: Int,
    val body: String,
) : Exception("GroupFrozen: retry after ${retryAfterSeconds}s")

@Serializable
private data class RateLimitedBody(
    val error: String? = null,
    val message: String? = null,
    val retryAfterSeconds: Int? = null,
    val scope: String? = null,
)

@Serializable
private data class GroupFrozenBody(
    val error: String? = null,
    val message: String? = null,
    val retryAfterSeconds: Int? = null,
)

/**
 * Lenient JSON parser used to read the 429 response body. The server
 * emits unknown keys in some shapes (e.g. `details`), so don't fail the
 * whole parse on them.
 */
private val rateLimitJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

/**
 * Best-effort parse of a 429 body into a [RateLimitedException]. Returns
 * null only when the body is null/empty (callers should fall back to a
 * default `retryAfterSeconds` in that case). Parse failures fall back to
 * a 6-second default — matches the server's typical per-conversation
 * "Another external commit was accepted recently" window.
 */
internal fun parseRateLimitedException(body: String?): RateLimitedException? {
    if (body.isNullOrBlank()) return null
    return try {
        val parsed = rateLimitJson.decodeFromString(RateLimitedBody.serializer(), body)
        RateLimitedException(
            retryAfterSeconds = parsed.retryAfterSeconds ?: 6,
            scope = parsed.scope ?: "convo",
            body = body,
        )
    } catch (e: SerializationException) {
        Timber.w(e, "parseRateLimitedException: JSON parse failed, falling back to 6s default")
        RateLimitedException(retryAfterSeconds = 6, scope = "convo", body = body)
    } catch (e: IllegalArgumentException) {
        Timber.w(e, "parseRateLimitedException: invalid JSON, falling back to 6s default")
        RateLimitedException(retryAfterSeconds = 6, scope = "convo", body = body)
    }
}

/**
 * Best-effort parse of the typed 423 `GroupFrozen` body. Parse failures still
 * return a conservative default so callers can pause instead of busy-looping.
 */
internal fun parseGroupFrozenException(body: String?): GroupFrozenException? {
    if (body.isNullOrBlank()) return null
    return try {
        val parsed = rateLimitJson.decodeFromString(GroupFrozenBody.serializer(), body)
        GroupFrozenException(
            retryAfterSeconds = parsed.retryAfterSeconds ?: 300,
            body = body,
        )
    } catch (e: SerializationException) {
        Timber.w(e, "parseGroupFrozenException: JSON parse failed, falling back to 300s default")
        GroupFrozenException(retryAfterSeconds = 300, body = body)
    } catch (e: IllegalArgumentException) {
        Timber.w(e, "parseGroupFrozenException: invalid JSON, falling back to 300s default")
        GroupFrozenException(retryAfterSeconds = 300, body = body)
    }
}

internal fun requireGroupInfoBytes(
    convoId: String,
    responseCode: Int,
    errorBody: String?,
    groupInfoBytes: ByteArray?,
): ByteArray {
    if (responseCode != 200) {
        Timber.w(
            "getGroupInfo($convoId): HTTP $responseCode — signalling ServerException to orchestrator",
        )
        throw OrchestratorBridgeException.ServerException(
            responseCode.toUShort(),
            errorBody ?: "",
        )
    }

    if (groupInfoBytes == null || groupInfoBytes.isEmpty()) {
        Timber.i(
            "getGroupInfo($convoId): no GroupInfo bytes (server returned empty) — treating as 404",
        )
        throw OrchestratorBridgeException.ServerException(
            404u,
            "No GroupInfo available for convo $convoId",
        )
    }

    return groupInfoBytes
}

internal fun <T : Any> requireMlsResponseData(
    responseCode: Int,
    errorBody: String?,
    data: T?,
): T = data ?: throw OrchestratorBridgeException.ServerException(
    responseCode.toUShort(),
    errorBody.orEmpty(),
)

@Singleton
class MLSPlatformLayer @Inject constructor(
    private val sessionManager: SessionManager,
    private val databaseProvider: DatabaseProvider,
    private val atProtoClient: ATProtoClient,
    private val credentialStore: MLSCredentialStore,
    private val authorizedDeviceKeyResolver: AuthorizedDeviceKeyResolver,
    private val androidDeviceRecordPublisher: AndroidDeviceRecordPublisher,
    private val profileRepository: ProfileRepository,
    private val groupMetadataResolver: MLSGroupMetadataResolver,
    // Provider to break the MLSClient → MLSPlatformLayer cycle (MLSClient
    // constructs its CatbirdClientBridge with this layer as the callback
    // target, so we can only resolve back to MLSClient lazily at call time).
    private val mlsClientProvider: Provider<MLSClient>,
    private val subscriptionClientProvider: Provider<CanonicalSubscriptionClient>? = null,
) : OrchestratorStorageCallback, OrchestratorApiCallback, OrchestratorCredentialCallback {
    private var fallbackConversationDao: ConversationDao? = null
    private var fallbackMessageDao: MessageDao? = null
    private var fallbackMemberDao: MemberDao? = null
    private var fallbackMembershipEventDao: MembershipEventDao? = null
    private var fallbackPendingMessageDao: PendingMessageDao? = null
    private var fallbackOwnCommitDao: OwnCommitDao? = null
    private var fallbackRecoveryStateDao: RecoveryStateDao? = null
    private var fallbackSequencerReceiptDao: SequencerReceiptDao? = null

    internal constructor(
        sessionManager: SessionManager,
        conversationDao: ConversationDao,
        messageDao: MessageDao? = null,
        memberDao: MemberDao? = null,
        membershipEventDao: MembershipEventDao? = null,
        pendingMessageDao: PendingMessageDao? = null,
        ownCommitDao: OwnCommitDao? = null,
        recoveryStateDao: RecoveryStateDao? = null,
        sequencerReceiptDao: SequencerReceiptDao? = null,
        atProtoClient: ATProtoClient? = null,
        credentialStore: MLSCredentialStore? = null,
        authorizedDeviceKeyResolver: AuthorizedDeviceKeyResolver? = null,
        androidDeviceRecordPublisher: AndroidDeviceRecordPublisher? = null,
        profileRepository: ProfileRepository? = null,
        groupMetadataResolver: MLSGroupMetadataResolver? = null,
        mlsClientProvider: Provider<MLSClient>? = null,
        databaseProvider: DatabaseProvider = DatabaseProvider(android.app.Application()),
        subscriptionClientProvider: Provider<CanonicalSubscriptionClient>? = null,
    ) : this(
        sessionManager = sessionManager,
        databaseProvider = databaseProvider,
        atProtoClient = atProtoClient ?: error("Stub atProtoClient"),
        credentialStore = credentialStore ?: MLSCredentialStore(android.app.Application()),
        authorizedDeviceKeyResolver = authorizedDeviceKeyResolver ?: object : AuthorizedDeviceKeyResolver {
            override suspend fun resolve(rootDid: String): List<ByteArray> = emptyList()
        },
        androidDeviceRecordPublisher = androidDeviceRecordPublisher ?: error("Stub androidDeviceRecordPublisher"),
        profileRepository = profileRepository ?: error("Stub profileRepository"),
        groupMetadataResolver = groupMetadataResolver ?: error("Stub groupMetadataResolver"),
        mlsClientProvider = mlsClientProvider ?: Provider { error("Stub mlsClientProvider") },
        subscriptionClientProvider = subscriptionClientProvider,
    ) {
        this.fallbackConversationDao = conversationDao
        this.fallbackMessageDao = messageDao
        this.fallbackMemberDao = memberDao
        this.fallbackMembershipEventDao = membershipEventDao
        this.fallbackPendingMessageDao = pendingMessageDao
        this.fallbackOwnCommitDao = ownCommitDao
        this.fallbackRecoveryStateDao = recoveryStateDao
        this.fallbackSequencerReceiptDao = sequencerReceiptDao
    }

    private val activeRevisions = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun bindActiveRevision(userDid: String, revision: Long) {
        inventoryState = InventoryState()
        activeRevisions[MLSStorageGeneration.normalizeDid(userDid)] = revision
    }

    fun unbindActiveRevision(userDid: String) {
        if (activeRevisions.remove(MLSStorageGeneration.normalizeDid(userDid)) != null) {
            inventoryState = InventoryState()
        }
    }

    fun activeRevision(userDid: String): Long? =
        activeRevisions[MLSStorageGeneration.normalizeDid(userDid)]

    private fun conversationDao(userDid: String = securityTenantDid()): ConversationDao {
        val rev = activeRevision(userDid)
        if (rev != null) {
            return databaseProvider.getDatabase(userDid, sessionRevision = rev).conversationDao()
        }
        return fallbackConversationDao ?: throw OrchestratorBridgeException.Storage("No active MLS session revision bound for ${userDid.take(16)}")
    }

    private fun messageDao(userDid: String = securityTenantDid()): MessageDao {
        val rev = activeRevision(userDid)
        if (rev != null) {
            return databaseProvider.getDatabase(userDid, sessionRevision = rev).messageDao()
        }
        return fallbackMessageDao ?: throw OrchestratorBridgeException.Storage("No active MLS session revision bound for ${userDid.take(16)}")
    }

    private fun memberDao(userDid: String = securityTenantDid()): MemberDao {
        val rev = activeRevision(userDid)
        if (rev != null) {
            return databaseProvider.getDatabase(userDid, sessionRevision = rev).memberDao()
        }
        return fallbackMemberDao ?: throw OrchestratorBridgeException.Storage("No active MLS session revision bound for ${userDid.take(16)}")
    }

    private fun membershipEventDao(userDid: String = securityTenantDid()): MembershipEventDao {
        val rev = activeRevision(userDid)
        if (rev != null) {
            return databaseProvider.getDatabase(userDid, sessionRevision = rev).membershipEventDao()
        }
        return fallbackMembershipEventDao ?: throw OrchestratorBridgeException.Storage("No active MLS session revision bound for ${userDid.take(16)}")
    }

    private fun pendingMessageDao(userDid: String = securityTenantDid()): PendingMessageDao {
        val rev = activeRevision(userDid)
        if (rev != null) {
            return databaseProvider.getDatabase(userDid, sessionRevision = rev).pendingMessageDao()
        }
        return fallbackPendingMessageDao ?: throw OrchestratorBridgeException.Storage("No active MLS session revision bound for ${userDid.take(16)}")
    }

    private fun ownCommitDao(userDid: String = securityTenantDid()): OwnCommitDao {
        val rev = activeRevision(userDid)
        if (rev != null) {
            return databaseProvider.getDatabase(userDid, sessionRevision = rev).ownCommitDao()
        }
        return fallbackOwnCommitDao ?: throw OrchestratorBridgeException.Storage("No active MLS session revision bound for ${userDid.take(16)}")
    }

    private fun recoveryStateDao(userDid: String = securityTenantDid()): RecoveryStateDao {
        val rev = activeRevision(userDid)
        if (rev != null) {
            return databaseProvider.getDatabase(userDid, sessionRevision = rev).recoveryStateDao()
        }
        return fallbackRecoveryStateDao ?: throw OrchestratorBridgeException.Storage("No active MLS session revision bound for ${userDid.take(16)}")
    }

    private fun sequencerReceiptDao(userDid: String = securityTenantDid()): SequencerReceiptDao {
        val rev = activeRevision(userDid)
        if (rev != null) {
            return databaseProvider.getDatabase(userDid, sessionRevision = rev).sequencerReceiptDao()
        }
        return fallbackSequencerReceiptDao ?: throw OrchestratorBridgeException.Storage("No active MLS session revision bound for ${userDid.take(16)}")
    }

    private val conversationDao: ConversationDao get() = conversationDao()
    private val messageDao: MessageDao get() = messageDao()
    private val memberDao: MemberDao get() = memberDao()
    private val membershipEventDao: MembershipEventDao get() = membershipEventDao()
    private val pendingMessageDao: PendingMessageDao get() = pendingMessageDao()
    private val ownCommitDao: OwnCommitDao get() = ownCommitDao()
    private val recoveryStateDao: RecoveryStateDao get() = recoveryStateDao()
    private val sequencerReceiptDao: SequencerReceiptDao get() = sequencerReceiptDao()

    private fun securityTenantDid(): String =
        activeRevisions.keys().toList().firstOrNull()
            ?: sessionManager.getSession()?.did?.takeIf { it.isNotBlank() }
            ?: throw OrchestratorBridgeException.Storage("Authenticated MLS tenant is unavailable")

    // Capture this object before a request suspends. A reply from a previous
    // login can only update that generation's discarded capability and invitations.
    private class InventoryState {
        @Volatile var sessionId: String? = null
        val pendingInvitations = ConcurrentHashMap.newKeySet<String>()
    }

    @Volatile private var inventoryState = InventoryState()
    internal var activeInventorySessionId: String?
        get() = inventoryState.sessionId
        set(value) { inventoryState.sessionId = value }

    fun isConversationPendingInvitation(conversationId: String): Boolean =
        inventoryState.pendingInvitations.contains(conversationId)

    private fun securityTenantKey(tenantDid: String = securityTenantDid()): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(tenantDid.toByteArray(Charsets.UTF_8))
        return digest.joinToString(separator = "") { byte ->
            HEX[(byte.toInt() ushr 4) and 0x0f].toString() + HEX[byte.toInt() and 0x0f]
        }
    }

    private suspend fun requireTenantConversation(conversationId: String): Pair<String, ConversationEntity> {
        val tenantDid = securityTenantDid()
        val conversation = conversationDao(tenantDid).getConversationForUser(conversationId, tenantDid)
            ?: throw OrchestratorBridgeException.Storage(
                "Conversation is unavailable for the authenticated MLS tenant",
            )
        return tenantDid to conversation
    }

    private suspend fun validateTenantConversationAccess(conversationId: String): String {
        val tenantDid = securityTenantDid()
        val existing = conversationDao(tenantDid).getConversation(conversationId) ?: return tenantDid
        if (existing.currentUserDID != tenantDid) {
            throw OrchestratorBridgeException.Storage(
                "Conversation is unavailable for the authenticated MLS tenant",
            )
        }
        return tenantDid
    }

    private fun pendingRecordId(tenantDid: String, messageId: String): String =
        "__mls_security_pending__:${securityTenantKey(tenantDid)}:$messageId"

    private fun storageFailure(message: String): Nothing =
        throw OrchestratorBridgeException.Storage(message)

    /**
     * Graft item 7: validate a reset payload on the way IN, before it can be
     * committed, and on the way OUT, before it can be handed to Rust.
     *
     * The group id must be canonical LOWERCASE hex — that is the FFI
     * representation the Rust orchestrator `hex::decode`s and the form every
     * CAS predicate compares as a string. Accepting mixed case would let two
     * spellings of the same group id fail to match each other in
     * `pendingNewGroupId = :expected`, silently turning an idempotent replay
     * into a conflicting target.
     */
    private fun validateResetPayload(
        newGroupIdHex: String,
        resetGeneration: Int,
        notifiedAtMs: Long,
    ) {
        val isCanonicalHex = newGroupIdHex.isNotEmpty() &&
            newGroupIdHex.length % 2 == 0 &&
            newGroupIdHex.all { it in '0'..'9' || it in 'a'..'f' }
        if (!isCanonicalHex) {
            storageFailure("reset_pending new_group_id is not canonical lowercase hex")
        }
        if (resetGeneration < 0) {
            storageFailure("reset_pending generation cannot be negative")
        }
        if (notifiedAtMs < 0) {
            storageFailure("reset_pending notification time cannot be negative")
        }
    }

    /**
     * Graft item 7: validate the STORED reset tuple and return it, or null if
     * no reset is committed. `storage.rs:141` — a partial ResetPending must
     * surface as an error rather than be handed back as state.
     *
     * Adjusted for ruling 2a relative to the codex original. Codex failed
     * closed on three post-fix invariants — the state tag, `needsRejoin`, and
     * agreement with the high-water mark — but ruling 2a makes a legacy
     * crash-window row (both flags set, or a reset committed before items 1/3
     * landed) LEGAL INPUT that the read path must heal forward, and such a row
     * satisfies none of the three. Failing closed on them would brick exactly
     * the rows the ruling exists to rescue.
     *
     * So the split is: anything that means the tuple cannot be ACTED ON is a
     * hard failure (missing or non-canonical payload, reset residue on a row
     * with no reset committed, a `reset_pending` tag with no reset committed).
     * The post-fix invariants are logged instead — items 1, 3 and 6 guarantee
     * them for every row written from here on, so a violation is a legacy
     * artifact, not a reason to refuse service.
     *
     * A masking tag is the one borderline case: it is item 1's exact bug
     * signature, so it is worth shouting about, but the payload underneath is
     * still intact and still the authority.
     *
     * This split is RATIFIED (2026-08-15): hard-fail on unactionable tuples,
     * warn on the three post-fix invariants, and NO migration or heal pass —
     * the invariants are violable only by rows written before items 1/3/6, a
     * defect no new write can produce.
     *
     * BEFORE PROMOTING ANY OF THE THREE WARNINGS TO A HARD FAILURE: that is
     * the moment a heal pass becomes required. Android has never shipped
     * today, so the legacy population is local dev databases only and the
     * warnings are free. Once it ships, rows written by an older build survive
     * upgrade, and failing closed on them would strand real conversations —
     * so a promotion must come WITH a pass that repairs the tag, arms
     * `needsRejoin`, and reconciles `lastKnownResetGeneration` for every row
     * with a committed reset, not instead of one.
     */
    private fun validateStoredResetTuple(
        conversation: ConversationEntity,
    ): Triple<String, Int, Long>? {
        val hasResetMetadata = conversation.resetPendingTargetGroupId != null ||
            conversation.resetPendingGeneration != null ||
            conversation.pendingResetNotifiedAtMs != null
        if (!conversation.resetPending) {
            if (hasResetMetadata) {
                storageFailure("Inactive reset state contains persisted reset metadata")
            }
            if (conversation.orchestratorState == "reset_pending") {
                storageFailure("Inactive reset state retains the reset_pending tag")
            }
            return null
        }

        val newGroupId = conversation.resetPendingTargetGroupId
            ?: storageFailure("reset_pending is missing mandatory persisted metadata")
        val generation = conversation.resetPendingGeneration
            ?: storageFailure("reset_pending is missing mandatory persisted metadata")
        val notifiedAt = conversation.pendingResetNotifiedAtMs
            ?: storageFailure("reset_pending is missing mandatory persisted metadata")
        validateResetPayload(newGroupId, generation, notifiedAt)
        if (!conversation.needsRejoin) {
            Timber.w(
                "validateStoredResetTuple(${conversation.conversationID}): committed reset " +
                    "gen=$generation has no durable rejoin route (legacy row)",
            )
        }
        if (conversation.resetGeneration != generation) {
            Timber.w(
                "validateStoredResetTuple(${conversation.conversationID}): committed reset " +
                    "gen=$generation disagrees with high-water " +
                    "${conversation.resetGeneration} (legacy row)",
            )
        }
        return Triple(newGroupId, generation, notifiedAt)
    }

    /**
     * P0-1 runtime guard: every UniFFI callback below wraps a `runBlocking`
     * around HTTP, Room, or JNI work. UniFFI's synchronous callback contract
     * forces us to keep the runBlocking; all we can do is guarantee the
     * caller is NOT on the Android main thread. Logs loudly (without
     * throwing) so dev/staging surfaces regressions while production
     * keeps working if a stray Main caller ever slips through.
     *
     * See `docs/program/plans/android-perf-2026-04-27.md` §P0-1.
     */
    private fun assertNotMain() {
        assertMlsCallbackNotMainThread()
    }

    // ── OrchestratorStorageCallback ─────────────────────────────────────

    override fun ensureConversationExists(
        userDid: String, conversationId: String, groupId: String,
    ) = runBlocking {
        assertNotMain()
        val existing = conversationDao.getConversation(conversationId)
        if (existing == null) {
            conversationDao.insertConversation(
                ConversationEntity(
                    conversationID = conversationId,
                    currentUserDID = userDid,
                    groupId = groupIdFromFfi(groupId),
                    epoch = 0L,
                    createdAt = Date(),
                    updatedAt = Date(),
                )
            )
            Timber.d("ensureConversationExists: inserted new conversation $conversationId")
        }
    }

    override fun updateJoinInfo(
        conversationId: String, userDid: String, joinMethod: String, joinEpoch: ULong,
    ) = runBlocking {
        assertNotMain()
        // Graft item 8: writes joinEpoch ONLY, matching iOS's `withJoinInfo`.
        // This used to write `epoch`, which the next sync tick overwrote — so
        // the join epoch never survived long enough to be read.
        conversationDao.updateJoinEpoch(conversationId, joinEpoch.toLong(), Date())
    }

    override fun getConversation(userDid: String, conversationId: String): FfiConversationView? =
        runBlocking {
            assertNotMain()
            conversationDao(userDid).getConversation(conversationId)?.toFfiView(memberDao(userDid))
        }

    override fun listConversations(userDid: String): List<FfiConversationView> = runBlocking {
        assertNotMain()
        conversationDao(userDid).getAllConversationsList(userDid).map { it.toFfiView(memberDao(userDid)) }
    }

    override fun deleteConversations(userDid: String, ids: List<String>) = runBlocking {
        assertNotMain()
        ids.forEach { conversationDao(userDid).deleteConversationById(it) }
    }

    override fun setConversationState(conversationId: String, state: String) = runBlocking {
        assertNotMain()
        val tenantDid = requireTenantConversation(conversationId).first
        if (state == "reset_pending") {
            // Graft item 6. This callback is a bare tag — it carries none of
            // the ResetPending authority tuple (new group id, generation,
            // notification instant). Persisting it wrote resetPending = 1 with
            // a NULL payload, which is precisely the partial ResetPending
            // storage.rs:141 says MUST NOT be produced, and which main's own
            // read validation then rejects — bricking the row. Rust never
            // fires it today (debug_assert at recovery.rs:1747), so this was a
            // loaded gun rather than a live bug.
            //
            // `markResetPending` is the only way reset authority is published.
            // Defer to it and leave the last committed state intact.
            Timber.d(
                "setConversationState($conversationId): reset tag ignored — " +
                    "authority is published by markResetPending only",
            )
            return@runBlocking
        }
        val updated = when (state) {
            "quarantined" -> conversationDao.setQuarantinedOrchestratorStateForUser(
                conversationId,
                tenantDid,
            )
            "initializing", "active", "fork_detected", "needs_rejoin", "failed", "device_removed", "closed" ->
                conversationDao.setSimpleOrchestratorStateForUser(
                    conversationID = conversationId,
                    userDID = tenantDid,
                    state = state,
                    needsRejoin = state == "needs_rejoin",
                    failed = state == "failed",
                )
            else -> storageFailure("Unknown or noncanonical conversation state")
        }
        if (updated != 1) storageFailure("Conversation owner changed during state persistence")
        Timber.d("Conversation $conversationId state persisted as $state")
    }

    override fun getConversationState(conversationId: String): FfiConversationState? = runBlocking {
        assertNotMain()
        val tenantDid = securityTenantDid()
        val anyConversation = conversationDao.getConversation(conversationId)
            ?: storageFailure("Conversation is unavailable for the authenticated MLS tenant")
        if (anyConversation.currentUserDID != tenantDid) {
            storageFailure("Conversation tenant mismatch")
        }
        val convo = anyConversation

        // Graft item 7: one validator for the whole tuple — presence, canonical
        // hex, the durable rejoin route, the state tag, and agreement with the
        // high-water mark.
        validateStoredResetTuple(convo)

        val hasQuarantineMetadata = convo.quarantineReasonTag != null ||
            convo.quarantineSinceMs != null || convo.quarantineSuspectedDids != null
        if (!convo.isQuarantined && hasQuarantineMetadata) {
            storageFailure("Inactive quarantine contains persisted quarantine metadata")
        }
        if (convo.isQuarantined &&
            (convo.quarantineReasonTag == null ||
                reasonTagToFfi(convo.quarantineReasonTag) == null ||
                convo.quarantineSinceMs == null)
        ) {
            storageFailure("quarantined is missing valid persisted metadata")
        }

        val storedState = convo.orchestratorState
        if (storedState != null && storedState !in CONVERSATION_STATE_TAGS) {
            storageFailure("Unknown persisted conversation state")
        }

        // Reset outranks quarantine (Josh's ruling 2a, 2026-08-15: a server
        // reset exits quarantine). A both-set row is the crash-window artifact
        // of the Rust runtime clearing quarantine in a separate storage call
        // after mark_reset_pending (recovery.rs, warning-only on failure) — it
        // is legal input here, not corruption, so the validations above leave
        // it alone and this projection heals it forward. The DAO writes now
        // clear quarantine atomically with reset authority, so this is the
        // backstop for rows wedged before that landed.
        when {
            convo.resetPending -> FfiConversationState(
                state = "reset_pending",
                newGroupId = convo.resetPendingTargetGroupId,
                resetGeneration = convo.resetPendingGeneration,
                notifiedAtMs = convo.pendingResetNotifiedAtMs,
                quarantineReason = null,
                quarantinedSinceMs = null,
            )
            convo.isQuarantined -> FfiConversationState(
                state = "quarantined",
                newGroupId = convo.resetPendingTargetGroupId,
                resetGeneration = convo.resetPendingGeneration,
                notifiedAtMs = convo.pendingResetNotifiedAtMs,
                quarantineReason = convo.quarantineReasonTag,
                quarantinedSinceMs = convo.quarantineSinceMs,
            )
            convo.unrecoverableLocal -> FfiConversationState(
                state = "failed",
                newGroupId = null,
                resetGeneration = null,
                notifiedAtMs = null,
                quarantineReason = null,
                quarantinedSinceMs = null,
            )
            convo.needsRejoin -> FfiConversationState(
                state = "needs_rejoin",
                newGroupId = null,
                resetGeneration = null,
                notifiedAtMs = null,
                quarantineReason = null,
                quarantinedSinceMs = null,
            )
            storedState != null -> FfiConversationState(
                state = storedState,
                newGroupId = null,
                resetGeneration = null,
                notifiedAtMs = null,
                quarantineReason = null,
                quarantinedSinceMs = null,
            )
            else -> null
        }
    }

    override fun markNeedsRejoin(conversationId: String) = runBlocking {
        assertNotMain()
        val tenantDid = requireTenantConversation(conversationId).first
        val updated = conversationDao.markNeedsRejoinForUser(conversationId, tenantDid)
        if (updated != 1) storageFailure("Conversation owner changed during rejoin persistence")
    }

    override fun needsRejoin(conversationId: String): Boolean = runBlocking {
        assertNotMain()
        requireTenantConversation(conversationId).second.needsRejoin
    }

    override fun clearRejoinFlag(conversationId: String) = runBlocking {
        assertNotMain()
        val tenantDid = requireTenantConversation(conversationId).first
        val updated = conversationDao.clearRejoinForUser(conversationId, tenantDid)
        if (updated != 1) storageFailure("Conversation owner changed during rejoin clear")
    }

    override fun markResetPending(
        conversationId: String,
        newGroupIdHex: String,
        resetGeneration: Int,
        notifiedAtMs: Long,
    ) = runBlocking {
        assertNotMain()
        val tenantDid = requireTenantConversation(conversationId).first
        validateResetPayload(newGroupIdHex, resetGeneration, notifiedAtMs)

        // Graft item 7: the read/compare/write below is only monotonic if it
        // is atomic. The DAO predicate narrows the race but cannot close it —
        // two callbacks that both read "no reset committed" can both match
        // shape 1 and the later writer wins on wall-clock order, not on
        // generation. The per-(tenant, conversation) mutex serializes them.
        resetCommitLock(tenantDid, conversationId).withLock {
            val current = requireTenantConversation(conversationId).second

            // Graft item 3: the DAO predicate rejects stale generations by not
            // matching, which makes `updated == 0` ambiguous — it means
            // "stale", "idempotent replay we already hold", "conflicting
            // payload", or "the row moved out from under us". Main collapsed
            // all four into a storageFailure, so a routine duplicate delivery
            // (both the global and per-convo WS subscriptions carry the same
            // reset) threw across the FFI boundary. Disambiguate.
            val committed = validateStoredResetTuple(current)
            if (committed != null && committed.second >= resetGeneration) {
                if (committed.second == resetGeneration &&
                    (committed.first != newGroupIdHex || committed.third != notifiedAtMs)
                ) {
                    storageFailure("Conflicting reset payload for committed generation")
                }
                Timber.d(
                    "markResetPending($conversationId): ignoring stale/idempotent reset at " +
                        "generation $resetGeneration (committed ${committed.second})",
                )
                return@withLock
            }
            if (committed == null && current.resetGeneration >= resetGeneration) {
                Timber.d(
                    "markResetPending($conversationId): ignoring already-adopted reset at " +
                        "generation $resetGeneration " +
                        "(high-water ${current.resetGeneration})",
                )
                return@withLock
            }

            // Called by Rust `handle_group_reset` when a server-initiated reset
            // lands. Publishes the full tuple, the durable rejoin route, and
            // the advertised generation in one statement so the next reconciler
            // tick observes the same gen and the polling-path auto-flag is
            // consistent with the SSE/handle_group_reset path.
            Timber.i(
                "markResetPending($conversationId): gen=$resetGeneration " +
                    "newGroupId=${newGroupIdHex.take(16)}…",
            )
            val updated = conversationDao.setResetPendingForUser(
                conversationID = conversationId,
                userDID = tenantDid,
                resetPendingTargetGroupId = newGroupIdHex,
                resetPendingGeneration = resetGeneration,
                pendingResetNotifiedAtMs = notifiedAtMs,
            )
            if (updated != 1) {
                // The lock covers this process; another process (or a direct
                // DAO caller) can still race. Re-read and classify: a row that
                // moved FORWARD, or landed exactly what we were about to
                // write, is a success for our purposes.
                val raced = requireTenantConversation(conversationId).second
                val racedTuple = validateStoredResetTuple(raced)
                when {
                    racedTuple != null && racedTuple.second > resetGeneration -> Unit
                    racedTuple != null &&
                        racedTuple.second == resetGeneration &&
                        racedTuple.first == newGroupIdHex &&
                        racedTuple.third == notifiedAtMs -> Unit
                    racedTuple != null && racedTuple.second == resetGeneration ->
                        storageFailure("Conflicting reset payload for committed generation")
                    racedTuple == null &&
                        raced.resetGeneration >= resetGeneration -> Unit
                    else -> storageFailure("Reset authority changed during persistence")
                }
            }
        }
    }

    fun clearResetPending(conversationId: String): Unit = runBlocking {
        assertNotMain()
        storageFailure("Payload-free clearResetPending callback is not permitted to retire reset authority")
    }

    override fun adoptResetPendingTarget(
        conversationId: String,
        expectedGeneration: Int,
        expectedOldTarget: String,
        authoritativeNewTarget: String,
    ): Boolean = runBlocking {
        assertNotMain()
        // Graft item 7: both targets are group ids destined for a CAS string
        // comparison, so both must be canonical before anything is read.
        validateResetPayload(expectedOldTarget, expectedGeneration, 0L)
        validateResetPayload(authoritativeNewTarget, expectedGeneration, 0L)
        val tenantDid = requireTenantConversation(conversationId).first
        resetCommitLock(tenantDid, conversationId).withLock {
            val current = requireTenantConversation(conversationId).second
            val tuple = validateStoredResetTuple(current) ?: return@withLock false
            if (tuple.second != expectedGeneration || tuple.first != expectedOldTarget) {
                return@withLock false
            }
            // CAS: the generation AND currently-staged target are both in the
            // UPDATE predicate, so a row that moved on returns false untouched.
            val updated = conversationDao.adoptResetPendingTargetForUser(
                conversationID = conversationId,
                userDID = tenantDid,
                expectedGeneration = expectedGeneration,
                expectedOldTarget = expectedOldTarget,
                authoritativeNewTarget = authoritativeNewTarget,
            )
            if (updated == 1) {
                Timber.i(
                    "adoptResetPendingTarget($conversationId): gen=$expectedGeneration " +
                        "${expectedOldTarget.take(16)}… → ${authoritativeNewTarget.take(16)}…",
                )
            }
            updated == 1
        }
    }

    override fun completeResetPending(
        conversationId: String,
        expectedGeneration: Int,
        expectedNewGroupIdHex: String,
        landedEpoch: ULong,
    ): Boolean = runBlocking {
        assertNotMain()
        validateResetPayload(expectedNewGroupIdHex, expectedGeneration, 0L)
        if (landedEpoch > Long.MAX_VALUE.toULong()) {
            storageFailure("reset_pending landed epoch exceeds Room integer range")
        }
        val tenantDid = requireTenantConversation(conversationId).first
        val newGroupId = hexToBytesOrNull(expectedNewGroupIdHex)
            ?: storageFailure("completeResetPending target is not valid hex")
        resetCommitLock(tenantDid, conversationId).withLock {
            val current = requireTenantConversation(conversationId).second
            val tuple = validateStoredResetTuple(current) ?: return@withLock false
            if (tuple.second != expectedGeneration || tuple.first != expectedNewGroupIdHex) {
                return@withLock false
            }
            val updated = conversationDao.completeResetPendingForUser(
                conversationID = conversationId,
                userDID = tenantDid,
                expectedGeneration = expectedGeneration,
                expectedNewGroupIdHex = expectedNewGroupIdHex,
                newGroupId = newGroupId,
                landedEpoch = landedEpoch.toLong(),
            )
            if (updated == 1) {
                Timber.i(
                    "completeResetPending($conversationId): gen=$expectedGeneration " +
                        "→ ${expectedNewGroupIdHex.take(16)}… epoch=$landedEpoch",
                )
            }
            updated == 1
        }
    }

    override fun completeAccountExit(
        conversationId: String,
        expectedGroupIdHex: String,
        expectedResetGeneration: Int?,
        terminalEpoch: ULong,
        terminalState: String,
    ): Boolean = runBlocking {
        assertNotMain()
        if (!ConversationIdentity.isCanonicalStableID(conversationId)) {
            storageFailure("Account exit requires a canonical conversation UUIDv4")
        }
        if (expectedGroupIdHex.length != 64 ||
            (expectedResetGeneration != null && expectedResetGeneration <= 0)
        ) {
            storageFailure("Account exit requires a 32-byte group and positive reset generation")
        }
        validateResetPayload(expectedGroupIdHex, expectedResetGeneration ?: 0, 0L)
        if (terminalState != "closed" && terminalState != "device_removed") {
            storageFailure("Account exit requires a terminal conversation state")
        }
        if (terminalEpoch > 9_007_199_254_740_991uL) {
            storageFailure("Account exit epoch exceeds the canonical integer range")
        }
        val tenantDid = requireTenantConversation(conversationId).first
        resetCommitLock(tenantDid, conversationId).withLock {
            val (currentTenant, current) = requireTenantConversation(conversationId)
            if (currentTenant != tenantDid) storageFailure("Account exit tenant changed")
            validateStoredResetTuple(current)
            if (current.orchestratorState != null && current.orchestratorState !in CONVERSATION_STATE_TAGS) {
                storageFailure("Account exit found an unknown conversation state")
            }
            val predecessor = ConversationIdentity.canonicalizeStoredGroupID(current.groupId)
                ?: storageFailure("Account exit found an invalid stored group id")
            conversationDao.completeAccountExitForUser(
                conversationID = conversationId,
                userDID = tenantDid,
                expectedStoredGroupId = current.groupId,
                expectedStoredEpoch = current.epoch,
                predecessorGroupId = predecessor,
                expectedGroupIdHex = expectedGroupIdHex,
                terminalGroupId = ConversationIdentity.decodeCanonicalGroupID(expectedGroupIdHex)!!,
                expectedResetGeneration = expectedResetGeneration,
                terminalEpoch = terminalEpoch.toLong(),
                terminalState = terminalState,
            )
        }
    }

    override fun clearResetPendingForDelete(
        conversationId: String,
        expectedGeneration: Int,
    ): Boolean = runBlocking {
        assertNotMain()
        if (expectedGeneration < 0) {
            storageFailure("reset_pending generation cannot be negative")
        }
        val tenantDid = requireTenantConversation(conversationId).first
        resetCommitLock(tenantDid, conversationId).withLock {
            val current = requireTenantConversation(conversationId).second
            val tuple = validateStoredResetTuple(current) ?: return@withLock false
            if (tuple.second != expectedGeneration) return@withLock false
            conversationDao.clearResetPendingForDeleteForUser(
                conversationID = conversationId,
                userDID = tenantDid,
                expectedGeneration = expectedGeneration,
            ) == 1
        }
    }

    private fun hexToBytesOrNull(hex: String): ByteArray? {
        if (hex.length % 2 != 0 || hex.isEmpty()) return null
        return try {
            hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        } catch (_: NumberFormatException) {
            null
        }
    }

    // ── Layer 3 quarantine (storage seam) ───────────────────────────────
    // The Rust orchestrator now persists quarantine through the storage
    // callback (not just the OrchestratorEventCallback path). Both write the
    // same `conversations` columns; getConversationState rehydrates from them.

    override fun markQuarantined(
        conversationId: String,
        reasonTag: String,
        sinceMs: Long,
    ) = runBlocking {
        assertNotMain()
        if (reasonTagToFfi(reasonTag) == null) storageFailure("Unknown quarantine reason")
        val tenantDid = requireTenantConversation(conversationId).first
        Timber.w("markQuarantined($conversationId): reason=$reasonTag sinceMs=$sinceMs")
        val updated = conversationDao.setQuarantinedForUser(
            conversationID = conversationId,
            userDID = tenantDid,
            reasonTag = reasonTag,
            sinceMs = sinceMs,
        )
        if (updated != 1) storageFailure("Quarantine owner changed during persistence")
    }

    override fun clearQuarantine(conversationId: String) = runBlocking {
        assertNotMain()
        val tenantDid = requireTenantConversation(conversationId).first
        if (conversationDao.clearQuarantinedForUser(conversationId, tenantDid) != 1) {
            storageFailure("Quarantine owner changed during clear")
        }
    }

    // ── RecoveryTracker persistence (WS-5.4, invariant E7) ──────────────
    // Durable write-through for the Rust orchestrator's rejoin backoff so an
    // app restart cannot reset MAX_REJOIN_ATTEMPTS / MIN_REJOIN_INTERVAL.
    // Same Room/SQLCipher layer as the reset-pending flags above.

    override fun getRecoveryState(): FfiPersistedRecoveryState = runBlocking {
        assertNotMain()
        val owner = securityTenantDid()
        val entries = recoveryStateDao.getAllBackoffs(owner).map { row ->
            FfiPersistedRecoveryBackoff(
                conversationId = row.conversationId,
                failedRejoinCount = row.failedRejoinCount.toUInt(),
                lastAttemptAtMs = row.lastAttemptAtMs,
                quarantinedUntilMs = row.quarantinedUntilMs,
            )
        }
        FfiPersistedRecoveryState(
            entries = entries,
            lastGlobalRejoinAttemptAtMs = recoveryStateDao.getLastGlobalRejoinAttemptAtMs(owner),
        )
    }

    override fun setRecoveryBackoff(entry: FfiPersistedRecoveryBackoff) = runBlocking {
        assertNotMain()
        val owner = validateTenantConversationAccess(entry.conversationId)
        recoveryStateDao.upsertBackoff(
            RecoveryBackoffEntity(
                ownerUserDID = owner,
                conversationId = entry.conversationId,
                failedRejoinCount = entry.failedRejoinCount.toInt(),
                lastAttemptAtMs = entry.lastAttemptAtMs,
                quarantinedUntilMs = entry.quarantinedUntilMs,
            )
        )
    }

    override fun clearRecoveryBackoff(conversationId: String) = runBlocking {
        assertNotMain()
        val owner = validateTenantConversationAccess(conversationId)
        recoveryStateDao.clearBackoff(owner, conversationId)
        Unit
    }

    override fun setLastGlobalRejoinAttemptAt(atMs: Long) = runBlocking {
        assertNotMain()
        val owner = securityTenantDid()
        recoveryStateDao.upsertGlobalState(
            RecoveryGlobalStateEntity(
                ownerUserDID = owner,
                lastGlobalRejoinAttemptAtMs = atMs,
            )
        )
    }

    // ── Pending local deletes (WS-5.3 crash-safe force_delete_local) ────

    override fun markPendingLocalDelete(
        conversationId: String,
        groupIdHex: String?,
    ) = runBlocking {
        assertNotMain()
        val owner = validateTenantConversationAccess(conversationId)
        recoveryStateDao.upsertPendingLocalDelete(
            PendingLocalDeleteEntity(
                ownerUserDID = owner,
                conversationId = conversationId,
                groupIdHex = groupIdHex,
            )
        )
    }

    override fun clearPendingLocalDelete(conversationId: String) = runBlocking {
        assertNotMain()
        val owner = validateTenantConversationAccess(conversationId)
        recoveryStateDao.clearPendingLocalDelete(owner, conversationId)
        Unit
    }

    override fun listPendingLocalDeletes(): List<FfiPendingLocalDelete> = runBlocking {
        assertNotMain()
        val owner = securityTenantDid()
        recoveryStateDao.listPendingLocalDeletes(owner).map { row ->
            FfiPendingLocalDelete(
                conversationId = row.conversationId,
                groupIdHex = row.groupIdHex,
            )
        }
    }

    override fun storeMessage(message: FfiMessage) = runBlocking {
        assertNotMain()

        // Field-level encryption (Task 14): persist message text as
        // payload_encrypted + entry_hmac instead of cleartext `plaintext`.
        // The content root key was loaded into MlsContext during
        // MLSClient.ensureContext; encrypt failures fall back to the
        // legacy plaintext column so we never lose a delivered message,
        // but we log loudly so dev/staging catches the regression.
        val systemMessageType = mlsSystemMessageKeyFromPayloadJson(message.payloadJson)
            ?: mlsSystemMessageKeyFromText(message.text)
        val plaintextBytes = message.text.toByteArray(Charsets.UTF_8)
        val ctx = runCatching { mlsClientProvider.get().getContext() }.getOrNull()

        var encryptedWire: ByteArray? = null
        var entryHmac: ByteArray? = null
        var keepLegacyPlaintext: String? = null

        if (systemMessageType != null) {
            keepLegacyPlaintext = message.text
        } else if (ctx != null && plaintextBytes.isNotEmpty()) {
            try {
                encryptedWire = ctx.encryptMessagePayload(message.conversationId, plaintextBytes)
                val prevHmac = messageDao.findLastHmac(
                    ownerUserDID = securityTenantDid(),
                    cryptoBindingConversationID = message.conversationId,
                )
                entryHmac = ctx.computeMessageHmac(
                    conversationId = message.conversationId,
                    prevHmac = prevHmac,
                    messageId = message.id,
                    payloadWire = encryptedWire,
                )
            } catch (t: Throwable) {
                Timber.w(t, "storeMessage(${message.id}): field-encrypt failed, falling back to legacy plaintext")
                encryptedWire = null
                entryHmac = null
                keepLegacyPlaintext = message.text
            }
        } else {
            // No context (shouldn't happen post-ensureContext) or empty body —
            // keep behavior identical to pre-encryption code.
            if (ctx == null) {
                Timber.w("storeMessage(${message.id}): MlsContext unavailable, storing plaintext (legacy fallback)")
            }
            keepLegacyPlaintext = message.text
        }

        val messageDate = parseMessageTimestamp(message.timestamp)
        messageDao.insertMessage(
            MessageEntity(
                messageID = message.id,
                currentUserDID = sessionManager.getSession()?.did ?: "",
                conversationID = message.conversationId,
                senderDID = message.senderDid,
                plaintext = keepLegacyPlaintext,
                contentType = if (systemMessageType != null) "system" else "text",
                sentAt = messageDate,
                epoch = message.epoch.toLong(),
                sequenceNumber = message.sequenceNumber.toLong(),
                isSent = message.isOwn,
                isDelivered = true,
                systemMessageType = systemMessageType,
                payloadEncrypted = encryptedWire,
                entryHmac = entryHmac,
                payloadKeyVersion = if (encryptedWire != null) 1 else null,
            )
        )
        conversationDao.updateLastMessageAt(message.conversationId, messageDate, Date())
    }

    private fun parseMessageTimestamp(raw: String?): Date {
        if (raw.isNullOrBlank()) return Date()
        return runCatching { Date.from(Instant.parse(raw)) }.getOrNull()
            ?: raw.toLongOrNull()?.let { Date(it) }
            ?: Date()
    }

    override fun getMessages(
        conversationId: String, limit: UInt, beforeSequence: ULong?,
    ): List<FfiMessage> = runBlocking {
        assertNotMain()
        // Resolve MlsContext once for the batch; decryption of payload_encrypted
        // happens lazily per row (see toFfiMessage). If unavailable, rows fall
        // back to the legacy `plaintext` column (pre-v13 / encryption-disabled
        // paths).
        val ctx = runCatching { mlsClientProvider.get().getContext() }.getOrNull()
        messageDao.getMessagesPaged(conversationId, limit.toInt(), 0)
            .map { it.toFfiMessage(ctx) }
    }

    override fun messageExists(messageId: String): Boolean = runBlocking {
        assertNotMain()
        messageDao.messageExists(messageId)
    }

    // ── Pending-message protection (storage seam) ───────────────────────
    // Orchestrator-owned outbound pending-message tracking, keyed by messageId.
    // Shares the pending_messages table with the content-hash self-dedup path
    // (MLSMessageProcessor). The FFI seam carries no plaintext to hash, so rows
    // written here store an empty hash — dedup on these rows is messageId-based.

    override fun storePendingMessage(conversationId: String, messageId: String) = runBlocking {
        assertNotMain()
        val tenantDid = requireTenantConversation(conversationId).first
        pendingMessageDao.insert(
            PendingMessageEntity(
                messageId = pendingRecordId(tenantDid, messageId),
                conversationId = conversationId,
                plaintextHash = "",
                // Generic content-dedup expiry must never delete a protected
                // orchestrator row while a security transition is in flight.
                createdAt = Long.MAX_VALUE,
            )
        )
    }

    override fun removePendingMessage(messageId: String): Boolean = runBlocking {
        assertNotMain()
        // Mirrors the Rust reference backend: return whether the id was present.
        val scopedId = pendingRecordId(securityTenantDid(), messageId)
        val existed = pendingMessageDao.exists(scopedId)
        if (existed) pendingMessageDao.delete(scopedId)
        existed
    }

    // ── Sequencer receipts (WS-3 / ADR-009 D8 storage seam) ─────────────
    // Durable receipt history so stage-1 sequencer-equivocation detection
    // survives restart. See SequencerReceiptEntity for the composite-key
    // rationale (distinct commit hashes at one (convo, epoch) must coexist).

    override fun storeSequencerReceipt(receipt: FfiSequencerReceipt) = runBlocking {
        assertNotMain()
        val tenantDid = requireTenantConversation(receipt.convoId).first
        val durableReceipt = SequencerReceiptEntity(
            tenantKey = securityTenantKey(tenantDid),
            convoId = receipt.convoId,
            epoch = receipt.epoch,
            sequencerTerm = receipt.sequencerTerm.toLong(),
            commitHash = receipt.commitHash,
            sequencerDid = receipt.sequencerDid,
            issuedAt = receipt.issuedAt,
            signature = receipt.signature,
        )
        val inserted = sequencerReceiptDao.insertIgnore(durableReceipt)
        if (inserted != -1L) return@runBlocking

        val existing = sequencerReceiptDao.getExact(
            tenantKey = durableReceipt.tenantKey,
            convoId = durableReceipt.convoId,
            epoch = durableReceipt.epoch,
            sequencerTerm = durableReceipt.sequencerTerm,
            commitHash = durableReceipt.commitHash,
        ) ?: storageFailure("Sequencer receipt conflict disappeared during persistence")
        if (existing.sequencerDid != durableReceipt.sequencerDid ||
            existing.issuedAt != durableReceipt.issuedAt ||
            !existing.signature.contentEquals(durableReceipt.signature)
        ) {
            storageFailure("Sequencer receipt replay conflicts with authenticated signed content")
        }
    }

    override fun getSequencerReceipts(
        conversationId: String,
        sinceEpoch: Int?,
    ): List<FfiSequencerReceipt> = runBlocking {
        assertNotMain()
        val tenantDid = requireTenantConversation(conversationId).first
        sequencerReceiptDao.getByConvo(
            securityTenantKey(tenantDid),
            conversationId,
            sinceEpoch,
        ).map { row ->
            FfiSequencerReceipt(
                convoId = row.convoId,
                epoch = row.epoch,
                sequencerTerm = row.sequencerTerm.toULong(),
                commitHash = row.commitHash,
                sequencerDid = row.sequencerDid,
                issuedAt = row.issuedAt,
                signature = row.signature,
            )
        }
    }

    override fun clearSequencerReceipts(conversationId: String) = runBlocking {
        assertNotMain()
        val tenantDid = requireTenantConversation(conversationId).first
        sequencerReceiptDao.deleteByConvo(securityTenantKey(tenantDid), conversationId)
    }

    override fun getSyncCursor(userDid: String): FfiSyncCursor {
        assertNotMain()
        return FfiSyncCursor(conversationsCursor = null, messagesCursor = null)
    }

    override fun setSyncCursor(userDid: String, cursor: FfiSyncCursor) {
        assertNotMain()
        // Persisted via conversation lastSyncedSeq, not a global cursor
    }

    override fun setGroupState(state: FfiGroupState) = runBlocking {
        assertNotMain()
        val existing = conversationDao.getConversation(state.conversationId)
        if (existing != null) {
            conversationDao.updateEpoch(state.conversationId, state.epoch.toLong(), Date())
        }
    }

    override fun getGroupState(groupId: String): FfiGroupState? = runBlocking {
        assertNotMain()
        conversationDao.getConversationByGroupId(groupIdFromFfi(groupId))?.let { conv ->
            FfiGroupState(
                groupId = groupId,
                conversationId = conv.conversationID,
                epoch = conv.epoch.toULong(),
                members = memberDao.getActiveMembersList(conv.conversationID).map { it.did },
            )
        }
    }

    override fun deleteGroupState(groupId: String) = runBlocking {
        assertNotMain()
        conversationDao.getConversationByGroupId(groupIdFromFfi(groupId))?.let {
            conversationDao.deleteConversationById(it.conversationID)
        }
        Unit
    }

    // ── OrchestratorApiCallback ─────────────────────────────────────────
    // Wired to the petrel-kotlin ATProtoClient via the blue.catbird.chat
    // lexicon endpoints.

    override fun isAuthenticatedAs(did: String): Boolean {
        assertNotMain()
        return sessionManager.getSession()?.did == did
    }

    override fun currentDid(): String? {
        assertNotMain()
        return activeRevisions.keys().toList().firstOrNull() ?: sessionManager.getSession()?.did
    }

    fun currentDeviceUuidOrNull(): String? {
        val userDid = currentDid() ?: return null
        return credentialStore.getDeviceUuid(userDid, sessionRevision = activeRevision(userDid))?.takeIf { it.isNotBlank() }
    }
    override fun submitPreparedRequest(
        method: String,
        nsid: String,
        body: ByteArray?,
        query: ByteArray?,
    ): FfiGatewayResponse = runBlocking {
        assertNotMain()
        val endpoint = nsid.removePrefix("/").removePrefix("xrpc/")
        val userDid = currentDid()
        val deviceId = userDid?.let { credentialStore.getDeviceUuid(it, sessionRevision = activeRevision(it)) }

        try {
            val queryParamsMap: Map<String, String>? = if (query != null && query.isNotEmpty()) {
                val queryStr = query.toString(Charsets.UTF_8)
                queryStr.split("&").mapNotNull { pair ->
                    val parts = pair.split("=", limit = 2)
                    if (parts.isNotEmpty() && parts[0].isNotBlank()) {
                        parts[0] to (if (parts.size > 1) parts[1] else "")
                    } else null
                }.toMap()
            } else null

            val headersMap = buildMap<String, String> {
                if (endpoint.startsWith("blue.catbird.chat")) {
                    put("atproto-proxy", "did:web:chat.catbird.blue#atproto_mls")
                }
                if (!deviceId.isNullOrBlank()) {
                    put(ChatWireContract.DEVICE_ID_HEADER, deviceId)
                }
                put("Accept", "*/*")
                if (body != null && body.isNotEmpty()) {
                    put("Content-Type", "application/json")
                }
            }

            val response = atProtoClient.networkService.performRequest<ByteArray>(
                method = method.uppercase(),
                endpoint = endpoint,
                queryParams = queryParamsMap,
                headers = headersMap,
                body = body,
            )

            val status = response.responseCode.toUShort()
            val responseBytes = response.data
                ?: response.errorBody?.toByteArray(Charsets.UTF_8)
                ?: ByteArray(0)

            FfiGatewayResponse(
                status = status,
                contentType = "application/json",
                body = responseBytes,
            )
        } catch (e: Throwable) {
            Timber.e(e, "submitPreparedRequest failed for $method $endpoint")
            throw OrchestratorBridgeException.ServerException(
                503u,
                e.message ?: "Network transport error",
            )
        }
    }

    override fun getConversations(limit: UInt, cursor: String?): FfiConversationListPage = runBlocking {
        val inventory = inventoryState
        assertNotMain()
        val myDid = currentDid()
        val actorDeviceId = currentDeviceUuidOrNull() ?: ""
        val response = atProtoClient.blue.catbird.chat.getConversations(
            BlueCatbirdChatGetConversationsParameters(
                actorDeviceId = actorDeviceId,
                limit = limit.toInt(),
                pageCursor = cursor,
            )
        )
        val output = response.data
            ?: run {
                Timber.e("getConversations failed: HTTP ${response.responseCode} body=${response.errorBody}")
                throw OrchestratorBridgeException.ServerException(
                    (if (response.responseCode > 0) response.responseCode else 503).toUShort(),
                    response.errorBody ?: "Failed to fetch conversations",
                )
            }

        if (inventory !== inventoryState || myDid != currentDid()) {
            storageFailure("Account changed during conversation inventory request")
        }
        output.inventorySessionId.takeIf { it.isNotBlank() }?.let {
            inventory.sessionId = it
        }

        Timber.i(
            "getConversations: returned ${output.items.size} items (cursor=${output.nextPageCursor})"
        )

        val activeStates = output.items.mapNotNull {
            (it as? BlueCatbirdChatDefsConversationInventoryItem.ConversationInventoryState)?.value?.state
        }

        activeStates.forEach { convo ->
            val isPendingForMe = myDid != null && convo.participants.any {
                it.userDid.toString() == myDid &&
                    it.status == BlueCatbirdChatDefsDefsParticipantStatus.value_pending
            }
            if (isPendingForMe) {
                inventory.pendingInvitations.add(convo.coordinates.conversationId)
            } else {
                inventory.pendingInvitations.remove(convo.coordinates.conversationId)
            }
            upsertConversationFromServerInitial(convo, myDid)
        }

        val uniqueUserDids = activeStates
            .flatMap { it.participants.map { p -> p.userDid.toString() } }
            .distinct()
        if (uniqueUserDids.isNotEmpty()) {
            Timber.d("getConversations: hydrating ${uniqueUserDids.size} unique profiles")
            profileRepository.fetchProfiles(uniqueUserDids)
        }

        activeStates.forEach { convo ->
            finalizeConversationDisplay(convo, myDid)
        }

        val ffiConvos = activeStates.map { convo ->
            val localDisplay = myDid?.let { did ->
                conversationDao.getConversationForUser(convo.coordinates.conversationId, did)?.toFfiView(memberDao)
            }
            convo.toCanonicalFfiView(localDisplay)
        }
        FfiConversationListPage(conversations = ffiConvos, cursor = output.nextPageCursor)
    }

    override fun getMessages(
        convoId: String,
        cursor: String?,
        limit: UInt,
        messageType: String?,
        fromEpoch: UInt?,
        toEpoch: UInt?,
    ): FfiMessagesPage = runBlocking {
        assertNotMain()
        val afterSeq = cursor?.toIntOrNull() ?: 0
        val actorDeviceId = currentDeviceUuidOrNull() ?: ""
        val response = atProtoClient.blue.catbird.chat.getEntries(
            BlueCatbirdChatGetEntriesParameters(
                actorDeviceId = actorDeviceId,
                conversationId = convoId,
                afterSeq = afterSeq,
                limit = limit.toInt(),
            )
        )
        val output = response.data
            ?: run {
                Timber.e("getEntries failed: HTTP ${response.responseCode} body=${response.errorBody}")
                throw OrchestratorBridgeException.ServerException(
                    (if (response.responseCode > 0) response.responseCode else 503).toUShort(),
                    response.errorBody ?: "Failed to fetch entries",
                )
            }
        val envelopes = output.entries.mapNotNull { entry ->
            canonicalIncomingEnvelope(entry, convoId)
        }
        val returnedCursor = if (output.hasMore) output.nextAfterSeq.toString() else null
        FfiMessagesPage(envelopes = envelopes, cursor = returnedCursor)
    }

    override fun getKeyPackages(actorDeviceId: String, dids: List<String>): List<FfiKeyPackageRef> = runBlocking {
        assertNotMain()
        if (dids.isEmpty()) return@runBlocking emptyList()
        val response = atProtoClient.blue.catbird.chat.getDevices(
            BlueCatbirdChatGetDevicesParameters(
                actorDeviceId = actorDeviceId,
                userDids = dids.map { DID.parse(it) },
            )
        )
        val output = response.data
        if (output == null) {
            Timber.e("getDevices failed: HTTP ${response.responseCode} body=${response.errorBody}")
            return@runBlocking emptyList()
        }
        output.devices.map { dev ->
            FfiKeyPackageRef(
                did = dev.userDid.toString(),
                keyPackageData = byteArrayOf(),
                hash = dev.keyId,
                cipherSuite = DEFAULT_CIPHER_SUITE,
            )
        }
    }

    override fun getKeyPackageStats(): FfiKeyPackageStats = runBlocking {
        assertNotMain()
        val actorDeviceId = currentDeviceUuidOrNull() ?: ""
        val response = atProtoClient.blue.catbird.chat.getOwnDevices(
            BlueCatbirdChatGetOwnDevicesParameters(actorDeviceId = actorDeviceId)
        )
        val output = response.data
            ?: run {
                Timber.w("getOwnDevices failed: HTTP ${response.responseCode} body=${response.errorBody}")
                throw OrchestratorBridgeException.ServerException(
                    (if (response.responseCode > 0) response.responseCode else 503).toUShort(),
                    response.errorBody ?: "Failed to get key package stats",
                )
            }
        val currentDevice = output.items.firstOrNull { it.device.deviceId.toString() == currentDeviceUuidOrNull() }
        val count = currentDevice?.device?.availablePackageCount ?: 0
        FfiKeyPackageStats(
            available = count.toUInt(),
            total = count.toUInt(),
        )
    }

    override fun syncKeyPackages(
        localHashes: List<String>, deviceId: String,
    ): FfiKeyPackageSyncResult = runBlocking {
        assertNotMain()
        FfiKeyPackageSyncResult(orphanedCount = 0u, deletedCount = 0u)
    }

    override fun listDevices(actorDeviceId: String): List<FfiDeviceInfo> = runBlocking {
        assertNotMain()
        val response = atProtoClient.blue.catbird.chat.getOwnDevices(
            BlueCatbirdChatGetOwnDevicesParameters(actorDeviceId = actorDeviceId)
        )
        val output = response.data
            ?: run {
                Timber.e("getOwnDevices failed: HTTP ${response.responseCode} body=${response.errorBody}")
                throw OrchestratorBridgeException.ServerException(
                    (if (response.responseCode > 0) response.responseCode else 503).toUShort(),
                    response.errorBody ?: "Failed to list devices",
                )
            }
        val userDid = currentDid() ?: ""
        output.items.map { ownDevice ->
            val dev = ownDevice.device
            FfiDeviceInfo(
                deviceId = dev.deviceId.toString(),
                mlsDid = userDid,
                deviceUuid = dev.deviceId.toString(),
                createdAt = dev.createdAt.toString(),
                keyId = dev.keyId.toString(),
                signaturePublicKey = dev.signaturePublicKey.data,
                authGeneration = dev.authGeneration.toLong(),
                status = dev.status.name.removePrefix("value_"),
                availablePackageCount = dev.availablePackageCount.toUInt(),
                reservedPackageCount = dev.reservedPackageCount.toUInt(),
            )
        }
    }

    override fun getGroupInfo(convoId: String): ByteArray = runBlocking {
        assertNotMain()
        val actorDeviceId = currentDeviceUuidOrNull() ?: ""
        val response = atProtoClient.blue.catbird.chat.getConversationState(
            BlueCatbirdChatGetConversationStateParameters(
                actorDeviceId = actorDeviceId,
                conversationId = convoId,
            )
        )
        val groupInfo = response.data?.state?.coordinates?.groupContextHash?.data ?: byteArrayOf()
        requireGroupInfoBytes(
            convoId = convoId,
            responseCode = response.responseCode,
            errorBody = response.errorBody,
            groupInfoBytes = groupInfo,
        )
    }

    override fun getWelcome(convoId: String): ByteArray = runBlocking {
        val inventory = inventoryState
        assertNotMain()
        val actorDeviceId = currentDeviceUuidOrNull() ?: ""

        // Single Owner Policy: The subscription client is the sole owner of the inventory session.
        // Re-use its active session or acquire through it. Do NOT call getConversations(limit=1)
        // as a fallback because that creates/rotates a server session and invalidates the event stream.
        val subClient = runCatching { subscriptionClientProvider?.get() }.getOrNull()
        var sessionId = subClient?.currentSessionId?.takeIf { it.isNotBlank() && it != convoId }
            ?: inventory.sessionId?.takeIf { it.isNotBlank() && it != convoId }

        if (sessionId.isNullOrBlank() && subClient != null) {
            sessionId = runCatching {
                subClient.getOrAcquireInventorySessionId()
            }.getOrNull()?.takeIf { it.isNotBlank() && it != convoId }
            if (sessionId != null) {
                inventory.sessionId = sessionId
            }
        }

        // If no valid session is available from the single owner, fail with an ephemeral 404
        // so the sync loop will re-attempt on the next tick without corrupting session state.
        if (sessionId.isNullOrBlank()) {
            Timber.i(
                "getWelcome($convoId): no valid inventory session capability available from subscription client — treating as ephemeral 404",
            )
            throw OrchestratorBridgeException.ServerException(
                404u,
                "No valid inventory session available for convo $convoId",
            )
        }

        val response = atProtoClient.blue.catbird.chat.getPendingWelcomes(
            BlueCatbirdChatGetPendingWelcomesParameters(
                actorDeviceId = actorDeviceId,
                inventorySessionId = sessionId,
                limit = 50,
            )
        )

        val code = response.responseCode
        if (code != 200) {
            Timber.w(
                "getWelcome($convoId): HTTP $code — signalling ServerException to orchestrator",
            )
            throw OrchestratorBridgeException.ServerException(
                code.toUShort(),
                response.errorBody ?: "",
            )
        }

        val items = response.data?.items
        val matchingItem = items?.firstOrNull { item ->
            when (item) {
                is BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.WelcomeView ->
                    runCatching { item.value.conversationId.toString().equals(convoId, ignoreCase = true) }.getOrDefault(false)
                is BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.DirectRequestWelcomeView ->
                    runCatching { item.value.conversationId.toString().equals(convoId, ignoreCase = true) }.getOrDefault(false)
                else -> false
            }
        } ?: items?.firstOrNull()

        val welcomeBytes = when (matchingItem) {
            is BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.WelcomeView ->
                matchingItem.value.opaqueWelcome.data
            is BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.DirectRequestWelcomeView ->
                matchingItem.value.opaqueWelcome.data
            is BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.Unexpected,
            null -> null
        }
        if (welcomeBytes == null || welcomeBytes.isEmpty()) {
            Timber.i(
                "getWelcome($convoId): no pending Welcome (server returned empty) — treating as 404",
            )
            throw OrchestratorBridgeException.ServerException(
                404u,
                "No welcome available for convo $convoId",
            )
        }

        Timber.i(
            "getWelcome($convoId): fetched ${welcomeBytes.size} byte Welcome from server",
        )
        welcomeBytes
    }

    override fun getDeliveryStatus(
        convoId: String,
        messageIds: List<String>,
    ): List<FfiDeliveryStatusPair> {
        assertNotMain()
        return emptyList()
    }

    override fun getGroupMetadataBlob(
        convoId: String,
        groupIdHex: String,
        blobLocator: String,
    ): ByteArray = runBlocking {
        assertNotMain()
        val actorDeviceId = currentDeviceUuidOrNull() ?: ""
        val response = try {
            atProtoClient.blue.catbird.chat.getBlob(
                BlueCatbirdChatGetBlobParameters(
                    actorDeviceId = actorDeviceId,
                    blobId = blobLocator,
                )
            )
        } catch (e: Throwable) {
            Timber.e(
                e,
                "getGroupMetadataBlob($convoId, locator=${blobLocator.take(8)}…) threw during HTTP call",
            )
            throw e
        }

        val bytes = response.data?.data
        if (bytes == null) {
            val code = response.responseCode
            Timber.w(
                "getGroupMetadataBlob($convoId, locator=${blobLocator.take(8)}…): " +
                    "HTTP $code body=${response.errorBody}",
            )
            throw OrchestratorBridgeException.ServerException(
                (if (code == 200) 404 else code).toUShort(),
                response.errorBody ?: "",
            )
        }
        bytes
    }

    override fun storeSigningKey(userDid: String, keyData: ByteArray) {
        assertNotMain()
        val revision = activeRevision(userDid)
        credentialStore.storeSigningKey(userDid, keyData, sessionRevision = revision)
        val publicKey = runCatching { mlsClientProvider.get().getContext().identityPublicKey(userDid) }.getOrNull()
        if (publicKey?.size == 32) {
            credentialStore.storeSigningPublicKey(userDid, publicKey, sessionRevision = revision)
        }
    }

    override fun getSigningKey(userDid: String): ByteArray? {
        assertNotMain()
        return credentialStore.getSigningKey(userDid, sessionRevision = activeRevision(userDid))
    }

    /**
     * Sign the exact transcript while the initialized Rust MLS context retains
     * the private key. Only public/signature/binding metadata crosses FFI;
     * serialized key material is never returned from this callback.
     */
    override fun signCleanChatTranscript(
        userDid: String,
        transcript: ByteArray,
        keyId: String,
    ): CleanChatSigningAuthorityFfi? {
        assertNotMain()
        val revision = activeRevision(userDid)
        val publicKey = credentialStore.getSigningPublicKey(userDid, sessionRevision = revision)
            ?: runCatching {
                val context = mlsClientProvider.get().getContext()
                runCatching { context.identityPublicKey(userDid) }.getOrNull()
                    ?: credentialStore.getServerDeviceId(userDid, sessionRevision = revision)?.let { devId ->
                        runCatching { context.identityPublicKey("$userDid#$devId") }.getOrNull()
                    }
            }.getOrNull()?.also { if (it.size == 32) credentialStore.storeSigningPublicKey(userDid, it, sessionRevision = revision) }

        return buildCleanChatSigningAuthority(
            authenticatedDid = sessionManager.getSession()?.did,
            userDid = userDid,
            transcript = transcript,
            keyId = keyId,
            binding = credentialStore.getDeviceAuthBinding(userDid),
            authGeneration = credentialStore.getServerAuthGeneration(userDid, sessionRevision = revision),
            publicKey = publicKey,
            sign = { did, bytes ->
                mlsClientProvider.get().getContext().signWithIdentityKey(did, bytes)
            },
        )
    }

    override fun deleteSigningKey(userDid: String) {
        assertNotMain()
        credentialStore.deleteSigningKey(userDid, sessionRevision = activeRevision(userDid))
    }

    override fun storeMlsDid(userDid: String, mlsDid: String) {
        assertNotMain()
        credentialStore.storeMlsDid(userDid, mlsDid, sessionRevision = activeRevision(userDid))
    }

    override fun getMlsDid(userDid: String): String? {
        assertNotMain()
        return credentialStore.getMlsDid(userDid, sessionRevision = activeRevision(userDid))
    }

    override fun storeDeviceUuid(userDid: String, uuid: String) {
        assertNotMain()
        credentialStore.storeOrchestratorDeviceId(userDid, uuid, sessionRevision = activeRevision(userDid))
    }

    override fun getDeviceUuid(userDid: String): String? {
        assertNotMain()
        return credentialStore.getDeviceUuid(userDid, sessionRevision = activeRevision(userDid))
    }

    override fun hasCredentials(userDid: String): Boolean {
        assertNotMain()
        return credentialStore.hasCredentials(userDid, sessionRevision = activeRevision(userDid))
    }

    override fun clearAll(userDid: String) {
        assertNotMain()
        credentialStore.clearAll(userDid, sessionRevision = activeRevision(userDid))
    }

    override fun getAuthorizedDeviceKeys(userDid: String): List<ByteArray>? {
        assertNotMain()
        return resolveAuthorizedDeviceKeysForFfi(authorizedDeviceKeyResolver, userDid)
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    private fun currentDeviceId(): String {
        val userDid = currentDid() ?: return ""
        return credentialStore.getDeviceUuid(userDid, sessionRevision = activeRevision(userDid)) ?: ""
    }

    private suspend fun upsertConversationFromServerInitial(
        convo: BlueCatbirdChatDefsConversationState,
        myDid: String?,
    ) {
        val userDid = myDid ?: return
        val conversationDao = conversationDao(userDid)
        val memberDao = memberDao(userDid)
        val existing = conversationDao.getConversation(convo.coordinates.conversationId)
        val groupIdBytes = convo.coordinates.groupId.data
        val serverResetGeneration = convo.coordinates.generation

        if (existing == null) {
            conversationDao.insertConversation(
                ConversationEntity(
                    conversationID = convo.coordinates.conversationId,
                    currentUserDID = userDid,
                    groupId = groupIdBytes,
                    epoch = convo.coordinates.epoch.toLong(),
                    title = null,
                    avatarURL = null,
                    createdAt = Date(),
                    updatedAt = Date(),
                    lastMessageAt = null,
                    description = null,
                    resetGeneration = serverResetGeneration,
                )
            )
        } else {
            val adoptingReset = serverResetGeneration > existing.resetGeneration
            val staleServerView = serverResetGeneration < existing.resetGeneration
            if (adoptingReset) {
                Timber.w(
                    "reset detected for ${convo.coordinates.conversationId}: " +
                        "gen ${existing.resetGeneration} → $serverResetGeneration",
                )
                val updated = conversationDao.setResetPendingForUser(
                    conversationID = convo.coordinates.conversationId,
                    userDID = userDid,
                    resetPendingTargetGroupId = MLSBlobCrypto.bytesToHex(groupIdBytes),
                    resetPendingGeneration = serverResetGeneration,
                    pendingResetNotifiedAtMs = System.currentTimeMillis(),
                )
                if (updated != 1) {
                    val raced = conversationDao.getConversationForUser(
                        convo.coordinates.conversationId,
                        userDid,
                    )
                    val alreadyAtOrBeyond = raced != null && (
                        (raced.resetPending &&
                            raced.resetPendingGeneration == serverResetGeneration &&
                            raced.resetPendingTargetGroupId == MLSBlobCrypto.bytesToHex(groupIdBytes)) ||
                            raced.resetGeneration >= serverResetGeneration
                        )
                    if (!alreadyAtOrBeyond) {
                        storageFailure("Server reset authority changed during persistence")
                    }
                }
            }

            if (adoptingReset || existing.resetPending || staleServerView) {
                conversationDao.updateConversationServerMetadata(
                    conversationID = convo.coordinates.conversationId,
                    userDID = userDid,
                    title = existing.title,
                    avatarURL = existing.avatarURL,
                    updatedAt = Date(),
                    lastMessageAt = existing.lastMessageAt,
                    description = existing.description,
                )
            } else {
                if (!existing.groupId.contentEquals(groupIdBytes)) {
                    storageFailure("Equal-generation server view conflicts with adopted MLS mapping")
                }
                val updated = conversationDao.updateConversationServerFieldsIfAuthorityUnchanged(
                    conversationID = convo.coordinates.conversationId,
                    userDID = userDid,
                    expectedGroupId = existing.groupId,
                    serverGroupId = groupIdBytes,
                    expectedResetGeneration = existing.resetGeneration,
                    epoch = convo.coordinates.epoch.toLong(),
                    title = existing.title,
                    avatarURL = existing.avatarURL,
                    updatedAt = Date(),
                    lastMessageAt = existing.lastMessageAt,
                    description = existing.description,
                )
                if (updated != 1) {
                    val raced = conversationDao.getConversationForUser(
                        convo.coordinates.conversationId,
                        userDid,
                    ) ?: storageFailure("Conversation owner changed during server sync")
                    if (raced.resetPending ||
                        raced.resetGeneration > existing.resetGeneration
                    ) {
                        conversationDao.updateConversationServerMetadata(
                            conversationID = convo.coordinates.conversationId,
                            userDID = userDid,
                            title = existing.title,
                            avatarURL = existing.avatarURL,
                            updatedAt = Date(),
                            lastMessageAt = existing.lastMessageAt,
                            description = existing.description,
                        )
                    } else {
                        storageFailure("MLS mapping authority changed during server sync")
                    }
                }
            }
        }

        val now = Date()
        val existingMembers = memberDao.getActiveMembersList(convo.coordinates.conversationId)
            .associateBy { it.did }

        recordMembershipDiff(
            conversationId = convo.coordinates.conversationId,
            currentUserDID = userDid,
            epoch = convo.coordinates.epoch.toLong(),
            existing = existingMembers,
            incoming = convo.participants,
            timestamp = now,
        )

        memberDao.deleteAllMembersForConversation(convo.coordinates.conversationId)
        convo.participants.forEachIndexed { index, p ->
            val userDidStr = p.userDid.toString()
            val cached = existingMembers[userDidStr]
            val isAdmin = p.role == BlueCatbirdChatDefsDefsMemberRole.value_admin
            memberDao.insertMember(
                MemberEntity(
                    memberID = "${convo.coordinates.conversationId}:${p.userDid}",
                    conversationID = convo.coordinates.conversationId,
                    currentUserDID = userDid,
                    did = userDidStr,
                    handle = cached?.handle,
                    displayName = cached?.displayName,
                    avatar = cached?.avatar,
                    leafIndex = index,
                    addedAt = cached?.addedAt ?: now,
                    updatedAt = now,
                    isActive = true,
                    role = if (isAdmin) MemberEntity.ROLE_ADMIN else MemberEntity.ROLE_MEMBER,
                )
            )
        }
    }

    private suspend fun recordMembershipDiff(
        conversationId: String,
        currentUserDID: String,
        epoch: Long,
        existing: Map<String, MemberEntity>,
        incoming: List<BlueCatbirdChatDefsParticipantView>,
        timestamp: Date,
    ) {
        val incomingByDid = incoming.associateBy { it.userDid.toString() }
        val events = mutableListOf<MembershipEventEntity>()

        incomingByDid.keys.forEach { did ->
            if (did !in existing) {
                events += MembershipEventEntity(
                    conversationID = conversationId,
                    currentUserDID = currentUserDID,
                    memberDID = did,
                    eventType = MembershipEventEntity.EVENT_JOINED,
                    timestamp = timestamp,
                    epoch = epoch,
                )
            }
        }

        existing.keys.forEach { did ->
            if (did !in incomingByDid) {
                events += MembershipEventEntity(
                    conversationID = conversationId,
                    currentUserDID = currentUserDID,
                    memberDID = did,
                    eventType = MembershipEventEntity.EVENT_LEFT,
                    timestamp = timestamp,
                    epoch = epoch,
                )
            }
        }

        incomingByDid.forEach { (did, incomingParticipant) ->
            val prev = existing[did] ?: return@forEach
            val wasAdmin = prev.role == MemberEntity.ROLE_ADMIN
            val isAdmin = incomingParticipant.role == BlueCatbirdChatDefsDefsMemberRole.value_admin
            if (wasAdmin != isAdmin) {
                events += MembershipEventEntity(
                    conversationID = conversationId,
                    currentUserDID = currentUserDID,
                    memberDID = did,
                    eventType = if (isAdmin) MembershipEventEntity.EVENT_PROMOTED
                    else MembershipEventEntity.EVENT_DEMOTED,
                    timestamp = timestamp,
                    epoch = epoch,
                )
            }
        }

        if (events.isNotEmpty()) {
            membershipEventDao.insertAll(events)
        }
    }

    private suspend fun finalizeConversationDisplay(
        convo: BlueCatbirdChatDefsConversationState,
        myDid: String?,
    ) {
        val existing = conversationDao.getConversation(convo.coordinates.conversationId) ?: return
        val members = memberDao.getActiveMembersList(convo.coordinates.conversationId)
        val otherMembers = members.filter { it.did != myDid }

        val v2Metadata = try {
            groupMetadataResolver.resolve(existing.groupId)
        } catch (e: Exception) {
            Timber.w(e, "v2 metadata resolve threw for ${existing.conversationID}")
            null
        }

        val displayTitle = v2Metadata?.title
            ?: run {
                when {
                    otherMembers.isEmpty() -> "Conversation"
                    otherMembers.size == 1 -> otherMembers[0].displayName?.takeIf { it.isNotBlank() }
                        ?: otherMembers[0].handle
                        ?: "Conversation"
                    else -> otherMembers.take(3).joinToString(", ") {
                        it.displayName?.takeIf { n -> n.isNotBlank() } ?: it.handle ?: "member"
                    } + if (otherMembers.size > 3) " +${otherMembers.size - 3}" else ""
                }
            }

        val displayDescription = v2Metadata?.description
            ?: existing.description

        val displayAvatar = v2Metadata?.avatarUri
            ?: when {
                otherMembers.size == 1 -> otherMembers[0].avatar
                else -> null
            }

        conversationDao.updateConversationServerMetadata(
            conversationID = convo.coordinates.conversationId,
            userDID = existing.currentUserDID,
            title = displayTitle,
            avatarURL = displayAvatar,
            updatedAt = Date(),
            lastMessageAt = existing.lastMessageAt,
            description = displayDescription,
        )
    }

    private fun ByteArray.toHexShort(): String {
        val shortBytes = if (size <= 8) this else copyOf(8)
        return MLSBlobCrypto.bytesToHex(shortBytes) + if (size > 8) "…" else ""
    }

    private fun groupIdFromFfi(groupId: String): ByteArray =
        hexToBytes(groupId) ?: groupId.toByteArray()

    suspend fun checkConversationPendingInvitation(conversationId: String): Boolean = withContext(Dispatchers.IO) {
        val inventory = inventoryState
        if (inventory.pendingInvitations.contains(conversationId)) return@withContext true
        val myDid = currentDid() ?: return@withContext false
        val actorDeviceId = currentDeviceUuidOrNull()
        if (!actorDeviceId.isNullOrBlank()) {
            try {
                val response = atProtoClient.blue.catbird.chat.getConversationState(
                    BlueCatbirdChatGetConversationStateParameters(
                        actorDeviceId = actorDeviceId,
                        conversationId = conversationId,
                    )
                )
                val state = response.data?.state
                val isPending = state?.participants?.any {
                    it.userDid.toString() == myDid &&
                        it.status == BlueCatbirdChatDefsDefsParticipantStatus.value_pending
                } == true
                if (isPending) {
                    inventory.pendingInvitations.add(conversationId)
                } else {
                    inventory.pendingInvitations.remove(conversationId)
                }
                return@withContext isPending
            } catch (e: Exception) {
                Timber.w(e, "checkConversationPendingInvitation XRPC failed for $conversationId")
            }
        }
        try {
            val convos = mlsClientProvider.get().getOrchestrator().listConversations(myDid)
            val match = convos.firstOrNull { it.conversationId == conversationId }
            val canonicalJson = match?.canonicalStateJson
            if (canonicalJson != null) {
                val isPending = canonicalJson.contains("\"status\":\"pending\"") ||
                    canonicalJson.contains("\"status\":\"value_pending\"")
                if (isPending) {
                    inventory.pendingInvitations.add(conversationId)
                    return@withContext true
                }
            }
        } catch (e: Exception) {
            Timber.w(e, "checkConversationPendingInvitation listConversations fallback failed for $conversationId")
        }
        inventory.pendingInvitations.contains(conversationId)
    }

    suspend fun acceptConversation(conversationId: String) = withContext(Dispatchers.IO) {
        val inventory = inventoryState
        val orchestrator = mlsClientProvider.get().getOrchestrator()
        guardFfi("OrchestratorBridge.acceptConversation") {
            orchestrator.acceptConversation(conversationId)
        }
        inventory.pendingInvitations.remove(conversationId)
        try {
            val bridge = mlsClientProvider.get().getClientBridge()
            guardFfi("CatbirdClientBridge.sync") {
                bridge.sync(true)
            }
        } catch (e: Exception) {
            Timber.w(e, "Post-acceptance sync failed (will retry)")
        }
    }

    companion object {
        private const val HEX = "0123456789abcdef"

        private val RESET_COMMIT_LOCKS = ConcurrentHashMap<String, Mutex>()

        private fun resetCommitLock(tenantDid: String, conversationId: String): Mutex =
            RESET_COMMIT_LOCKS.computeIfAbsent("$tenantDid\u0000$conversationId") { Mutex() }
        private val CONVERSATION_STATE_TAGS = setOf(
            "initializing",
            "active",
            "fork_detected",
            "needs_rejoin",
            "reset_pending",
            "quarantined",
            "failed",
            "device_removed",
            "closed",
        )
        private const val DEFAULT_CIPHER_SUITE =
            "MLS_256_XWING_CHACHA20POLY1305_SHA256_Ed25519"

        private val PADDED_SIZES = intArrayOf(512, 1024, 2048, 4096, 8192)

        private fun nextPaddedSize(size: Int): Int {
            PADDED_SIZES.firstOrNull { it >= size }?.let { return it }
            val blocks = ((size + 8191) / 8192)
            return blocks * 8192
        }

        private fun nowIsoPlusDays(days: Int): String {
            val millis = System.currentTimeMillis() + days * 86_400_000L
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
                .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            return fmt.format(Date(millis))
        }

        private fun hexToBytes(hex: String): ByteArray? {
            val cleaned = hex.trim()
            if (cleaned.isEmpty() || cleaned.length % 2 != 0) return null
            return try {
                ByteArray(cleaned.length / 2) { i ->
                    ((Character.digit(cleaned[i * 2], 16) shl 4) +
                        Character.digit(cleaned[i * 2 + 1], 16)).toByte()
                }
            } catch (_: Exception) {
                null
            }
        }

        private fun String.toEpochMillisOrNull(): Long? = try {
            java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
                .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                .parse(this)?.time
        } catch (_: Exception) {
            null
        }
    }

}

private suspend fun ConversationEntity.toFfiView(memberDao: MemberDao) = FfiConversationView(
    groupId = MLSBlobCrypto.bytesToHex(groupId),
    conversationId = conversationID,
    epoch = epoch.toULong(),
    members = memberDao.getActiveMembersList(conversationID).map {
        FfiMemberView(did = it.did, role = it.role)
    },
    name = title,
    description = description,
    avatarUrl = avatarURL,
    createdAt = createdAt.time.toString(),
    updatedAt = updatedAt.time.toString(),
    canonicalStateJson = null,
)

private fun MessageEntity.toFfiMessage(ctx: MlsContext? = null) = FfiMessage(
    id = messageID,
    conversationId = conversationID,
    senderDid = senderDID,
    text = decryptedTextOrFallback(ctx),
    timestamp = sentAt.time.toString(),
    epoch = epoch.toULong(),
    sequenceNumber = sequenceNumber.toULong(),
    isOwn = isSent,
    deliveryStatus = null,
    payloadJson = null,
)

/**
 * Resolve the display text for an entity. Prefers decrypting
 * `payload_encrypted` via [ctx] when present; falls back to the legacy
 * `plaintext` column for pre-v13 rows or when decrypt fails. Returns ""
 * if no source is available — callers handle empty text upstream.
 */
private fun MessageEntity.decryptedTextOrFallback(ctx: MlsContext?): String {
    val encrypted = payloadEncrypted
    if (ctx != null && encrypted != null && encrypted.isNotEmpty()) {
        try {
            return ctx.decryptMessagePayload(conversationID, encrypted)
                .toString(Charsets.UTF_8)
        } catch (t: Throwable) {
            Timber.w(t, "decrypt failed for message $messageID, falling back to plaintext column")
        }
    }
    return plaintext ?: ""
}
