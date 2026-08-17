package blue.catbird.mls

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
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.Bytes
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.BlueCatbirdMlsChatCommitGroupChangeInput
import blue.catbird.petrel.generated.BlueCatbirdMlsChatReissueWelcomeInput
import blue.catbird.petrel.generated.BlueCatbirdMlsChatCommitGroupChangeKeyPackageHashEntry
import blue.catbird.petrel.generated.BlueCatbirdMlsChatCreateConvoInput
import blue.catbird.petrel.generated.BlueCatbirdMlsChatDefsConvoView
import blue.catbird.petrel.generated.BlueCatbirdMlsChatGetConvosParameters
import blue.catbird.petrel.generated.BlueCatbirdMlsChatGetGroupMetadataBlobParameters
import blue.catbird.petrel.generated.BlueCatbirdMlsChatGetGroupStateParameters
import blue.catbird.petrel.generated.BlueCatbirdMlsChatGetKeyPackagesOutput
import blue.catbird.petrel.generated.BlueCatbirdMlsChatGetKeyPackagesParameters
import blue.catbird.petrel.generated.BlueCatbirdMlsChatGetMessagesParameters
import blue.catbird.petrel.generated.BlueCatbirdMlsChatLeaveConvoInput
import blue.catbird.petrel.generated.BlueCatbirdMlsChatListDevicesParameters
import blue.catbird.petrel.generated.BlueCatbirdMlsChatPublishKeyPackagesInput
import blue.catbird.petrel.generated.BlueCatbirdMlsChatPutGroupMetadataBlobInput
import blue.catbird.petrel.generated.BlueCatbirdMlsChatPutGroupMetadataBlobParameters
import blue.catbird.petrel.generated.BlueCatbirdMlsChatPublishKeyPackagesKeyPackageItem
import blue.catbird.petrel.generated.BlueCatbirdMlsChatRegisterDeviceInput
import blue.catbird.petrel.generated.BlueCatbirdMlsChatRegisterDeviceKeyPackageItem
import blue.catbird.petrel.generated.BlueCatbirdMlsChatRemoveDeviceInput
import blue.catbird.petrel.generated.BlueCatbirdMlsChatReportRecoveryFailureInput
import blue.catbird.petrel.generated.BlueCatbirdMlsChatSendMessageInput
import blue.catbird.petrel.generated.getConvos
import blue.catbird.petrel.generated.getGroupMetadataBlob
import blue.catbird.petrel.generated.getGroupState
import blue.catbird.petrel.generated.putGroupMetadataBlob
import blue.catbird.petrel.generated.getKeyPackages
import blue.catbird.petrel.generated.getMessages
import blue.catbird.petrel.generated.commitGroupChange
import blue.catbird.petrel.generated.createConvo
import blue.catbird.petrel.generated.leaveConvo
import blue.catbird.petrel.generated.reissueWelcome
import blue.catbird.petrel.generated.listDevices
import blue.catbird.petrel.generated.publishKeyPackages
import blue.catbird.petrel.generated.registerDevice
import blue.catbird.petrel.generated.removeDevice
import blue.catbird.petrel.generated.reportRecoveryFailure
import blue.catbird.petrel.generated.sendMessage
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    isMainThread: Boolean = Looper.getMainLooper().thread === Thread.currentThread(),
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
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val memberDao: MemberDao,
    private val membershipEventDao: MembershipEventDao,
    private val pendingMessageDao: PendingMessageDao,
    private val ownCommitDao: OwnCommitDao,
    private val recoveryStateDao: RecoveryStateDao,
    private val sequencerReceiptDao: SequencerReceiptDao,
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
) : OrchestratorStorageCallback, OrchestratorApiCallback, OrchestratorCredentialCallback {

    private fun securityTenantDid(): String = sessionManager.getSession()?.did
        ?.takeIf { it.isNotBlank() }
        ?: throw OrchestratorBridgeException.Storage("Authenticated MLS tenant is unavailable")

    private fun securityTenantKey(tenantDid: String = securityTenantDid()): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(tenantDid.toByteArray(Charsets.UTF_8))
        return digest.joinToString(separator = "") { byte ->
            HEX[(byte.toInt() ushr 4) and 0x0f].toString() + HEX[byte.toInt() and 0x0f]
        }
    }

    private suspend fun requireTenantConversation(conversationId: String): Pair<String, ConversationEntity> {
        val tenantDid = securityTenantDid()
        val conversation = conversationDao.getConversationForUser(conversationId, tenantDid)
            ?: throw OrchestratorBridgeException.Storage(
                "Conversation is unavailable for the authenticated MLS tenant",
            )
        return tenantDid to conversation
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
        val hasResetMetadata = conversation.pendingNewGroupId != null ||
            conversation.pendingResetGeneration != null ||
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

        val newGroupId = conversation.pendingNewGroupId
            ?: storageFailure("reset_pending is missing mandatory persisted metadata")
        val generation = conversation.pendingResetGeneration
            ?: storageFailure("reset_pending is missing mandatory persisted metadata")
        val notifiedAt = conversation.pendingResetNotifiedAtMs
            ?: storageFailure("reset_pending is missing mandatory persisted metadata")
        validateResetPayload(newGroupId, generation, notifiedAt)

        // Ruling 2a: `quarantined` is an accepted tag on a committed reset, and
        // a null tag is a legacy row that predates the tag being written.
        val tag = conversation.orchestratorState
        if (tag != null &&
            tag != "reset_pending" &&
            !(conversation.isQuarantined && tag == "quarantined")
        ) {
            Timber.w(
                "validateStoredResetTuple(${conversation.conversationID}): committed reset " +
                    "gen=$generation is masked by state tag '$tag' — healing forward",
            )
        }
        if (!conversation.needsRejoin) {
            Timber.w(
                "validateStoredResetTuple(${conversation.conversationID}): committed reset " +
                    "gen=$generation has no durable rejoin route (legacy row)",
            )
        }
        if (conversation.lastKnownResetGeneration != generation) {
            Timber.w(
                "validateStoredResetTuple(${conversation.conversationID}): committed reset " +
                    "gen=$generation disagrees with high-water " +
                    "${conversation.lastKnownResetGeneration} (legacy row)",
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
            conversationDao.getConversation(conversationId)?.toFfiView(memberDao)
        }

    override fun listConversations(userDid: String): List<FfiConversationView> = runBlocking {
        assertNotMain()
        conversationDao.getAllConversationsList(userDid).map { it.toFfiView(memberDao) }
    }

    override fun deleteConversations(userDid: String, ids: List<String>) = runBlocking {
        assertNotMain()
        ids.forEach { conversationDao.deleteConversationById(it) }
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
            "initializing", "active", "fork_detected", "needs_rejoin", "failed" ->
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
                newGroupId = convo.pendingNewGroupId,
                resetGeneration = convo.pendingResetGeneration,
                notifiedAtMs = convo.pendingResetNotifiedAtMs,
                quarantineReason = null,
                quarantinedSinceMs = null,
            )
            convo.isQuarantined -> FfiConversationState(
                state = "quarantined",
                newGroupId = convo.pendingNewGroupId,
                resetGeneration = convo.pendingResetGeneration,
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
            if (committed == null && current.lastKnownResetGeneration >= resetGeneration) {
                Timber.d(
                    "markResetPending($conversationId): ignoring already-adopted reset at " +
                        "generation $resetGeneration " +
                        "(high-water ${current.lastKnownResetGeneration})",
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
                pendingNewGroupId = newGroupIdHex,
                pendingResetGeneration = resetGeneration,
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
                        raced.lastKnownResetGeneration >= resetGeneration -> Unit
                    else -> storageFailure("Reset authority changed during persistence")
                }
            }
        }
    }

    override fun clearResetPending(conversationId: String) = runBlocking {
        assertNotMain()
        val tenantDid = requireTenantConversation(conversationId).first
        resetCommitLock(tenantDid, conversationId).withLock {
            val current = requireTenantConversation(conversationId).second
            val tuple = validateStoredResetTuple(current) ?: return@withLock
            // c7ed's callback carries no tuple fields. Read the exact durable
            // generation first, then use the tenant-scoped CAS delete query;
            // this clears resetPending and every payload column atomically so
            // restart cannot rehydrate a retired ResetPending authority.
            val updated = conversationDao.clearResetPendingForCallbackForUser(
                conversationID = conversationId,
                userDID = tenantDid,
                expectedGeneration = tuple.second,
            )
            if (updated != 1) {
                val reread = requireTenantConversation(conversationId).second
                if (validateStoredResetTuple(reread) != null) {
                    storageFailure("Reset authority changed during callback clear")
                }
            }
        }
    }

    fun adoptResetPendingTarget(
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

    fun completeResetPending(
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

    fun clearResetPendingForDelete(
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
        val entries = recoveryStateDao.getAllBackoffs().map { row ->
            FfiPersistedRecoveryBackoff(
                conversationId = row.conversationId,
                failedRejoinCount = row.failedRejoinCount.toUInt(),
                lastAttemptAtMs = row.lastAttemptAtMs,
                quarantinedUntilMs = row.quarantinedUntilMs,
            )
        }
        FfiPersistedRecoveryState(
            entries = entries,
            lastGlobalRejoinAttemptAtMs = recoveryStateDao.getLastGlobalRejoinAttemptAtMs(),
        )
    }

    override fun setRecoveryBackoff(entry: FfiPersistedRecoveryBackoff) = runBlocking {
        assertNotMain()
        recoveryStateDao.upsertBackoff(
            RecoveryBackoffEntity(
                conversationId = entry.conversationId,
                failedRejoinCount = entry.failedRejoinCount.toInt(),
                lastAttemptAtMs = entry.lastAttemptAtMs,
                quarantinedUntilMs = entry.quarantinedUntilMs,
            )
        )
    }

    override fun clearRecoveryBackoff(conversationId: String) = runBlocking {
        assertNotMain()
        recoveryStateDao.clearBackoff(conversationId)
    }

    override fun setLastGlobalRejoinAttemptAt(atMs: Long) = runBlocking {
        assertNotMain()
        recoveryStateDao.upsertGlobalState(
            RecoveryGlobalStateEntity(lastGlobalRejoinAttemptAtMs = atMs)
        )
    }

    // ── Pending local deletes (WS-5.3 crash-safe force_delete_local) ────

    override fun markPendingLocalDelete(
        conversationId: String,
        groupIdHex: String?,
    ) = runBlocking {
        assertNotMain()
        recoveryStateDao.upsertPendingLocalDelete(
            PendingLocalDeleteEntity(
                conversationId = conversationId,
                groupIdHex = groupIdHex,
            )
        )
    }

    override fun clearPendingLocalDelete(conversationId: String) = runBlocking {
        assertNotMain()
        recoveryStateDao.clearPendingLocalDelete(conversationId)
    }

    override fun listPendingLocalDeletes(): List<FfiPendingLocalDelete> = runBlocking {
        assertNotMain()
        recoveryStateDao.listPendingLocalDeletes().map { row ->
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
                val prevHmac = messageDao.findLastHmac(message.conversationId)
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

        messageDao.insertMessage(
            MessageEntity(
                messageID = message.id,
                currentUserDID = sessionManager.getSession()?.did ?: "",
                conversationID = message.conversationId,
                senderDID = message.senderDid,
                plaintext = keepLegacyPlaintext,
                contentType = if (systemMessageType != null) "system" else "text",
                sentAt = Date(),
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
        conversationDao.updateLastMessageAt(message.conversationId, Date(), Date())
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
        sequencerReceiptDao.insert(
            SequencerReceiptEntity(
                tenantKey = securityTenantKey(tenantDid),
                convoId = receipt.convoId,
                epoch = receipt.epoch,
                // c7ed's receipt DTO no longer carries a sequencer term. Keep
                // the durable column at its compatibility sentinel until the
                // dedicated receipt-term adapter is propagated.
                sequencerTerm = 0L,
                commitHash = receipt.commitHash,
                sequencerDid = receipt.sequencerDid,
                issuedAt = receipt.issuedAt,
                signature = receipt.signature,
            )
        )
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
    // Wired to the petrel-kotlin ATProtoClient via the blue.catbird.mlsChat
    // lexicon endpoints. The Catbird gateway (nest) auto-routes these by
    // lexicon prefix to the MLS delivery service, so no service-DID header
    // is required.

    override fun isAuthenticatedAs(did: String): Boolean {
        assertNotMain()
        return sessionManager.getSession()?.did == did
    }

    override fun currentDid(): String? {
        assertNotMain()
        return sessionManager.getSession()?.did
    }

    override fun getConversations(limit: UInt, cursor: String?): FfiConversationListPage = runBlocking {
        assertNotMain()
        val response = atProtoClient.blue.catbird.mlsChat.getConvos(
            BlueCatbirdMlsChatGetConvosParameters(
                limit = limit.toInt(),
                cursor = cursor,
                filter = "all",
                countOnly = false,
            )
        )
        val output = response.data
        if (output == null) {
            Timber.e("getConvos failed: HTTP ${response.responseCode} body=${response.errorBody}")
            return@runBlocking FfiConversationListPage(conversations = emptyList(), cursor = null)
        }

        Timber.i(
            "getConvos: returned ${output.conversations.size} conversations (cursor=${output.cursor})"
        )

        val myDid = currentDid()

        // Phase 1: upsert rows so members exist in the DB for the profile
        // repository's updateProfileInfoByDid() to target. Placeholder title
        // and avatar are written now and refreshed in Phase 3.
        output.conversations.forEach { convo ->
            upsertConversationFromServerInitial(convo, myDid)
        }

        // Phase 2: hydrate profile info for every member DID that appears
        // in any conversation. ProfileRepository.fetchProfiles() uses the
        // repeat-key queryItems form (List<Pair>) and writes each profile
        // into MemberEntity via memberDao.updateProfileInfoByDid() — so a
        // given DID only has to be resolved once, even if it participates
        // in many conversations.
        val uniqueUserDids = output.conversations
            .flatMap { it.members.map { m -> m.userDid.toString() } }
            .distinct()
        if (uniqueUserDids.isNotEmpty()) {
            Timber.d("getConvos: hydrating ${uniqueUserDids.size} unique profiles")
            profileRepository.fetchProfiles(uniqueUserDids)
        }

        // Phase 3: derive each conversation's display title/avatar from the
        // now-enriched member rows. For 1:1 chats we use the other party's
        // displayName/handle/avatar. For group chats we prefer the server
        // metadata.name and fall back to joined member display names.
        output.conversations.forEach { convo ->
            finalizeConversationDisplay(convo, myDid)
        }

        // Return FFI view backed by Room (which now has the enriched data).
        val ffiConvos = output.conversations.mapNotNull { convo ->
            conversationDao.getConversation(convo.conversationId)?.toFfiView(memberDao)
        }
        FfiConversationListPage(conversations = ffiConvos, cursor = output.cursor)
    }

    override fun createConversation(
        groupId: String, initialMembers: List<String>?,
        metadataName: String?, metadataDescription: String?,
        commitData: ByteArray?, welcomeData: ByteArray?,
    ): FfiCreateConversationResult = runBlocking {
        assertNotMain()
        // Phase D removed `metadata` from createConvo input; titles flow
        // through the encrypted blob path (putGroupMetadataBlob) after the
        // group is created. The metadataName / metadataDescription params
        // are accepted for API stability and consumed by the post-create
        // republish helper in MLSGroupMetadataResolver.
        val _ignoredMetadata = Pair(metadataName, metadataDescription)
        val input = BlueCatbirdMlsChatCreateConvoInput(
            groupId = groupId,
            cipherSuite = DEFAULT_CIPHER_SUITE,
            initialMembers = initialMembers?.map { DID.parse(it) },
            welcomeMessage = welcomeData?.let { Bytes(it) },
            keyPackageHashes = null,
            invite = null,
            currentEpoch = null,
        )
        val response = atProtoClient.blue.catbird.mlsChat.createConvo(input)
        val output = response.data
        if (output == null) {
            Timber.e("createConvo failed: HTTP ${response.responseCode} body=${response.errorBody}")
            return@runBlocking FfiCreateConversationResult(
                conversation = FfiConversationView(
                    groupId = groupId, conversationId = "", epoch = 0uL,
                    members = emptyList(), name = metadataName, description = metadataDescription,
                    avatarUrl = null, createdAt = null, updatedAt = null,
                ),
                commitData = null,
                welcomeData = null,
            )
        }
        val myDid = currentDid()
        upsertConversationFromServerInitial(output.convo, myDid)
        val uniqueUserDids = output.convo.members.map { it.userDid.toString() }.distinct()
        if (uniqueUserDids.isNotEmpty()) {
            profileRepository.fetchProfiles(uniqueUserDids)
        }
        finalizeConversationDisplay(output.convo, myDid)

        val hydrated = conversationDao.getConversation(output.convo.conversationId)?.toFfiView(memberDao)
            ?: output.convo.toBareFfiView()

        FfiCreateConversationResult(
            conversation = hydrated,
            commitData = commitData,
            welcomeData = welcomeData,
        )
    }

    fun requestWelcomeReissue(
        convoId: String,
        recipientDeviceDid: String,
        reason: String,
    ) = runBlocking {
        assertNotMain()
        // Recovery path for a Welcome sealed to a key package this device no
        // longer holds: ask an active inviter/admin to reseal against a CURRENT
        // key package. Errors surface to Rust (not swallowed) — the
        // orchestrator records the attempt either way so its reissue backoff
        // ladder keeps moving.
        val response = atProtoClient.blue.catbird.mlsChat.reissueWelcome(
            BlueCatbirdMlsChatReissueWelcomeInput(
                convoId = convoId,
                recipientDeviceDid = recipientDeviceDid,
                reason = reason,
            )
        )
        if (response.data == null) {
            Timber.e("reissueWelcome failed: HTTP ${response.responseCode} body=${response.errorBody}")
            throw OrchestratorBridgeException.Api(
                "reissueWelcome failed: HTTP ${response.responseCode}"
            )
        }
        Unit
    }

    override fun leaveConversation(convoId: String) = runBlocking {
        assertNotMain()
        val response = atProtoClient.blue.catbird.mlsChat.leaveConvo(
            BlueCatbirdMlsChatLeaveConvoInput(
                convoId = convoId,
                targetDid = null,
                commit = null,
            )
        )
        if (response.data == null) {
            Timber.e("leaveConvo failed: HTTP ${response.responseCode} body=${response.errorBody}")
        }
        Unit
    }

    override fun addMembers(
        convoId: String, memberDids: List<String>,
        commitData: ByteArray, welcomeData: ByteArray?,
    ): FfiAddMembersResult = runBlocking {
        assertNotMain()
        val response = atProtoClient.blue.catbird.mlsChat.commitGroupChange(
            BlueCatbirdMlsChatCommitGroupChangeInput(
                convoId = convoId,
                action = "addMembers",
                memberDids = memberDids.map { DID.parse(it) },
                commit = Bytes(commitData),
                welcome = welcomeData?.let { Bytes(it) },
                groupInfo = null,
                keyPackageHashes = null,
                deviceId = null,
                pendingAdditionId = null,
                idempotencyKey = UUID.randomUUID().toString(),
                confirmationTag = null,
            )
        )
        val out = requireMlsResponseData(response.responseCode, response.errorBody, response.data)
        FfiAddMembersResult(
            success = out.success,
            newEpoch = out.newEpoch?.toULong() ?: 0uL,
            // The server issues a sequencer receipt for a committed epoch on a
            // separate path (not in the commitGroupChange response body), so the
            // platform layer has none to supply here. iOS's older FfiAddMembersResult
            // has no receipt field at all; the field is nullable and the Rust
            // orchestrator treats None as "no receipt" (best-effort skip).
            receipt = null,
        )
    }

    override fun addMembersWithIdempotency(
        convoId: String, memberDids: List<String>,
        commitData: ByteArray, welcomeData: ByteArray?,
        idempotencyKey: String,
    ): FfiAddMembersResult = runBlocking {
        assertNotMain()
        // Mirrors addMembers, but forwards the caller-supplied idempotency key
        // (used by the DS to mark a pending Welcome-reissue request answered)
        // instead of minting a fresh one. Matches the iOS adapter
        // (MLSOrchestratorAPIAdapter.addMembersWithIdempotency).
        val response = atProtoClient.blue.catbird.mlsChat.commitGroupChange(
            BlueCatbirdMlsChatCommitGroupChangeInput(
                convoId = convoId,
                action = "addMembers",
                memberDids = memberDids.map { DID.parse(it) },
                commit = Bytes(commitData),
                welcome = welcomeData?.let { Bytes(it) },
                groupInfo = null,
                keyPackageHashes = null,
                deviceId = null,
                pendingAdditionId = null,
                idempotencyKey = idempotencyKey,
                confirmationTag = null,
            )
        )
        val out = requireMlsResponseData(response.responseCode, response.errorBody, response.data)
        FfiAddMembersResult(
            success = out.success,
            newEpoch = out.newEpoch?.toULong() ?: 0uL,
            // The server issues a sequencer receipt for a committed epoch on a
            // separate path (not in the commitGroupChange response body), so the
            // platform layer has none to supply here. iOS's older FfiAddMembersResult
            // has no receipt field at all; the field is nullable and the Rust
            // orchestrator treats None as "no receipt" (best-effort skip).
            receipt = null,
        )
    }

    override fun removeMembers(
        convoId: String, memberDids: List<String>, commitData: ByteArray,
    ) = runBlocking {
        assertNotMain()
        // Remove is handled through leaveConvo with targetDid per member. The
        // server consolidates remove semantics there.
        memberDids.forEach { memberDid ->
            val response = atProtoClient.blue.catbird.mlsChat.leaveConvo(
                BlueCatbirdMlsChatLeaveConvoInput(
                    convoId = convoId,
                    targetDid = DID.parse(memberDid),
                    commit = Bytes(commitData),
                )
            )
            if (response.data == null) {
                Timber.e("leaveConvo(remove $memberDid) failed: HTTP ${response.responseCode}")
            }
        }
        Unit
    }

    override fun sendMessage(
        convoId: String, ciphertext: ByteArray, epoch: ULong, msgId: String,
    ): FfiSendMessageResponse = runBlocking {
        assertNotMain()
        val paddedSize = nextPaddedSize(ciphertext.size)
        val response = atProtoClient.blue.catbird.mlsChat.sendMessage(
            BlueCatbirdMlsChatSendMessageInput(
                convoId = convoId,
                msgId = msgId,
                ciphertext = Bytes(ciphertext),
                epoch = epoch.toInt(),
                paddedSize = paddedSize,
                delivery = "persistent",
                action = null,
                reactionEmoji = null,
                targetMessageId = null,
                confirmationTag = null,
            )
        )
        val data = response.data
            ?: throw OrchestratorBridgeException.Api(
                "sendMessage failed: HTTP ${response.responseCode} body=${response.errorBody}"
            )
        FfiSendMessageResponse(
            messageId = data.messageId,
            seq = data.seq.toULong(),
            epoch = data.epoch.toULong(),
        )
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
        val shouldPersistCursor = mlsShouldPersistMessagesCursor(messageType, fromEpoch, toEpoch)
        val storedLastSyncedSeq = if (shouldPersistCursor && cursor.isNullOrBlank()) {
            conversationDao.getConversation(convoId)?.lastSyncedSeq ?: 0L
        } else {
            0L
        }
        val effectiveCursor = mlsEffectiveMessagesCursor(
            requestedCursor = cursor,
            storedLastSyncedSeq = storedLastSyncedSeq,
            messageType = messageType,
            fromEpoch = fromEpoch,
            toEpoch = toEpoch,
        )
        val response = atProtoClient.blue.catbird.mlsChat.getMessages(
            BlueCatbirdMlsChatGetMessagesParameters(
                convoId = convoId,
                limit = limit.toInt(),
                sinceSeq = effectiveCursor?.toIntOrNull(),
                type = messageType,
                fromEpoch = if (messageType == "app") null else fromEpoch?.toInt(),
                toEpoch = if (messageType == "app") null else toEpoch?.toInt(),
                joinEpoch = if (messageType == "app") fromEpoch?.toInt() else null,
            )
        )
        val output = response.data
        if (output == null) {
            Timber.e("getMessages failed: HTTP ${response.responseCode} body=${response.errorBody}")
            return@runBlocking FfiMessagesPage(envelopes = emptyList(), cursor = null)
        }
        val envelopes = output.messages.map { msg ->
            FfiIncomingEnvelope(
                conversationId = msg.convoId,
                senderDid = "", // unknown until MLS decrypt
                ciphertext = msg.ciphertext.data,
                timestamp = msg.createdAt.toString(),
                serverMessageId = msg.id,
            )
        }
        val returnedCursor = output.lastSeq?.toString()
        if (shouldPersistCursor) {
            mlsLastSyncedSeqFromCursor(returnedCursor)?.let { lastSyncedSeq ->
                // N27: fetched/decrypted app rows are ultimately stored through
                // storeMessage(), but cursor advancement belongs on the same
                // transactional DAO path used for any fetched-message batch so
                // we cannot reintroduce split insert/cursor commits.
                messageDao.insertMessagesAndUpdateLastSyncedSeq(
                    messages = emptyList(),
                    conversationID = convoId,
                    lastSyncedSeq = lastSyncedSeq,
                    updatedAt = Date(),
                )
            }
        }
        FfiMessagesPage(envelopes = envelopes, cursor = returnedCursor)
    }

    override fun publishKeyPackage(
        keyPackage: ByteArray, cipherSuite: String, expiresAt: String,
        deviceId: String?,
    ) = runBlocking {
        assertNotMain()
        // Rust owns the device identity and hands us the deviceId to scope this
        // publish (the server rejects an unscoped publish with 403 for a fresh
        // device). Prefer the Rust-resolved deviceId; fall back to the locally
        // registered UUID for older call paths that pass null. Mirrors the iOS
        // adapter (MLSOrchestratorAPIAdapter.publishKeyPackage).
        val deviceUuid = deviceId?.takeUnless { it.isBlank() } ?: currentDeviceUuidOrNull()
        if (deviceUuid.isNullOrBlank()) {
            Timber.e("publishKeyPackages skipped: no registered MLS device UUID")
            throw OrchestratorBridgeException.ServerException(
                400u,
                "Cannot publish key package before MLS device registration",
            )
        }
        val response = atProtoClient.blue.catbird.mlsChat.publishKeyPackages(
            BlueCatbirdMlsChatPublishKeyPackagesInput(
                action = "publish",
                keyPackages = listOf(
                    BlueCatbirdMlsChatPublishKeyPackagesKeyPackageItem(
                        keyPackage = Bytes(keyPackage),
                        cipherSuite = cipherSuite,
                        expires = ATProtocolDate(expiresAt),
                    )
                ),
                localHashes = null,
                deviceId = deviceUuid,
            )
        )
        val output = response.data
        if (output == null) {
            Timber.e("publishKeyPackages failed: HTTP ${response.responseCode} body=${response.errorBody}")
            throw OrchestratorBridgeException.ServerException(
                response.responseCode.toUShort(),
                response.errorBody ?: "publishKeyPackages failed",
            )
        }
        val publishResult = output.publishResult
        if (publishResult == null || publishResult.failed > 0 || publishResult.succeeded < 1) {
            val body = publishResult?.errors?.joinToString { it.error } ?: "missing publishResult"
            Timber.e("publishKeyPackages failed: $body")
            throw OrchestratorBridgeException.ServerException(
                500u,
                "publishKeyPackages did not store the key package: $body",
            )
        }
        Unit
    }

    override fun publishKeyPackages(
        keyPackages: List<ByteArray>,
        cipherSuite: String,
        expiresAt: String,
        deviceId: String?,
    ) = runBlocking {
        assertNotMain()
        val deviceUuid = deviceId?.takeUnless { it.isBlank() } ?: currentDeviceUuidOrNull()
        if (deviceUuid.isNullOrBlank()) {
            Timber.e("publishKeyPackages skipped: no registered MLS device UUID")
            throw OrchestratorBridgeException.ServerException(
                400u,
                "Cannot publish key packages before MLS device registration",
            )
        }
        val response = atProtoClient.blue.catbird.mlsChat.publishKeyPackages(
            BlueCatbirdMlsChatPublishKeyPackagesInput(
                action = "publish",
                keyPackages = keyPackages.map { kp ->
                    BlueCatbirdMlsChatPublishKeyPackagesKeyPackageItem(
                        keyPackage = Bytes(kp),
                        cipherSuite = cipherSuite,
                        expires = ATProtocolDate(expiresAt),
                    )
                },
                localHashes = null,
                deviceId = deviceUuid,
            )
        )
        val output = response.data
        if (output == null) {
            Timber.e("publishKeyPackages failed: HTTP ${response.responseCode} body=${response.errorBody}")
            throw OrchestratorBridgeException.ServerException(
                response.responseCode.toUShort(),
                response.errorBody ?: "publishKeyPackages failed",
            )
        }
        val publishResult = output.publishResult
        if (publishResult == null || publishResult.failed > 0 || publishResult.succeeded < 1) {
            val body = publishResult?.errors?.joinToString { it.error } ?: "missing publishResult"
            Timber.e("publishKeyPackages failed: $body")
            throw OrchestratorBridgeException.ServerException(
                500u,
                "publishKeyPackages did not store all key packages: $body",
            )
        }
        Unit
    }

    override fun getKeyPackages(dids: List<String>): List<FfiKeyPackageRef> = runBlocking {
        assertNotMain()
        if (dids.isEmpty()) return@runBlocking emptyList()

        // Typed call now correctly serializes the `dids` list via
        // petrel-kotlin's toQueryItems() helper, which flattens arrays
        // into repeated ?dids=…&dids=… pairs. (Pre-fix the generator
        // emitted toQueryParams() which dropped arrays outright; we
        // worked around it here with a raw performRequest.)
        val response = atProtoClient.blue.catbird.mlsChat.getKeyPackages(
            BlueCatbirdMlsChatGetKeyPackagesParameters(
                dids = dids.map { DID.parse(it) },
                cipherSuite = null,
            )
        )
        val output = response.data
        if (output == null) {
            Timber.e("getKeyPackages failed: HTTP ${response.responseCode} body=${response.errorBody}")
            return@runBlocking emptyList()
        }
        output.keyPackages.map { kp ->
            FfiKeyPackageRef(
                did = kp.did.toString(),
                keyPackageData = kp.keyPackage.data,
                hash = kp.keyPackageHash,
                cipherSuite = kp.cipherSuite,
            )
        }
    }

    override fun getKeyPackageStats(): FfiKeyPackageStats = runBlocking {
        assertNotMain()
        // Read-only device-scoped stats. Do not use getKeyPackageStatus here:
        // its aggregate stats are user-wide, which can mask this device having
        // zero usable key packages.
        val deviceUuid = currentDeviceUuidOrNull()
        if (deviceUuid.isNullOrBlank()) {
            Timber.w("getKeyPackageStats skipped: no registered MLS device UUID")
            return@runBlocking FfiKeyPackageStats(available = 0u, total = 0u)
        }
        val response = atProtoClient.blue.catbird.mlsChat.publishKeyPackages(
            BlueCatbirdMlsChatPublishKeyPackagesInput(
                action = "stats",
                keyPackages = null,
                localHashes = null,
                deviceId = deviceUuid,
            )
        )
        val output = response.data
        if (output == null) {
            Timber.w("publishKeyPackages(stats) failed: HTTP ${response.responseCode}")
            return@runBlocking FfiKeyPackageStats(available = 0u, total = 0u)
        }
        val stats = output.stats
        FfiKeyPackageStats(
            available = stats.available.toUInt(),
            total = stats.published.toUInt(),
        )
    }

    override fun syncKeyPackages(
        localHashes: List<String>, deviceId: String,
    ): FfiKeyPackageSyncResult = runBlocking {
        assertNotMain()
        val response = atProtoClient.blue.catbird.mlsChat.publishKeyPackages(
            BlueCatbirdMlsChatPublishKeyPackagesInput(
                action = "sync",
                keyPackages = null,
                localHashes = localHashes,
                deviceId = deviceId,
            )
        )
        val output = response.data
        if (output == null) {
            Timber.e("syncKeyPackages failed: HTTP ${response.responseCode} body=${response.errorBody}")
            return@runBlocking FfiKeyPackageSyncResult(orphanedCount = 0u, deletedCount = 0u)
        }
        val syncResult = output.syncResult
        FfiKeyPackageSyncResult(
            orphanedCount = (syncResult?.orphanedCount ?: 0).toUInt(),
            deletedCount = (syncResult?.deletedCount ?: 0).toUInt(),
        )
    }

    override fun registerDevice(
        deviceUuid: String, deviceName: String, mlsDid: String,
        signatureKey: ByteArray, keyPackages: List<ByteArray>,
    ): FfiDeviceInfo = runBlocking {
        assertNotMain()
        // Key packages come from the orchestrator already serialized with
        // default cipher suite and a 90-day expiry.
        val expiresAt = ATProtocolDate(nowIsoPlusDays(90))
        val response = atProtoClient.blue.catbird.mlsChat.registerDevice(
            BlueCatbirdMlsChatRegisterDeviceInput(
                deviceName = deviceName,
                deviceUUID = deviceUuid,
                keyPackages = keyPackages.map { kp ->
                    BlueCatbirdMlsChatRegisterDeviceKeyPackageItem(
                        keyPackage = Bytes(kp),
                        cipherSuite = DEFAULT_CIPHER_SUITE,
                        expires = expiresAt,
                    )
                },
                signaturePublicKey = Bytes(signatureKey),
                pushToken = null,
            )
        )
        val output = response.data
        if (output == null) {
            val code = response.responseCode
            Timber.e("registerDevice failed: HTTP $code body=${response.errorBody}")
            if (code == 429) {
                throw DeviceLimitReachedException("Too many devices. Remove one in settings.")
            }
            throw OrchestratorBridgeException.ServerException(
                code.toUShort(),
                response.errorBody.orEmpty(),
            )
        }
        // Persist the server-assigned identifiers for subsequent calls.
        val userDid = currentDid()
            ?: throw OrchestratorBridgeException.Credential("Authenticated DID unavailable")
        try {
            androidDeviceRecordPublisher.publish(userDid, deviceUuid, signatureKey)
        } catch (error: DeviceRecordSecurityException) {
            throw OrchestratorBridgeException.Credential(
                "Authorized device publication failed: ${error.failure.name}",
            )
        }
        credentialStore.storeDeviceUuid(userDid, deviceUuid)
        credentialStore.storeServerDeviceId(userDid, output.deviceId)
        credentialStore.storeMlsDid(userDid, output.mlsDid)
        // registerDevice receives the public half used by the server. The
        // orchestrator subsequently stores its full private key blob through
        // storeSigningKey; keep this copy separate for the non-exporting
        // clean-chat signer and derive its keyId from exactly these bytes.
        credentialStore.storeSigningPublicKey(userDid, signatureKey)
        credentialStore.storeSigningKey(userDid, signatureKey)
        FfiDeviceInfo(
            deviceId = output.deviceId,
            mlsDid = output.mlsDid,
            deviceUuid = deviceUuid,
            createdAt = null,
        )
    }

    override fun listDevices(): List<FfiDeviceInfo> = runBlocking {
        assertNotMain()
        val response = atProtoClient.blue.catbird.mlsChat.listDevices(
            BlueCatbirdMlsChatListDevicesParameters(deviceId = null)
        )
        val output = response.data
        if (output == null) {
            Timber.e("listDevices failed: HTTP ${response.responseCode}")
            return@runBlocking emptyList()
        }
        output.devices.map { dev ->
            FfiDeviceInfo(
                deviceId = dev.deviceId,
                mlsDid = dev.credentialDid,
                deviceUuid = dev.deviceUUID ?: "",
                createdAt = dev.registeredAt.toString(),
            )
        }
    }

    override fun removeDevice(deviceId: String) = runBlocking {
        assertNotMain()
        val userDid = currentDid()
            ?: throw OrchestratorBridgeException.Credential("Authenticated DID unavailable")
        val deviceUuid = listDevices().singleOrNull { it.deviceId == deviceId }
            ?.deviceUuid
            ?.takeIf { it.isNotBlank() }
            ?: throw OrchestratorBridgeException.Credential(
                "Authorized device revocation target is unavailable",
            )
        try {
            androidDeviceRecordPublisher.revoke(userDid, deviceUuid)
        } catch (error: DeviceRecordSecurityException) {
            throw OrchestratorBridgeException.Credential(
                "Authorized device revocation failed: ${error.failure.name}",
            )
        }
        val response = atProtoClient.blue.catbird.mlsChat.removeDevice(
            BlueCatbirdMlsChatRemoveDeviceInput(deviceId = deviceId)
        )
        if (response.data == null) {
            Timber.e("removeDevice failed: HTTP ${response.responseCode}")
            throw OrchestratorBridgeException.ServerException(
                response.responseCode.toUShort(),
                response.errorBody.orEmpty(),
            )
        }
        credentialStore.clearDeviceAuthBinding(userDid, deviceId)
        Unit
    }

    override fun publishGroupInfo(convoId: String, groupInfo: ByteArray) = runBlocking {
        assertNotMain()
        // Piggyback onto commitGroupChange with the processExternalCommit
        // action when the orchestrator wants to post a new GroupInfo blob.
        val response = atProtoClient.blue.catbird.mlsChat.commitGroupChange(
            BlueCatbirdMlsChatCommitGroupChangeInput(
                convoId = convoId,
                action = "refreshGroupInfo",
                memberDids = null,
                commit = null,
                welcome = null,
                groupInfo = Bytes(groupInfo),
                keyPackageHashes = null,
                deviceId = null,
                pendingAdditionId = null,
                idempotencyKey = null,
                confirmationTag = null,
            )
        )
        if (response.data == null) {
            Timber.e("publishGroupInfo failed: HTTP ${response.responseCode}")
        }
        Unit
    }

    override fun getGroupInfo(convoId: String): ByteArray = runBlocking {
        assertNotMain()
        val response = atProtoClient.blue.catbird.mlsChat.getGroupState(
            BlueCatbirdMlsChatGetGroupStateParameters(
                convoId = convoId,
                include = "groupInfo",
            )
        )
        val bytes = requireGroupInfoBytes(
            convoId = convoId,
            responseCode = response.responseCode,
            errorBody = response.errorBody,
            groupInfoBytes = response.data?.groupInfo?.data,
        )
        // Diagnostic: Rust will reject any GroupInfo where all bytes are
        // printable ASCII (catbird-mls/src/mls_context.rs:1278) because it
        // looks like a base64 string, not TLS-serialized binary. Log a quick
        // shape check so we can tell whether Petrel's Bytes deserializer
        // actually decoded the base64 or is passing it through raw.
        val isAsciiOnly = bytes.isNotEmpty() && bytes.all { b ->
            val v = b.toInt() and 0xFF
            (v in 0x20..0x7E) || v == 0x0A || v == 0x0D
        }
        val preview = bytes.take(24).joinToString(" ") {
            "%02x".format(it)
        }
        Timber.i(
            "getGroupInfo($convoId): ${bytes.size}B first24=$preview asciiOnly=$isAsciiOnly"
        )
        bytes
    }

    /**
     * Fetch a pending Welcome message for a conversation we've been added to
     * by a peer. Called by the orchestrator sync loop (sync.rs) whenever a
     * conversation appears on the server but the MLS group doesn't yet exist
     * locally.
     *
     * Uses the consolidated `getGroupState` lexicon with `include="welcome"`
     * — same endpoint iOS uses (CatbirdMLSCore's MLSAPIClient.getWelcome).
     *
     * Error contract with Rust:
     *   - HTTP 404: Welcome was never issued or was deleted → throw
     *     `OrchestratorBridgeException.ServerException(404, ...)`. The
     *     orchestrator treats this as a device-sync scenario and falls
     *     back to External Commit.
     *   - HTTP 410: Welcome was expired/consumed → status 410 (same
     *     handling as 404).
     *   - Any other non-2xx: throw `ServerException` with the real status
     *     so the recovery loop logs it as a transport failure.
     *   - 200 but no welcome bytes: also surface as 404 — the server
     *     returned the group state but has no pending Welcome for us.
     */
    override fun getWelcome(convoId: String): ByteArray = runBlocking {
        assertNotMain()
        val response = atProtoClient.blue.catbird.mlsChat.getGroupState(
            BlueCatbirdMlsChatGetGroupStateParameters(
                convoId = convoId,
                include = "welcome",
                keyPackageHashes = localKeyPackageHashesForWelcome(),
                deviceId = currentDeviceUuidOrNull(),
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

        val welcomeBytes = response.data?.welcome?.data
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

    private fun currentDeviceUuidOrNull(): String? {
        val userDid = currentDid() ?: return null
        return credentialStore.getDeviceUuid(userDid)?.takeIf { it.isNotBlank() }
    }

    private fun localKeyPackageHashesForWelcome(): List<String> =
        try {
            mlsClientProvider.get().getContext().debugListKeyPackageHashes()
        } catch (e: Throwable) {
            Timber.w(e, "getWelcome: failed to list local key package hashes")
            emptyList()
        }

    /**
     * Submit an External Commit to join/rejoin a conversation.
     *
     * Called by the orchestrator's recovery path (force_rejoin_unlocked) when
     * the local MLS state is missing or desynced. Posts to `commitGroupChange`
     * with `action = "externalCommit"` (matching iOS and the server's handler
     * in mls-ds `commit_group_change.rs:608`).
     *
     * Error contract:
     *   - HTTP 409 (epoch race): throw `ServerException(409, ...)` — the
     *     orchestrator retries without burning an attempt slot.
     *   - HTTP 429 (rate limit): throw `ServerException(429, ...)` — the
     *     orchestrator treats it as rate-limited, not a failure.
     *   - Other non-2xx: throw `ServerException` with the real status.
     */
    override fun processExternalCommit(
        convoId: String,
        commitData: ByteArray,
        groupInfo: ByteArray?,
        confirmationTag: String?,
    ): FfiProcessExternalCommitResult = runBlocking {
        assertNotMain()
        Timber.i(
            "processExternalCommit($convoId) ENTER commit=${commitData.size}B groupInfo=${groupInfo?.size ?: 0}B confTag=${confirmationTag?.length ?: 0}ch",
        )

        // Defensive gate: refuse to submit an External Commit if this user
        // has 0 key packages published on the server. Rejoining without
        // KPs produces a leaf node that peers can't communicate with and
        // cascades into iOS auto-reset on the shared group. MLSInitializer
        // verifies KPs at startup, but a mid-session rejoin could still
        // race the replenish flow — this is belt-and-suspenders.
        val kpAvailable = try {
            getKeyPackageStats().available
        } catch (e: Throwable) {
            Timber.w(e, "processExternalCommit($convoId): KP gate query failed; treating as 0")
            0u
        }
        if (kpAvailable == 0u) {
            Timber.e(
                "processExternalCommit($convoId) REFUSED: 0 key packages published. " +
                    "Rejoin without KPs would produce a ghost leaf node and poison " +
                    "the group for peers. Caller should publish KPs first."
            )
            throw OrchestratorBridgeException.ServerException(
                412u,
                "{\"error\":\"NoKeyPackagesPublished\",\"message\":\"Refusing rejoin: device has 0 published key packages.\"}",
            )
        }

        val idemKey = UUID.randomUUID().toString()
        val confTagBytes = confirmationTag?.let { tag ->
            try {
                Base64.decode(tag, Base64.NO_WRAP)
            } catch (e: IllegalArgumentException) {
                Timber.w("processExternalCommit($convoId): invalid base64 confirmation tag, dropping")
                null
            }
        }

        val response = try {
            atProtoClient.blue.catbird.mlsChat.commitGroupChange(
                BlueCatbirdMlsChatCommitGroupChangeInput(
                    convoId = convoId,
                    action = "externalCommit",
                    memberDids = null,
                    commit = Bytes(commitData),
                    welcome = null,
                    groupInfo = groupInfo?.let { Bytes(it) },
                    keyPackageHashes = null,
                    deviceId = null,
                    pendingAdditionId = null,
                    idempotencyKey = idemKey,
                    confirmationTag = confTagBytes?.let { Bytes(it) },
                )
            )
        } catch (e: Throwable) {
            Timber.e(e, "processExternalCommit($convoId) threw during HTTP call")
            throw e
        }

        val output = response.data
        if (output == null) {
            val code = response.responseCode
            val errorBody = response.errorBody ?: ""
            if (code == 429) {
                // Parse the structured rate-limit body so the deferred-recovery
                // loop can schedule a precise retry. We still throw
                // `OrchestratorBridgeException.ServerException(429u, body)`
                // across the FFI so the Rust orchestrator's `is_rate_limited`
                // path preserves the rejoin attempt slot
                // (catbird-mls/src/orchestrator/recovery.rs:1272-1279).
                // MLSRecoveryManager re-parses the same body on the way back
                // out to schedule the retry — see scheduleExternalCommitRetry.
                val rl = parseRateLimitedException(errorBody)
                Timber.w(
                    "processExternalCommit($convoId) rate-limited: HTTP 429 " +
                        "retryAfterSeconds=${rl?.retryAfterSeconds ?: 6} " +
                        "scope=${rl?.scope ?: "convo"} body=$errorBody",
                )
            } else {
                Timber.e(
                    "processExternalCommit($convoId) failed: HTTP $code body=$errorBody",
                )
            }
            throw OrchestratorBridgeException.ServerException(
                code.toUShort(),
                errorBody,
            )
        }
        val newEpoch = (output.newEpoch ?: 0).toULong()
        val rejoinedAt = output.rejoinedAt?.toString() ?: Instant.now().toString()
        Timber.i(
            "processExternalCommit($convoId): success newEpoch=$newEpoch",
        )
        FfiProcessExternalCommitResult(
            epoch = newEpoch,
            rejoinedAt = rejoinedAt,
            // No sequencer receipt in the commitGroupChange response body — the
            // server delivers receipts on a separate path. Nullable; the Rust
            // orchestrator's equivocation check skips when receipt is null.
            receipt = null,
        )
    }

    override fun reportRecoveryFailure(
        convoId: String,
        failureType: String,
        epochAuthenticator: String?,
        failureMode: String?,
    ) = runBlocking {
        assertNotMain()
        val response = try {
            atProtoClient.blue.catbird.mlsChat.reportRecoveryFailure(
                BlueCatbirdMlsChatReportRecoveryFailureInput(
                    convoId = convoId,
                    failureType = failureType,
                    failureMode = failureMode,
                    epochAuthenticator = epochAuthenticator,
                )
            )
        } catch (e: Throwable) {
            Timber.e(
                e,
                "reportRecoveryFailure($convoId, $failureType, mode=$failureMode) threw during HTTP call",
            )
            throw e
        }

        val code = response.responseCode
        val output = response.data
        when {
            code == 200 && output != null -> {
                Timber.i(
                    "reportRecoveryFailure($convoId, $failureType, mode=$failureMode): " +
                        "recorded=${output.recorded} " +
                        "autoReset=${output.autoResetTriggered} count=${output.failureCount}/${output.memberCount}",
                )
            }
            code == 403 -> {
                // NotMember — local state is stale. Treat as Ok per dispatch:
                // the orchestrator should not retry; recovery is already terminal.
                Timber.w(
                    "reportRecoveryFailure($convoId): HTTP 403 (NotMember) — stale membership, " +
                        "treating as recorded body=${response.errorBody}",
                )
            }
            else -> {
                Timber.e(
                    "reportRecoveryFailure($convoId, $failureType, mode=$failureMode): " +
                        "HTTP $code body=${response.errorBody}",
                )
                throw OrchestratorBridgeException.ServerException(
                    code.toUShort(),
                    response.errorBody ?: "",
                )
            }
        }
        Unit
    }

    /**
     * Upload an encrypted group metadata (or avatar) blob to the server.
     *
     * Called by the orchestrator after sealing a metadata blob at a new
     * epoch. The server stores opaque ciphertext keyed by the
     * client-generated [blobLocator] (which doubles as the idempotency
     * key) — it never sees plaintext. Mirrors the fetch path in
     * `MLSGroupMetadataResolver` but in the write direction.
     *
     * Error contract: any non-2xx surfaces as
     * `OrchestratorBridgeException.ServerException` so the orchestrator
     * can retry/observe the failure.
     */
    override fun putGroupMetadataBlob(
        convoId: String,
        groupIdHex: String,
        blobLocator: String,
        ciphertext: ByteArray,
        kind: String,
        metadataVersion: ULong,
        resetGeneration: Int?,
    ) = runBlocking {
        assertNotMain()
        val response = try {
            atProtoClient.blue.catbird.mlsChat.putGroupMetadataBlob(
                BlueCatbirdMlsChatPutGroupMetadataBlobInput(
                    data = ciphertext,
                ),
                BlueCatbirdMlsChatPutGroupMetadataBlobParameters(
                    blobLocator = blobLocator,
                    groupId = groupIdHex,
                    convoId = convoId,
                    resetGeneration = resetGeneration,
                    metadataVersion = metadataVersion.toInt(),
                    kind = kind,
                ),
            )
        } catch (e: Throwable) {
            Timber.e(
                e,
                "putGroupMetadataBlob($convoId, kind=$kind) threw during HTTP call",
            )
            throw e
        }

        val output = response.data
        if (output == null) {
            val code = response.responseCode
            Timber.e(
                "putGroupMetadataBlob($convoId, kind=$kind, locator=${blobLocator.take(8)}…): " +
                    "HTTP $code body=${response.errorBody}",
            )
            throw OrchestratorBridgeException.ServerException(
                code.toUShort(),
                response.errorBody ?: "",
            )
        }

        Timber.i(
            "putGroupMetadataBlob($convoId, kind=$kind): stored ${output.size}B " +
                "locator=${output.blobLocator.take(8)}…",
        )
        Unit
    }

    /**
     * Fetch an encrypted group metadata blob from the server.
     *
     * Called by the orchestrator when it needs the raw ciphertext for a
     * metadata blob (kind = "metadata"); decryption happens in Rust. Scoped
     * to [convoId] so it survives MLS group rotations, with [groupIdHex]
     * supplied for the crypto context. Mirrors the read path in
     * `MLSGroupMetadataResolver.fetchAndDecryptMetadataBlob`.
     *
     * Error contract: any non-2xx (or 200-with-empty-body) surfaces as
     * `OrchestratorBridgeException.ServerException`.
     */
    override fun getGroupMetadataBlob(
        convoId: String,
        groupIdHex: String,
        blobLocator: String,
    ): ByteArray = runBlocking {
        assertNotMain()
        val response = try {
            atProtoClient.blue.catbird.mlsChat.getGroupMetadataBlob(
                BlueCatbirdMlsChatGetGroupMetadataBlobParameters(
                    blobLocator = blobLocator,
                    convoId = convoId,
                    groupId = groupIdHex,
                    kind = "metadata",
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

        Timber.i(
            "getGroupMetadataBlob($convoId, locator=${blobLocator.take(8)}…): " +
                "fetched ${bytes.size}B",
        )
        bytes
    }

    override fun commitGroupChange(
        convoId: String,
        commitData: ByteArray,
        action: String,
        confirmationTag: String?,
    ) = runBlocking {
        assertNotMain()
        Timber.i("commitGroupChange($convoId, action=$action) commit=${commitData.size}B confTag=${confirmationTag?.length ?: 0}")

        val confTagBytes = confirmationTag?.let { tag ->
            try {
                android.util.Base64.decode(tag, android.util.Base64.NO_WRAP)
            } catch (e: IllegalArgumentException) {
                Timber.w("commitGroupChange($convoId): invalid base64 confirmation tag, dropping")
                null
            }
        }

        val response = try {
            atProtoClient.blue.catbird.mlsChat.commitGroupChange(
                BlueCatbirdMlsChatCommitGroupChangeInput(
                    convoId = convoId,
                    action = action,
                    memberDids = null,
                    commit = Bytes(commitData),
                    welcome = null,
                    groupInfo = null,
                    keyPackageHashes = null,
                    deviceId = null,
                    pendingAdditionId = null,
                    idempotencyKey = UUID.randomUUID().toString(),
                    confirmationTag = confTagBytes?.let { Bytes(it) },
                )
            )
        } catch (e: Throwable) {
            Timber.e(e, "commitGroupChange($convoId, action=$action) threw during HTTP call")
            throw e
        }

        val code = response.responseCode
        if (code != 200) {
            val errorBody = response.errorBody ?: ""
            Timber.e("commitGroupChange($convoId, action=$action) failed: HTTP $code body=$errorBody")
            throw OrchestratorBridgeException.ServerException(
                code.toUShort(),
                errorBody,
            )
        }
        Timber.i("commitGroupChange($convoId, action=$action) success")
    }

    // ── OrchestratorCredentialCallback ──────────────────────────────────

    override fun storeSigningKey(userDid: String, keyData: ByteArray) {
        assertNotMain()
        credentialStore.storeSigningKey(userDid, keyData)
    }

    override fun getSigningKey(userDid: String): ByteArray? {
        assertNotMain()
        return credentialStore.getSigningKey(userDid)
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
        return buildCleanChatSigningAuthority(
            authenticatedDid = sessionManager.getSession()?.did,
            userDid = userDid,
            transcript = transcript,
            keyId = keyId,
            binding = credentialStore.getDeviceAuthBinding(userDid),
            authGeneration = credentialStore.deviceAuthGeneration(userDid),
            publicKey = credentialStore.getSigningPublicKey(userDid),
            sign = { did, bytes ->
                mlsClientProvider.get().getContext().signWithIdentityKey(did, bytes)
            },
        )
    }

    override fun deleteSigningKey(userDid: String) {
        assertNotMain()
        credentialStore.deleteSigningKey(userDid)
    }

    override fun storeMlsDid(userDid: String, mlsDid: String) {
        assertNotMain()
        credentialStore.storeMlsDid(userDid, mlsDid)
    }

    override fun getMlsDid(userDid: String): String? {
        assertNotMain()
        return credentialStore.getMlsDid(userDid)
    }

    override fun storeDeviceUuid(userDid: String, uuid: String) {
        assertNotMain()
        credentialStore.storeOrchestratorDeviceId(userDid, uuid)
    }

    override fun getDeviceUuid(userDid: String): String? {
        assertNotMain()
        return credentialStore.getDeviceUuid(userDid)
    }

    override fun hasCredentials(userDid: String): Boolean {
        assertNotMain()
        return credentialStore.hasCredentials(userDid)
    }

    override fun clearAll(userDid: String) {
        assertNotMain()
        credentialStore.clearAll(userDid)
    }

    override fun getAuthorizedDeviceKeys(userDid: String): List<ByteArray>? {
        assertNotMain()
        return resolveAuthorizedDeviceKeysForFfi(authorizedDeviceKeyResolver, userDid)
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    private fun currentDeviceId(): String {
        val userDid = currentDid() ?: return ""
        return credentialStore.getDeviceUuid(userDid) ?: ""
    }

    /**
     * Insert or update the conversation + member rows from a server convo
     * view WITHOUT hydrating profile info. Profile hydration is done by
     * [ProfileRepository.fetchProfiles], which writes handle/displayName/
     * avatar into MemberEntity via memberDao.updateProfileInfoByDid(). We
     * split the two phases because fetchProfiles needs the member rows to
     * exist first (it updates by DID without inserting).
     */
    private suspend fun upsertConversationFromServerInitial(
        convo: blue.catbird.petrel.generated.BlueCatbirdMlsChatDefsConvoView,
        myDid: String?,
    ) {
        val lastMessageAt = convo.lastMessageAt?.toString()?.toEpochMillisOrNull()?.let { Date(it) }
        val existing = conversationDao.getConversation(convo.conversationId)
        val userDid = myDid ?: sessionManager.getSession()?.did ?: return
        val groupIdBytes = hexToBytes(convo.groupId) ?: convo.groupId.toByteArray()
        val serverResetGeneration = convo.resetGeneration ?: 0

        if (existing == null) {
            // New row from server: seed lastKnownResetGeneration with whatever
            // the server currently reports so we don't false-flag on first sync.
            conversationDao.insertConversation(
                ConversationEntity(
                    conversationID = convo.conversationId,
                    currentUserDID = userDid,
                    groupId = groupIdBytes,
                    epoch = convo.epoch.toLong(),
                    // Phase F: convo.metadata removed from the lexicon.
                    // Title/description come from the encrypted blob via
                    // MLSGroupMetadataResolver after bootstrap; leave null
                    // here and let finalize fill in.
                    title = null,
                    avatarURL = null,
                    createdAt = Date(),
                    updatedAt = Date(),
                    lastMessageAt = lastMessageAt,
                    description = null,
                    lastKnownResetGeneration = serverResetGeneration,
                )
            )
        } else {
            // Reset detection per spec §6.2 / §8.6: if the server bumped
            // resetGeneration since we last synced, the admin (or the server's
            // 67%-quorum auto-reset path) created a fresh MLS group. Flag
            // RESET_PENDING so MLSRecoveryManager.runDeferredRecovery picks it
            // up at the end of this sync cycle (spec §6.2 step 7).
            val adoptingReset = serverResetGeneration > existing.lastKnownResetGeneration
            val staleServerView = serverResetGeneration < existing.lastKnownResetGeneration
            if (adoptingReset) {
                Timber.w(
                    "reset detected for ${convo.conversationId}: " +
                        "gen ${existing.lastKnownResetGeneration} → $serverResetGeneration",
                )
                // Graft item 2: tenant-bound, and the same monotonic authority
                // commit the FFI callback uses — it advances
                // lastKnownResetGeneration in the SAME statement, so the
                // separate `setLastKnownResetGeneration` write below is gone.
                val updated = conversationDao.setResetPendingForUser(
                    conversationID = convo.conversationId,
                    userDID = userDid,
                    pendingNewGroupId = convo.groupId,
                    pendingResetGeneration = serverResetGeneration,
                    pendingResetNotifiedAtMs = System.currentTimeMillis(),
                )
                if (updated != 1) {
                    // The predicate rejects stale generations by not matching.
                    // Losing to a concurrent commit of the SAME reset is fine;
                    // anything else means authority moved under us.
                    val raced = conversationDao.getConversationForUser(
                        convo.conversationId,
                        userDid,
                    )
                    val alreadyAtOrBeyond = raced != null && (
                        (raced.resetPending &&
                            raced.pendingResetGeneration == serverResetGeneration &&
                            raced.pendingNewGroupId == convo.groupId) ||
                            raced.lastKnownResetGeneration >= serverResetGeneration
                        )
                    if (!alreadyAtOrBeyond) {
                        storageFailure("Server reset authority changed during persistence")
                    }
                }
            }

            // Phase F: convo.metadata is gone from the lexicon — keep the
            // existing title/description rather than null-blanking; the
            // encrypted v2 resolver (MLSGroupMetadataResolver) is the source
            // of truth for fresh metadata.
            if (adoptingReset || existing.resetPending || staleServerView) {
                // Graft item 2 / storage.rs:209: the server view already names
                // the SUCCESSOR group, but the durable conversation-to-group
                // mapping must survive until the join lands and the strict
                // predecessor is deleted. Refresh display metadata only —
                // `completeResetPendingForUser` is what projects the successor
                // into `groupId`, under its exact generation + target CAS.
                //
                // `staleServerView` gets the same treatment: a lagging server
                // page must never drag the mapping (or the high-water mark)
                // backwards.
                conversationDao.updateConversationServerMetadata(
                    conversationID = convo.conversationId,
                    userDID = userDid,
                    title = existing.title,
                    avatarURL = existing.avatarURL,
                    updatedAt = Date(),
                    lastMessageAt = lastMessageAt ?: existing.lastMessageAt,
                    description = existing.description,
                )
            } else {
                // Equal generation and no reset in flight: the server and the
                // local row must already agree on the mapping. If they don't,
                // something published a group change without a reset — fail
                // closed rather than silently repoint the conversation.
                if (!existing.groupId.contentEquals(groupIdBytes)) {
                    storageFailure("Equal-generation server view conflicts with adopted MLS mapping")
                }
                val updated = conversationDao.updateConversationServerFieldsIfAuthorityUnchanged(
                    conversationID = convo.conversationId,
                    userDID = userDid,
                    expectedGroupId = existing.groupId,
                    serverGroupId = groupIdBytes,
                    expectedResetGeneration = existing.lastKnownResetGeneration,
                    epoch = convo.epoch.toLong(),
                    title = existing.title,
                    avatarURL = existing.avatarURL,
                    updatedAt = Date(),
                    lastMessageAt = lastMessageAt ?: existing.lastMessageAt,
                    description = existing.description,
                )
                if (updated != 1) {
                    // A reset landed between the read and the CAS. Downgrade to
                    // the metadata-only write instead of forcing the mapping.
                    val raced = conversationDao.getConversationForUser(
                        convo.conversationId,
                        userDid,
                    ) ?: storageFailure("Conversation owner changed during server sync")
                    if (raced.resetPending ||
                        raced.lastKnownResetGeneration > existing.lastKnownResetGeneration
                    ) {
                        conversationDao.updateConversationServerMetadata(
                            conversationID = convo.conversationId,
                            userDID = userDid,
                            title = existing.title,
                            avatarURL = existing.avatarURL,
                            updatedAt = Date(),
                            lastMessageAt = lastMessageAt ?: existing.lastMessageAt,
                            description = existing.description,
                        )
                    } else {
                        storageFailure("MLS mapping authority changed during server sync")
                    }
                }
            }
        }

        // Re-insert members (full refresh each sync to catch add/remove).
        // Preserve any handle/displayName/avatar already cached on an existing
        // row so the UI doesn't flash between placeholder and hydrated.
        val now = Date()
        val existingMembers = memberDao.getActiveMembersList(convo.conversationId)
            .associateBy { it.did }

        // Diff existing vs incoming members BEFORE the destructive refresh below
        // so we can append membership events. Mirrors iOS
        // `MLSStorage.recordMembershipEvent` behavior — local-only audit log,
        // since the server has no per-user history endpoint.
        recordMembershipDiff(
            conversationId = convo.conversationId,
            currentUserDID = userDid,
            epoch = convo.epoch.toLong(),
            existing = existingMembers,
            incoming = convo.members,
            timestamp = now,
        )

        memberDao.deleteAllMembersForConversation(convo.conversationId)
        convo.members.forEachIndexed { index, m ->
            val userDidStr = m.userDid.toString()
            val cached = existingMembers[userDidStr]
            memberDao.insertMember(
                MemberEntity(
                    memberID = "${convo.conversationId}:${m.did}",
                    conversationID = convo.conversationId,
                    currentUserDID = userDid,
                    did = userDidStr,
                    handle = cached?.handle,
                    displayName = cached?.displayName,
                    avatar = cached?.avatar,
                    leafIndex = m.leafIndex ?: index,
                    addedAt = cached?.addedAt ?: now,
                    updatedAt = now,
                    isActive = true,
                    role = if (m.isAdmin) "admin" else "member",
                )
            )
        }
    }

    /**
     * Diff the previous member set against the incoming sync result and
     * append events for adds, removes, and role changes. Best-effort: the
     * server doesn't tell us who initiated a commit, so [actorDID] stays null
     * — we only know the *effect*, not the actor. The local user can be
     * inferred at the call site (leave/promote/etc.) if/when we wire that.
     */
    private suspend fun recordMembershipDiff(
        conversationId: String,
        currentUserDID: String,
        epoch: Long,
        existing: Map<String, MemberEntity>,
        incoming: List<blue.catbird.petrel.generated.BlueCatbirdMlsChatDefsMemberView>,
        timestamp: Date,
    ) {
        val incomingByDid = incoming.associateBy { it.userDid.toString() }
        val events = mutableListOf<MembershipEventEntity>()

        // Joins: present in incoming, absent in existing.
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

        // Leaves/removes: present in existing, absent in incoming.
        // Without server-side actor metadata we can't distinguish self-leave
        // from admin-removal. iOS hits the same wall.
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

        // Role changes: present in both, role differs.
        incomingByDid.forEach { (did, incomingMember) ->
            val prev = existing[did] ?: return@forEach
            val wasAdmin = prev.role == MemberEntity.ROLE_ADMIN
            val isAdmin = incomingMember.isAdmin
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

    /**
     * Called after profile fetch finishes. Reads the enriched member rows
     * and derives a display title/avatar for the conversation, which are
     * then written into ConversationEntity so the existing
     * ConversationListScreen binding picks them up without any UI change.
     */
    private suspend fun finalizeConversationDisplay(
        convo: blue.catbird.petrel.generated.BlueCatbirdMlsChatDefsConvoView,
        myDid: String?,
    ) {
        val existing = conversationDao.getConversation(convo.conversationId) ?: return
        val members = memberDao.getActiveMembersList(convo.conversationId)
        val otherMembers = members.filter { it.did != myDid }

        // Resolve MLS group metadata in two tiers:
        //   1. v2 encrypted-blob path (mirrors iOS). Reads the current
        //      epoch metadata key + `MetadataReference` from the
        //      group's AppDataDictionary, fetches the encrypted blob
        //      from mls-ds, decrypts via the Rust FFI, and (if
        //      present) decrypts the avatar to a local cache file.
        //   2. Legacy v1 on-chain extension (type 0xff00) carried
        //      directly in GroupContext. Used as fallback for groups
        //      created before v2.
        // Both paths are best-effort — any failure returns null and
        // we fall back to server plaintext metadata or DID-list.
        val v2Metadata = try {
            groupMetadataResolver.resolve(existing.groupId)
        } catch (e: Exception) {
            Timber.w(e, "v2 metadata resolve threw for ${existing.conversationID}")
            null
        }
        // Phase F: legacy 0xff00 fallback removed. Title/description come
        // exclusively from the v2 encrypted resolver
        // (MLSGroupMetadataResolver), with a member-list fallback when the
        // bootstrap hasn't run yet.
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
                else -> null // groups: no 1:1 avatar; UI can render an avatar cluster later
            }

        // Graft item 2: this was always a display-only refresh (it echoed
        // `existing.groupId` / `existing.epoch` straight back), but it went
        // through the mapping writer and was not tenant-bound. Say what it
        // means and scope it to the owner.
        conversationDao.updateConversationServerMetadata(
            conversationID = convo.conversationId,
            userDID = existing.currentUserDID,
            title = displayTitle,
            avatarURL = displayAvatar,
            updatedAt = Date(),
            lastMessageAt = existing.lastMessageAt,
            description = displayDescription,
        )
    }

    // `readDecryptedGroupMetadata` (legacy 0xff00 reader on the MLS
    // context) deleted in Phase F. The encrypted v2 resolver
    // (`MLSGroupMetadataResolver`) is the only path — it fetches the
    // encrypted blob from the DS via `getGroupMetadataBlob` and decrypts
    // it locally with the per-epoch metadata key.

    private fun ByteArray.toHexShort(): String =
        take(8).joinToString("") { "%02x".format(it) } + "…"

    /**
     * Converts a group_id String received from the Rust FFI into a raw
     * ByteArray for storage. The canonical FFI representation is lowercase
     * hex (matches iOS + what `hex::decode` in the Rust orchestrator expects).
     * Falls back to the legacy raw-UTF8 encoding for any existing rows where
     * `String(groupId)` stored garbled bytes, so we don't break on migration.
     */
    private fun groupIdFromFfi(groupId: String): ByteArray =
        hexToBytes(groupId) ?: groupId.toByteArray()

    companion object {
        private const val HEX = "0123456789abcdef"

        /**
         * Graft item 7: per-(tenant, conversation) serialization for the four
         * reset-authority callbacks. UniFFI delivers these on arbitrary FFI
         * threads, and each is a read/compare/write over the same row. Held
         * only across the compare-and-write, never across FFI or HTTP.
         *
         * Process-scoped by design — it is a companion, so a second
         * MLSPlatformLayer instance (test reopen, Hilt re-provision) shares it.
         * It does not cover a second PROCESS; the DAO predicates remain the
         * durable guard and every writer re-classifies its 0-row outcome.
         */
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
        )
        // Must match what the Rust core (catbird-mls) actually uses when it
        // generates key packages + creates groups. The server (mls-ds)
        // validates this string against the same value — mismatch yields
        // InvalidCipherSuite on createConvo/registerDevice. See
        // mls-ds/server/src/models.rs:113 and catbird-mls binary symbols
        // for the canonical suite name.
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

// `GroupMetadataJson` (mirror of the retired Rust `GroupMetadata` struct
// at the deleted `catbird-mls/src/group_metadata.rs:0xff00` extension)
// removed in Phase F. Encrypted v2 metadata uses `GroupMetadataV1`
// shapes from the encrypted blob, decoded inside
// `MLSGroupMetadataResolver`.

// ── Extension mappers ───────────────────────────────────────────────────

private suspend fun ConversationEntity.toFfiView(memberDao: MemberDao) = FfiConversationView(
    // Canonical FFI representation: lowercase hex. MUST match what the Rust
    // orchestrator expects when it calls `hex::decode(&convo.group_id)` (e.g.
    // sync.rs:213, messaging.rs:73). A previous version used `String(groupId)`
    // which UTF-8-decoded the cryptographic bytes into garbage and made every
    // `hex::decode` in Rust silently return Err — so sync entered the init
    // block but could never get the FFI epoch or call join_or_rejoin.
    groupId = groupId.joinToString("") { "%02x".format(it) },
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
)

/**
 * Minimal FFI view for when the conversation isn't in the DB yet. Used as
 * a fallback from createConversation before the DB upsert completes.
 */
private fun blue.catbird.petrel.generated.BlueCatbirdMlsChatDefsConvoView.toBareFfiView(): FfiConversationView =
    FfiConversationView(
        groupId = groupId,
        conversationId = conversationId,
        epoch = epoch.toULong(),
        members = members.map {
            FfiMemberView(did = it.userDid.toString(), role = if (it.isAdmin) "admin" else "member")
        },
        // Phase F: convo.metadata removed from the lexicon. Fresh names /
        // descriptions are filled in by MLSGroupMetadataResolver after the
        // encrypted bootstrap; this bare view ships nulls.
        name = null,
        description = null,
        avatarUrl = null,
        createdAt = createdAt.toString(),
        updatedAt = lastMessageAt?.toString(),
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
