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
import blue.catbird.mls.chatv2.ChatGatewayClient
import blue.catbird.mls.chatv2.ChatGatewayRequest
import blue.catbird.petrel.generated.blue
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.Bytes
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.BlueCatbirdChatDefsAddressableDevice
import blue.catbird.petrel.generated.BlueCatbirdChatDefsApplicationAad
import blue.catbird.petrel.generated.BlueCatbirdChatDefsApplicationEntry
import blue.catbird.petrel.generated.BlueCatbirdChatDefsApplicationSendBody
import blue.catbird.petrel.generated.BlueCatbirdChatDefsCanonicalDatetime
import blue.catbird.petrel.generated.BlueCatbirdChatDefsConversationCoordinates
import blue.catbird.petrel.generated.BlueCatbirdChatDefsConversationEntry
import blue.catbird.petrel.generated.BlueCatbirdChatDefsConversationInventoryItem
import blue.catbird.petrel.generated.BlueCatbirdChatDefsConversationState
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsCipherSuite
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsConversationKind
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsLifecycle
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsMemberRole
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsParticipantStatus
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsProtocolVersion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDeviceEnrollmentBody
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDeviceRevocationBody
import blue.catbird.petrel.generated.BlueCatbirdChatDefsKeyPackageArtifact
import blue.catbird.petrel.generated.BlueCatbirdChatDefsKeyPackageReplenishmentBody
import blue.catbird.petrel.generated.BlueCatbirdChatDefsMetadataAuthorProof
import blue.catbird.petrel.generated.BlueCatbirdChatDefsMetadataCryptoContext
import blue.catbird.petrel.generated.BlueCatbirdChatDefsMetadataSnapshot
import blue.catbird.petrel.generated.BlueCatbirdChatDefsMlsAadPriorContext
import blue.catbird.petrel.generated.BlueCatbirdChatDefsParticipantView
import blue.catbird.petrel.generated.BlueCatbirdChatDefsPrivateApplicationMessage
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedApplicationSend
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedApplicationSendBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedCommitTransitionBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedDeviceEnrollment
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedDeviceEnrollmentBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedDeviceRevocation
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedDeviceRevocationBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedKeyPackageReplenishment
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedKeyPackageReplenishmentBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedLeafRecoveryFulfillmentBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedLeaveCommitFulfillmentBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedMetadataTransitionBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedParticipantAcceptanceBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatGetBlobParameters
import blue.catbird.petrel.generated.BlueCatbirdChatGetConversationStateParameters
import blue.catbird.petrel.generated.BlueCatbirdChatGetConversationsParameters
import blue.catbird.petrel.generated.BlueCatbirdChatGetDevicesParameters
import blue.catbird.petrel.generated.BlueCatbirdChatGetEntriesParameters
import blue.catbird.petrel.generated.BlueCatbirdChatGetOwnDevicesParameters
import blue.catbird.petrel.generated.BlueCatbirdChatReplenishKeyPackagesInput
import blue.catbird.petrel.generated.BlueCatbirdChatRevokeDeviceInput
import blue.catbird.petrel.generated.BlueCatbirdChatSendMessageInput
import blue.catbird.petrel.generated.getConversationState
import blue.catbird.petrel.generated.getConversations
import blue.catbird.petrel.generated.getDevices
import blue.catbird.petrel.generated.getEntries
import blue.catbird.petrel.generated.getOwnDevices
import blue.catbird.petrel.generated.replenishKeyPackages
import blue.catbird.petrel.generated.revokeDevice
import blue.catbird.petrel.generated.getBlob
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
    private val chatGatewayClient: ChatGatewayClient,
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

    fun clearResetPending(conversationId: String) = runBlocking {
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
        val deviceUuid = currentDeviceUuidOrNull()
        if (deviceUuid.isNullOrBlank()) {
            Timber.w("getConversations skipped: no registered MLS device UUID")
            return@runBlocking FfiConversationListPage(conversations = emptyList(), cursor = null)
        }
        val response = atProtoClient.blue.catbird.chat.getConversations(
            BlueCatbirdChatGetConversationsParameters(
                actorDeviceId = deviceUuid,
                pageCursor = cursor,
                limit = limit.toInt(),
            )
        )
        val output = response.data
        if (output == null) {
            Timber.e("getConversations failed: HTTP ${response.responseCode} body=${response.errorBody}")
            return@runBlocking FfiConversationListPage(conversations = emptyList(), cursor = null)
        }

        val myDid = currentDid()
        val states = mutableListOf<BlueCatbirdChatDefsConversationState>()
        output.items.forEach { item ->
            when (item) {
                is BlueCatbirdChatDefsConversationInventoryItem.ConversationInventoryState -> {
                    val state = item.value.state
                    states += state
                    upsertConversationFromServerInitial(state, myDid)
                }
                is BlueCatbirdChatDefsConversationInventoryItem.ConversationRemovalTombstone -> {
                    val tombstone = item.value
                    Timber.i("getConversations: removal tombstone for ${tombstone.conversationId}")
                    conversationDao.deleteConversationById(tombstone.conversationId)
                    memberDao.deleteAllMembersForConversation(tombstone.conversationId)
                }
                is BlueCatbirdChatDefsConversationInventoryItem.ConversationCloseTombstone -> {
                    val tombstone = item.value
                    Timber.i("getConversations: close tombstone for ${tombstone.conversationId}")
                    conversationDao.deleteConversationById(tombstone.conversationId)
                    memberDao.deleteAllMembersForConversation(tombstone.conversationId)
                }
                is BlueCatbirdChatDefsConversationInventoryItem.Unexpected -> {
                    Timber.d("getConversations: unexpected inventory item")
                }
            }
        }
        Timber.i(
            "getConversations: returned ${states.size} active conversations (nextPageCursor=${output.nextPageCursor})"
        )

        // Phase 2: hydrate profile info
        val uniqueUserDids = states
            .flatMap { it.participants.map { m -> m.userDid.toString() } }
            .distinct()
        if (uniqueUserDids.isNotEmpty()) {
            Timber.d("getConversations: hydrating ${uniqueUserDids.size} unique profiles")
            profileRepository.fetchProfiles(uniqueUserDids)
        }

        // Phase 3: derive display title/avatar
        states.forEach { state ->
            finalizeConversationDisplay(state, myDid)
        }

        val ffiConvos = states.mapNotNull { state ->
            conversationDao.getConversation(state.coordinates.conversationId)?.toFfiView(memberDao)
        }
        FfiConversationListPage(conversations = ffiConvos, cursor = output.nextPageCursor)
    }

    override fun createConversation(
        groupId: String, initialMembers: List<String>?,
        metadataName: String?, metadataDescription: String?,
        commitData: ByteArray?, welcomeData: ByteArray?,
    ): FfiCreateConversationResult {
        assertNotMain()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: createConversation requires Rust-prepared signed creation request",
        )
    }

    override fun requestWelcomeReissue(
        convoId: String,
        recipientDeviceDid: String,
        reason: String,
    ) {
        assertNotMain()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: requestWelcomeReissue requires Rust-prepared signed recovery request",
        )
    }

    override fun leaveConversation(convoId: String) {
        assertNotMain()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: leaveConversation requires Rust-prepared signed leave transition",
        )
    }

    override fun addMembers(
        convoId: String, memberDids: List<String>,
        commitData: ByteArray, welcomeData: ByteArray?,
    ): FfiAddMembersResult {
        assertNotMain()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: addMembers requires Rust-prepared signed add transition",
        )
    }

    override fun addMembersWithIdempotency(
        convoId: String, memberDids: List<String>,
        commitData: ByteArray, welcomeData: ByteArray?,
        idempotencyKey: String,
    ): FfiAddMembersResult {
        assertNotMain()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: addMembersWithIdempotency requires Rust-prepared signed add transition",
        )
    }

    override fun removeMembers(
        convoId: String, memberDids: List<String>, commitData: ByteArray,
    ) {
        assertNotMain()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: removeMembers requires Rust-prepared signed remove transition",
        )
    }

    override fun sendMessage(
        convoId: String, ciphertext: ByteArray, epoch: ULong, msgId: String,
    ): FfiSendMessageResponse {
        assertNotMain()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: sendMessage requires Rust-prepared signed message request",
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
        val deviceUuid = currentDeviceUuidOrNull()
        if (deviceUuid.isNullOrBlank()) {
            Timber.w("getMessages skipped: no registered MLS device UUID")
            return@runBlocking FfiMessagesPage(envelopes = emptyList(), cursor = null)
        }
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
        val afterSeq = effectiveCursor?.toIntOrNull() ?: 0
        val response = atProtoClient.blue.catbird.chat.getEntries(
            BlueCatbirdChatGetEntriesParameters(
                actorDeviceId = deviceUuid,
                conversationId = convoId,
                afterSeq = afterSeq,
                limit = limit.toInt(),
            )
        )
        val output = response.data
        if (output == null) {
            Timber.e("getMessages failed: HTTP ${response.responseCode} body=${response.errorBody}")
            return@runBlocking FfiMessagesPage(envelopes = emptyList(), cursor = null)
        }
        val envelopes = output.entries.mapNotNull { entry ->
            when (entry) {
                is BlueCatbirdChatDefsConversationEntry.ApplicationEntry -> {
                    val app = entry.value
                    val sendBody = (app.signedRequest.body as? BlueCatbirdChatDefsSignedApplicationSendBodyUnion.ApplicationSendBody)?.value
                    val ciphertext = sendBody?.applicationMessage?.bytes?.data ?: ByteArray(0)
                    val senderDid = sendBody?.actorDid?.toString() ?: ""
                    FfiIncomingEnvelope(
                        conversationId = app.conversationId,
                        senderDid = senderDid,
                        ciphertext = ciphertext,
                        timestamp = app.receivedAt.toString(),
                        serverMessageId = app.entryId,
                    )
                }
                is BlueCatbirdChatDefsConversationEntry.CommitEntry -> {
                    val commit = entry.value
                    val commitBody = (commit.signedRequest.body as? BlueCatbirdChatDefsSignedCommitTransitionBodyUnion.CommitTransitionBody)?.value
                    val bytes = commitBody?.commit?.bytes?.data ?: ByteArray(0)
                    val senderDid = commitBody?.actorDid?.toString() ?: ""
                    FfiIncomingEnvelope(
                        conversationId = commit.conversationId,
                        senderDid = senderDid,
                        ciphertext = bytes,
                        timestamp = commit.receivedAt.toString(),
                        serverMessageId = commit.entryId,
                    )
                }
                is BlueCatbirdChatDefsConversationEntry.LeafRecoveryFulfillmentEntry -> {
                    val recovery = entry.value
                    val recoveryBody = (recovery.signedRequest.body as? BlueCatbirdChatDefsSignedLeafRecoveryFulfillmentBodyUnion.LeafRecoveryFulfillmentBody)?.value
                    val bytes = recoveryBody?.commit?.bytes?.data ?: ByteArray(0)
                    val senderDid = recoveryBody?.actorDid?.toString() ?: ""
                    FfiIncomingEnvelope(
                        conversationId = recovery.conversationId,
                        senderDid = senderDid,
                        ciphertext = bytes,
                        timestamp = recovery.receivedAt.toString(),
                        serverMessageId = recovery.entryId,
                    )
                }
                is BlueCatbirdChatDefsConversationEntry.LeaveCommitFulfillmentEntry -> {
                    val leave = entry.value
                    val leaveBody = (leave.signedRequest.body as? BlueCatbirdChatDefsSignedLeaveCommitFulfillmentBodyUnion.LeaveCommitFulfillmentBody)?.value
                    val bytes = leaveBody?.commit?.bytes?.data ?: ByteArray(0)
                    val senderDid = leaveBody?.actorDid?.toString() ?: ""
                    FfiIncomingEnvelope(
                        conversationId = leave.conversationId,
                        senderDid = senderDid,
                        ciphertext = bytes,
                        timestamp = leave.receivedAt.toString(),
                        serverMessageId = leave.entryId,
                    )
                }
                else -> null
            }
        }
        val returnedCursor = output.nextAfterSeq.toString()
        if (shouldPersistCursor) {
            mlsLastSyncedSeqFromCursor(returnedCursor)?.let { lastSyncedSeq ->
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
    ) = publishKeyPackages(listOf(keyPackage), cipherSuite, expiresAt, deviceId)

    override fun publishKeyPackages(
        keyPackages: List<ByteArray>,
        cipherSuite: String,
        expiresAt: String,
        deviceId: String?,
    ) {
        assertNotMain()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: key package replenishment requires Rust-prepared signed replenishment request",
        )
    }

    override fun getKeyPackages(
        actorDeviceId: String,
        dids: List<String>,
    ): List<FfiKeyPackageRef> {
        assertNotMain()
        if (dids.isEmpty()) return emptyList()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: v2 getDevices returns addressability metadata; raw key package fetching is not supported on this endpoint",
        )
    }

    override fun getKeyPackageStats(): FfiKeyPackageStats = runBlocking {
        assertNotMain()
        val deviceUuid = currentDeviceUuidOrNull()
            ?: throw OrchestratorBridgeException.Credential("No registered MLS device UUID for getKeyPackageStats")
        val response = atProtoClient.blue.catbird.chat.getOwnDevices(
            BlueCatbirdChatGetOwnDevicesParameters(
                actorDeviceId = deviceUuid,
                limit = 20,
            )
        )
        val output = response.data
            ?: throw OrchestratorBridgeException.ServerException(
                response.responseCode.toUShort(),
                response.errorBody.orEmpty(),
            )
        val ownDevice = output.items.firstOrNull { it.device.deviceId == deviceUuid }?.device
            ?: throw OrchestratorBridgeException.Credential("Device $deviceUuid not found in own devices")
        val available = ownDevice.availablePackageCount.toUInt()
        val total = (ownDevice.availablePackageCount + ownDevice.reservedPackageCount).toUInt()
        FfiKeyPackageStats(
            available = available,
            total = total,
        )
    }

    override fun syncKeyPackages(
        localHashes: List<String>, deviceId: String,
    ): FfiKeyPackageSyncResult {
        assertNotMain()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: syncKeyPackages is not supported on this protocol version",
        )
    }

    override fun registerDevice(
        deviceUuid: String, deviceName: String, mlsDid: String,
        signatureKey: ByteArray, keyPackages: List<ByteArray>,
        preparedRequestBody: ByteArray,
    ): FfiDeviceInfo = runBlocking {
        assertNotMain()
        if (preparedRequestBody.isEmpty()) {
            throw OrchestratorBridgeException.Api("ProtocolUpgradeRequired: missing canonical enrollment body")
        }
        val response = chatGatewayClient.call(
            ChatGatewayRequest(
                nsid = "blue.catbird.chat.enrollDevice",
                method = "POST",
                headers = emptyMap(),
                body = preparedRequestBody,
            ),
        )
        if (response.status !in 200..299) {
            val code = response.status
            Timber.e("enrollDevice failed: HTTP $code")
            if (code == 429) {
                throw DeviceLimitReachedException("Too many devices. Remove one in settings.")
            }
            throw OrchestratorBridgeException.ServerException(
                code.toUShort(),
                response.body,
            )
        }
        val device = Json.parseToJsonElement(response.body).jsonObject["device"]
            ?.jsonObject
            ?: throw OrchestratorBridgeException.Api("Invalid enrollDevice response")
        fun requiredString(name: String): String = device[name]?.jsonPrimitive?.content
            ?: throw OrchestratorBridgeException.Api("Invalid enrollDevice response: missing $name")
        val returnedDeviceId = requiredString("deviceId")
        if (returnedDeviceId != deviceUuid) {
            throw OrchestratorBridgeException.Credential("Server substituted the client device ID")
        }
        val userDid = currentDid()
            ?: throw OrchestratorBridgeException.Credential("Authenticated DID unavailable")
        credentialStore.storeDeviceUuid(userDid, deviceUuid)
        credentialStore.storeServerDeviceId(userDid, returnedDeviceId)
        credentialStore.storeMlsDid(userDid, mlsDid)
        credentialStore.storeSigningPublicKey(userDid, signatureKey)
        val authGeneration = device["authGeneration"]?.jsonPrimitive?.content?.toLongOrNull()
            ?: throw OrchestratorBridgeException.Api("Invalid enrollDevice response: missing authGeneration")
        val enrolledAt = device["createdAt"]?.jsonPrimitive?.content
            ?: throw OrchestratorBridgeException.Api("Invalid enrollDevice response: missing createdAt")
        credentialStore.recordServerEnrollment(userDid, returnedDeviceId, authGeneration, enrolledAt)
        val signaturePublicKey = device["signaturePublicKey"]?.jsonObject
            ?.get("\$bytes")?.jsonPrimitive?.content
            ?.let { Base64.decode(it, Base64.DEFAULT) }
        FfiDeviceInfo(
            deviceId = returnedDeviceId,
            mlsDid = mlsDid,
            deviceUuid = deviceUuid,
            createdAt = device["createdAt"]?.jsonPrimitive?.content,
            keyId = device["keyId"]?.jsonPrimitive?.content,
            signaturePublicKey = signaturePublicKey,
            authGeneration = authGeneration,
            status = device["status"]?.jsonPrimitive?.content,
            availablePackageCount = device["availablePackageCount"]?.jsonPrimitive?.content
                ?.toUIntOrNull(),
            reservedPackageCount = device["reservedPackageCount"]?.jsonPrimitive?.content
                ?.toUIntOrNull(),
        )
    }

    override fun listDevices(actorDeviceId: String): List<FfiDeviceInfo> = runBlocking {
        assertNotMain()
        val response = chatGatewayClient.call(
            ChatGatewayRequest(
                nsid = "blue.catbird.chat.getOwnDevices",
                method = "GET",
                headers = emptyMap(),
                body = null,
                queryItems = listOf("actorDeviceId" to actorDeviceId),
            ),
        )
        if (response.status !in 200..299) {
            throw OrchestratorBridgeException.ServerException(
                response.status.toUShort(),
                response.body,
            )
        }
        val items = Json.parseToJsonElement(response.body).jsonObject["items"]?.jsonArray
            ?: throw OrchestratorBridgeException.Api("Invalid getOwnDevices response")
        items.map { item ->
            val dev = item.jsonObject["device"]?.jsonObject ?: item.jsonObject
            fun optionalString(name: String) = dev[name]?.jsonPrimitive?.content
            FfiDeviceInfo(
                deviceId = optionalString("deviceId").orEmpty(),
                mlsDid = optionalString("mlsDid").orEmpty(),
                deviceUuid = optionalString("deviceId").orEmpty(),
                createdAt = optionalString("createdAt"),
                keyId = optionalString("keyId"),
                signaturePublicKey = dev["signaturePublicKey"]?.jsonObject
                    ?.get("\$bytes")?.jsonPrimitive?.content
                    ?.let { Base64.decode(it, Base64.DEFAULT) },
                authGeneration = optionalString("authGeneration")?.toLongOrNull(),
                status = optionalString("status"),
                availablePackageCount = optionalString("availablePackageCount")?.toUIntOrNull(),
                reservedPackageCount = optionalString("reservedPackageCount")?.toUIntOrNull(),
            )
        }
    }

    override fun removeDevice(deviceId: String) {
        assertNotMain()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: removeDevice requires Rust-prepared signed revocation request",
        )
    }

    override fun publishGroupInfo(convoId: String, groupInfo: ByteArray) {
        assertNotMain()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: GroupInfo publication is retired on this protocol version",
        )
    }

    override fun getGroupInfo(convoId: String): ByteArray {
        assertNotMain()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: GroupInfo cannot be fetched directly on this protocol version; use Welcome or leaf recovery",
        )
    }

    override fun getWelcome(convoId: String): ByteArray {
        assertNotMain()
        throw OrchestratorBridgeException.ServerException(
            404u,
            "No welcome available for convo $convoId",
        )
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

    override fun processExternalCommit(
        convoId: String,
        commitData: ByteArray,
        groupInfo: ByteArray?,
        confirmationTag: String?,
    ): FfiProcessExternalCommitResult {
        assertNotMain()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: processExternalCommit requires Rust-prepared signed transition",
        )
    }

    override fun reportRecoveryFailure(
        convoId: String,
        failureType: String,
        epochAuthenticator: String?,
        failureMode: String?,
    ) {
        assertNotMain()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: reportRecoveryFailure requires Rust-prepared signed recovery report",
        )
    }

    override fun putGroupMetadataBlob(
        convoId: String,
        groupIdHex: String,
        blobLocator: String,
        ciphertext: ByteArray,
        kind: String,
        metadataVersion: ULong,
        resetGeneration: Int?,
    ) {
        assertNotMain()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: putGroupMetadataBlob requires Rust-prepared signed blob upload preparation",
        )
    }

    override fun getGroupMetadataBlob(
        convoId: String,
        groupIdHex: String,
        blobLocator: String,
    ): ByteArray = runBlocking {
        assertNotMain()
        val deviceUuid = currentDeviceUuidOrNull()
            ?: throw OrchestratorBridgeException.Credential("No registered MLS device UUID for getGroupMetadataBlob")
        val response = try {
            atProtoClient.blue.catbird.chat.getBlob(
                BlueCatbirdChatGetBlobParameters(
                    actorDeviceId = deviceUuid,
                    blobId = blobLocator,
                )
            )
        } catch (e: Exception) {
            throw OrchestratorBridgeException.ServerException(
                500u,
                e.message ?: "Failed to get group metadata blob",
            )
        }
        val bytes = response.data?.data
        if (bytes == null || bytes.isEmpty()) {
            val code = (if (response.responseCode == 200) 404 else response.responseCode).toUShort()
            throw OrchestratorBridgeException.ServerException(
                code,
                response.errorBody.orEmpty(),
            )
        }
        bytes
    }

    override fun commitGroupChange(
        convoId: String,
        commitData: ByteArray,
        action: String,
        confirmationTag: String?,
    ) {
        assertNotMain()
        throw OrchestratorBridgeException.Api(
            "ProtocolUpgradeRequired: commitGroupChange requires Rust-prepared signed transition request",
        )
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
        credentialStore.storeDeviceUuid(userDid, uuid)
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
        state: BlueCatbirdChatDefsConversationState,
        myDid: String?,
    ) {
        val lastMessageAt: Date? = null
        val convoId = state.coordinates.conversationId
        val existing = conversationDao.getConversation(convoId)
        val userDid = myDid ?: sessionManager.getSession()?.did ?: return
        val groupIdBytes = state.coordinates.groupId.data
        val serverResetGeneration = state.coordinates.generation

        if (existing == null) {
            conversationDao.insertConversation(
                ConversationEntity(
                    conversationID = convoId,
                    currentUserDID = userDid,
                    groupId = groupIdBytes,
                    epoch = state.coordinates.epoch.toLong(),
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
            val adoptingReset = serverResetGeneration > existing.lastKnownResetGeneration
            val staleServerView = serverResetGeneration < existing.lastKnownResetGeneration
            if (adoptingReset) {
                Timber.w(
                    "reset detected for $convoId: " +
                        "gen ${existing.lastKnownResetGeneration} → $serverResetGeneration",
                )
                val updated = conversationDao.setResetPendingForUser(
                    conversationID = convoId,
                    userDID = userDid,
                    pendingNewGroupId = groupIdBytes.joinToString("") { "%02x".format(it) },
                    pendingResetGeneration = serverResetGeneration,
                    pendingResetNotifiedAtMs = System.currentTimeMillis(),
                )
                if (updated != 1) {
                    val raced = conversationDao.getConversationForUser(
                        convoId,
                        userDid,
                    )
                    val alreadyAtOrBeyond = raced != null && (
                        (raced.resetPending &&
                            raced.pendingResetGeneration == serverResetGeneration &&
                            raced.pendingNewGroupId == groupIdBytes.joinToString("") { "%02x".format(it) }) ||
                            raced.lastKnownResetGeneration >= serverResetGeneration
                        )
                    if (!alreadyAtOrBeyond) {
                        storageFailure("Server reset authority changed during persistence")
                    }
                }
            }

            if (adoptingReset || existing.resetPending || staleServerView) {
                conversationDao.updateConversationServerMetadata(
                    conversationID = convoId,
                    userDID = userDid,
                    title = existing.title,
                    avatarURL = existing.avatarURL,
                    updatedAt = Date(),
                    lastMessageAt = lastMessageAt ?: existing.lastMessageAt,
                    description = existing.description,
                )
            } else {
                if (!existing.groupId.contentEquals(groupIdBytes)) {
                    storageFailure("Equal-generation server view conflicts with adopted MLS mapping")
                }
                val updated = conversationDao.updateConversationServerFieldsIfAuthorityUnchanged(
                    conversationID = convoId,
                    userDID = userDid,
                    expectedGroupId = existing.groupId,
                    serverGroupId = groupIdBytes,
                    expectedResetGeneration = existing.lastKnownResetGeneration,
                    epoch = state.coordinates.epoch.toLong(),
                    title = existing.title,
                    avatarURL = existing.avatarURL,
                    updatedAt = Date(),
                    lastMessageAt = lastMessageAt ?: existing.lastMessageAt,
                    description = existing.description,
                )
                if (updated != 1) {
                    val raced = conversationDao.getConversationForUser(
                        convoId,
                        userDid,
                    ) ?: storageFailure("Conversation owner changed during server sync")
                    if (raced.resetPending ||
                        raced.lastKnownResetGeneration > existing.lastKnownResetGeneration
                    ) {
                        conversationDao.updateConversationServerMetadata(
                            conversationID = convoId,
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

        val now = Date()
        val existingMembers = memberDao.getActiveMembersList(convoId)
            .associateBy { it.did }

        recordMembershipDiff(
            conversationId = convoId,
            currentUserDID = userDid,
            epoch = state.coordinates.epoch.toLong(),
            existing = existingMembers,
            incoming = state.participants,
            timestamp = now,
        )

        memberDao.deleteAllMembersForConversation(convoId)
        state.participants.forEachIndexed { index, m ->
            val userDidStr = m.userDid.toString()
            val cached = existingMembers[userDidStr]
            val isActive = m.status == BlueCatbirdChatDefsDefsParticipantStatus.value_active && m.leafCount > 0
            memberDao.insertMember(
                MemberEntity(
                    memberID = "$convoId:$userDidStr",
                    conversationID = convoId,
                    currentUserDID = userDid,
                    did = userDidStr,
                    handle = cached?.handle,
                    displayName = cached?.displayName,
                    avatar = cached?.avatar,
                    leafIndex = index,
                    addedAt = cached?.addedAt ?: now,
                    updatedAt = now,
                    isActive = isActive,
                    role = if (m.role == BlueCatbirdChatDefsDefsMemberRole.value_admin) "admin" else "member",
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
        incoming: List<BlueCatbirdChatDefsParticipantView>,
        timestamp: Date,
    ) {
        val activeIncoming = incoming.filter {
            it.status == BlueCatbirdChatDefsDefsParticipantStatus.value_active && it.leafCount > 0
        }
        val incomingByDid = activeIncoming.associateBy { it.userDid.toString() }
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
            val isAdmin = incomingMember.role == BlueCatbirdChatDefsDefsMemberRole.value_admin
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
        state: BlueCatbirdChatDefsConversationState,
        myDid: String?,
    ) {
        val convoId = state.coordinates.conversationId
        val existing = conversationDao.getConversation(convoId) ?: return
        val members = memberDao.getActiveMembersList(convoId)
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
            conversationID = convoId,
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
private fun BlueCatbirdChatDefsConversationState.toBareFfiView(): FfiConversationView =
    FfiConversationView(
        groupId = coordinates.groupId.data.joinToString("") { "%02x".format(it) },
        conversationId = coordinates.conversationId,
        epoch = coordinates.epoch.toULong(),
        members = participants.filter {
            it.status == BlueCatbirdChatDefsDefsParticipantStatus.value_active && it.leafCount > 0
        }.map {
            FfiMemberView(did = it.userDid.toString(), role = if (it.role == BlueCatbirdChatDefsDefsMemberRole.value_admin) "admin" else "member")
        },
        name = null,
        description = null,
        avatarUrl = null,
        createdAt = Date().time.toString(),
        updatedAt = null,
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
