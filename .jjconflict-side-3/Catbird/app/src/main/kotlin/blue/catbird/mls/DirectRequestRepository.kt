package blue.catbird.mls

import androidx.room.withTransaction
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.entity.DirectRequestDraftEntity
import blue.catbird.data.local.db.entity.DirectRequestEntity
import blue.catbird.data.local.db.entity.MessageEntity
import java.time.Instant
import java.util.Date
import blue.catbird.di.DatabaseProvider
import blue.catbird.di.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Host drafts and replayable display. All request decisions remain in the shared Rust authority. */
@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class DirectRequestRepository @Inject constructor(
    private val accounts: AccountManager,
    private val databases: DatabaseProvider,
    private val client: MLSClient,
    @IoDispatcher private val dispatcher: CoroutineDispatcher,
) {
    private val requestMutations = Mutex()

    fun observeOwner(): Flow<String?> = accounts.currentDid

    fun owner(): String = accounts.currentDid.value?.takeIf { it.isNotBlank() }
        ?: error("Sign in to use encrypted messages")

    private fun requireOwner(expected: String) {
        check(owner() == expected) { "The messaging account changed" }
        MlsCallbackAccountContext.check(expected)
    }

    private suspend fun <T> withRuntime(owner: String, action: suspend () -> T): T {
        requireOwner(owner)
        val operation = client.captureAccountOperation(owner)
        return operation.run { withContext(dispatcher) { requireOwner(owner); action().also { requireOwner(owner) } } }
    }

    private suspend fun <T> protectedTransaction(db: MLSDatabase, owner: String, action: suspend () -> T): T =
        db.withTransaction { requireOwner(owner); action().also { requireOwner(owner) } }

    fun observe(conversationID: String): Flow<DirectRequestEntity?> {
        return accounts.currentDid.flatMapLatest { owner ->
            if (owner == null) flowOf(null)
            else databases.getDatabase(owner).directRequestDao().observeView(owner, conversationID).onStart { emit(null) }
        }
    }

    fun observeRequests(): Flow<List<DirectRequestEntity>> {
        return accounts.currentDid.flatMapLatest { owner ->
            if (owner == null) flowOf(emptyList())
            else databases.getDatabase(owner).directRequestDao().views(owner).onStart { emit(emptyList()) }
        }
    }

    fun observeDrafts(): Flow<List<DirectRequestDraftEntity>> {
        return accounts.currentDid.flatMapLatest { owner ->
            if (owner == null) flowOf(emptyList())
            else databases.getDatabase(owner).directRequestDao().drafts(owner).onStart { emit(emptyList()) }
        }
    }

    suspend fun draft(draftID: String, expectedOwner: String = owner()): DirectRequestDraftEntity? = withContext(dispatcher) {
        val owner = expectedOwner
        requireOwner(owner)
        val draft = databases.getDatabase(owner).directRequestDao().draft(owner, draftID)
        requireOwner(owner)
        draft
    }

    suspend fun createDraft(recipientDID: String, draftID: String = UUID.randomUUID().toString(), expectedOwner: String = owner()): DirectRequestDraftEntity =
        withContext(dispatcher) {
            val owner = expectedOwner
            requireOwner(owner)
            require(recipientDID != owner && recipientDID.startsWith("did:"))
            val db = databases.getDatabase(owner)
            protectedTransaction(db, owner) {
                requireOwner(owner)
                db.directRequestDao().draft(owner, draftID)?.also {
                    require(it.recipientDID == recipientDID) { "Draft recipient cannot change" }
                } ?: DirectRequestDraftEntity(owner, draftID, recipientDID, "", updatedAtMs = System.currentTimeMillis()).also {
                    db.directRequestDao().insertDraft(it)
                }
            }
        }

    suspend fun createInvitationDraft(conversationID: String, recipientDID: String,
        expectedOwner: String = owner()): DirectRequestDraftEntity = withRuntime(expectedOwner) {
        requireOwner(expectedOwner)
        val reference = requireNotNull(guardFfi("getGroupInvitationReference") {
            client.requestBridgeFor(expectedOwner).getGroupInvitationReference(conversationID, recipientDID)
        }) { "A current group invitation could not be verified" }
        require(reference.conversationId == conversationID && reference.recipientDid == recipientDID)
        requireOwner(expectedOwner)
        val draft = DirectRequestDraftEntity(expectedOwner, UUID.randomUUID().toString(), recipientDID, "",
            updatedAtMs = System.currentTimeMillis(), invitationJSON = invitationReferenceJson(reference).toString())
        val db = databases.getDatabase(expectedOwner)
        protectedTransaction(db, expectedOwner) { db.directRequestDao().insertDraft(draft) }
        draft
    }

    /** Separate explicit send after ExistingDirect. Unknown ordinary sends never mint a retry ID. */
    suspend fun sendInvitationNote(draftID: String, expectedOwner: String = owner()): String = withRuntime(expectedOwner) {
        requestMutations.withLock {
            requireOwner(expectedOwner)
            val db = databases.getDatabase(expectedOwner)
            val draft = requireNotNull(db.directRequestDao().draft(expectedOwner, draftID))
            check(draft.phase == "existing") { "Inspect the conversation before attempting this note again" }
            val cid = requireNotNull(draft.conversationID)
            val reference = parseInvitationReference(Json.parseToJsonElement(requireNotNull(draft.invitationJSON)))
            check(ordinarySendAllowed(cid, expectedOwner)) { "This direct conversation is waiting for acceptance" }
            val payload = invitationNotePayload(draft.text, reference)
            requireOwner(expectedOwner)
            protectedTransaction(db, expectedOwner) {
                check(db.directRequestDao().updateOutcome(expectedOwner, draftID, "noteUnknown", draft.requestID, cid, null,
                    null, System.currentTimeMillis()) == 1)
            }
            val sent = guardFfi("sendInvitationNotePayload") {
                client.requestOrchestratorFor(expectedOwner).sendPayloadResultJson(cid, payload)
            }.message
            requireOwner(expectedOwner)
            check(sent.conversationId == cid && sent.senderDid == expectedOwner)
            protectedTransaction(db, expectedOwner) {
                check(db.directRequestDao().updateOutcome(expectedOwner, draftID, "sent", draft.requestID, cid, sent.id,
                    null, System.currentTimeMillis()) == 1)
            }
            cid
        }
    }

    suspend fun editDraft(draftID: String, text: String, expectedOwner: String = owner()) = withContext(dispatcher) {
        require(text.toByteArray(Charsets.UTF_8).size <= 16_384) { "Message is too long" }
        val owner = expectedOwner
        requireOwner(owner)
        check(databases.getDatabase(owner).directRequestDao().editDraft(owner, draftID, text, System.currentTimeMillis()) == 1) {
            "Wait for this request's outcome before editing its message"
        }
    }

    suspend fun send(draftID: String, expectedOwner: String = owner()): DirectRequestOutcome = withRuntime(expectedOwner) {
        val owner = expectedOwner
        requireOwner(owner)
        requestMutations.withLock { requireOwner(owner); sendLocked(owner, draftID) }
    }

    private suspend fun sendLocked(owner: String, draftID: String): DirectRequestOutcome {
        val db = databases.getDatabase(owner)
        val draft = protectedTransaction(db, owner) {
            val draft = requireNotNull(db.directRequestDao().draft(owner, draftID))
            check(draft.phase in setOf("draft", "unknown", "retryable")) { "This request attempt already has an outcome" }
            require(draft.text.isNotBlank()) { "Write a message first" }
            requireOwner(owner)
            // Freeze the host input before entering FFI. If the process dies
            // before Rust persists intent, start with these exact bytes safely
            // creates it; if intent exists, Rust resumes that same draft.
            db.directRequestDao().updateOutcome(owner, draftID, "unknown", draft.requestID,
                draft.conversationID, draft.firstMessageID, null, System.currentTimeMillis())
            draft
        }
        val result = guardFfi("startDirectRequest") {
            client.requestBridgeFor(owner).startDirectRequest(
                DirectRequestInput(draftID, draft.recipientDID, draft.text, draft.invitationJSON?.let { parseInvitationReference(Json.parseToJsonElement(it)) }),
            )
        }
        requireOwner(owner)
        saveOutcome(db, owner, draftID, result)
        if (result is DirectRequestOutcome.RequestSent) {
            try { refresh(result.conversationId, expectedOwner = owner) } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Publication is already proven. A failed presentation refresh
                // must not turn that result into an ambiguous send failure.
            }
        }
        return result
    }

    suspend fun cancel(draftID: String, expectedOwner: String = owner()): DirectRequestOutcome = withRuntime(expectedOwner) {
        val owner = expectedOwner
        requireOwner(owner)
        requestMutations.withLock { requireOwner(owner); cancelLocked(owner, draftID) }
    }

    private suspend fun cancelLocked(owner: String, draftID: String): DirectRequestOutcome {
        val db = databases.getDatabase(owner)
        val result = guardFfi("cancelDirectRequest") {
            client.requestBridgeFor(owner).cancelDirectRequest(draftID)
        }
        requireOwner(owner)
        saveOutcome(db, owner, draftID, result)
        return result
    }

    private suspend fun saveOutcome(db: MLSDatabase, owner: String, draftID: String, result: DirectRequestOutcome) = protectedTransaction(db, owner) {
        val old = requireNotNull(db.directRequestDao().draft(owner, draftID))
        val update = when (result) {
            is DirectRequestOutcome.RequestSent -> old.copy(phase = "sent", requestID = result.requestId,
                conversationID = result.conversationId, firstMessageID = result.messageId, errorCode = null)
            is DirectRequestOutcome.OutcomeUnknown -> old.copy(phase = "unknown", requestID = result.requestId)
            is DirectRequestOutcome.ExistingDirect -> old.copy(phase = "existing", conversationID = result.conversationId)
            is DirectRequestOutcome.Retryable -> old.copy(phase = "retryable", errorCode = result.code)
            is DirectRequestOutcome.TerminalNotPublished -> old.copy(phase = "terminal", requestID = result.requestId, errorCode = result.code)
        }
        check(db.directRequestDao().updateOutcome(owner, draftID, update.phase, update.requestID,
            update.conversationID, update.firstMessageID, update.errorCode, System.currentTimeMillis()) == 1)
    }

    suspend fun refresh(conversationID: String, expectedOwner: String = owner()): DirectRequestView = withRuntime(expectedOwner) {
        val owner = expectedOwner
        requireOwner(owner)
        val db = databases.getDatabase(owner)
        val view = guardFfi("refreshRequestPreview") {
            client.requestBridgeFor(owner).refreshRequestPreview(conversationID)
        }
        requireOwner(owner)
        require(view.conversationId == conversationID)
        persistView(db, owner, view)
        view
    }

    /** Hydrates only native-verified protected views; absence never deletes Room history. */
    suspend fun hydrate(expectedOwner: String = owner()): List<DirectRequestView> = withRuntime(expectedOwner) {
        val owner = expectedOwner
        requireOwner(owner)
        val db = databases.getDatabase(owner)
        val views = guardFfi("listDirectRequestViews") {
            client.requestBridgeFor(owner).listDirectRequestViews()
        }
        requireOwner(owner)
        for (view in views) persistView(db, owner, view)
        views
    }

    private suspend fun persistView(db: MLSDatabase, owner: String, view: DirectRequestView) {
        val conversationID = view.conversationId
        require(view.generation <= Long.MAX_VALUE.toULong() && view.stateVersion <= Long.MAX_VALUE.toULong())
        protectedTransaction(db, owner) {
            val old = db.directRequestDao().view(owner, conversationID)
            if (old != null && (view.generation.toLong() < old.generation ||
                (view.generation.toLong() == old.generation && view.stateVersion.toLong() < old.stateVersion))) {
                return@protectedTransaction
            }
            requireOwner(owner)
            val introduction = view.introduction
            require(introduction == null || (introduction.epoch <= Long.MAX_VALUE.toULong() &&
                introduction.sequenceNumber in 1uL..Long.MAX_VALUE.toULong()))
            val ready = view.preview as? RequestPreview.Ready
            val unavailable = view.preview as? RequestPreview.Unavailable
            val invitation = ready?.invitation?.let { reference ->
                buildJsonObject {
                    put("authorityDid", reference.authorityDid)
                    put("conversationId", reference.conversationId)
                    put("invitationTransitionId", reference.invitationTransitionId)
                    put("invitedByDid", reference.invitedByDid)
                    put("invitedByDeviceId", reference.invitedByDeviceId)
                    put("recipientDid", reference.recipientDid)
                }.toString()
            }
            db.directRequestDao().putView(DirectRequestEntity(
                owner, conversationID, view.firstMessageId, view.consent.name, view.crypto.name,
                ready?.text, unavailable?.code, invitation,
                introduction?.let { it.senderDid == owner } ?: old?.isOwnIntroduction ?: when (view.consent) {
                    RequestConsent.OUTGOING_PENDING -> true
                    RequestConsent.INCOMING_PENDING -> false
                    else -> null
                },
                view.capabilities.canPreview, view.capabilities.canAccept, view.capabilities.canClose,
                view.capabilities.canSend, view.capabilities.canEmitReceipts, view.capabilities.canAdminister,
                view.generation.toLong(), view.stateVersion.toLong(), System.currentTimeMillis(),
                introduction?.senderDid, introduction?.senderDeviceId, introduction?.receivedAt,
                introduction?.epoch?.toLong(), introduction?.sequenceNumber?.toLong(),
            ))
            if (view.consent == RequestConsent.ACCEPTED && ready != null && introduction != null &&
                view.firstMessageId != null && db.conversationDao().getConversationForUser(conversationID, owner) != null) {
                projectAcceptedIntroduction(db, owner, view.firstMessageId!!, conversationID,
                    ready.invitation?.let { invitationNotePayload(ready.text, it) } ?: ready.text, introduction)
            }
        }
    }

    private suspend fun projectAcceptedIntroduction(db: MLSDatabase, owner: String, messageID: String,
        conversationID: String, text: String, metadata: RequestIntroductionMetadata) {
        val existing = db.messageDao().getMessage(messageID)
        if (existing != null) {
            check(existing.currentUserDID == owner && existing.conversationID == conversationID &&
                existing.senderDID == metadata.senderDid && existing.epoch == metadata.epoch.toLong() &&
                existing.sequenceNumber == metadata.sequenceNumber.toLong()) { "First message identity conflict" }
            return
        }
        // Preserve the regular encrypted-message storage format. Failure keeps
        // the verified request preview available and retries projection later.
        val context = client.requestContextFor(owner)
        val encrypted = guardFfi("encryptRequestIntroductionForStorage") {
            context.encryptMessagePayload(conversationID, text.toByteArray(Charsets.UTF_8))
        }
        val previous = db.messageDao().findLastHmac(owner, conversationID)
        val hmac = guardFfi("authenticateRequestIntroductionStorage") {
            context.computeMessageHmac(conversationID, previous, messageID, encrypted)
        }
        requireOwner(owner)
        db.messageDao().insertMessage(MessageEntity(messageID = messageID, currentUserDID = owner,
            conversationID = conversationID, senderDID = metadata.senderDid,
            sentAt = Date.from(Instant.parse(metadata.receivedAt)), epoch = metadata.epoch.toLong(),
            sequenceNumber = metadata.sequenceNumber.toLong(), isSent = metadata.senderDid == owner,
            isDelivered = true, payloadEncrypted = encrypted, entryHmac = hmac, payloadKeyVersion = 1))
    }

    suspend fun accept(conversationID: String, expectedOwner: String = owner()): DirectRequestView = withRuntime(expectedOwner) {
        val owner = expectedOwner
        requireOwner(owner)
        val current = refresh(conversationID, expectedOwner = owner)
        check(current.capabilities.canAccept) { "This request cannot be accepted" }
        guardFfi("acceptConversation") { client.requestOrchestratorFor(owner).acceptConversation(conversationID) }
        requireOwner(owner)
        refresh(conversationID, expectedOwner = owner)
    }

    suspend fun pendingGroupInvitation(conversationID: String, expectedOwner: String = owner()): Boolean = withRuntime(expectedOwner) {
        requireOwner(expectedOwner)
        val pending = client.pendingGroupInvitationFor(expectedOwner, conversationID)
        requireOwner(expectedOwner)
        pending
    }

    suspend fun acceptGroupInvitation(conversationID: String, expectedOwner: String = owner()) = withRuntime(expectedOwner) {
        check(pendingGroupInvitation(conversationID, expectedOwner)) { "No current group invitation" }
        requireOwner(expectedOwner)
        guardFfi("acceptGroupInvitation") { client.requestOrchestratorFor(expectedOwner).acceptConversation(conversationID) }
        requireOwner(expectedOwner)
    }

    suspend fun ordinarySendAllowed(conversationID: String, expectedOwner: String = owner()): Boolean = withRuntime(expectedOwner) {
        val owner = expectedOwner
        requireOwner(owner)
        val result = guardFfi("ensureConversationReady") {
            client.requestOrchestratorFor(owner).ensureConversationReady(conversationID)
        }
        requireOwner(owner)
        result.sendAllowed
    }

    suspend fun close(conversationID: String, expectedOwner: String = owner()): DirectRequestView = withRuntime(expectedOwner) {
        val owner = expectedOwner
        requireOwner(owner)
        val view = guardFfi("closeDirectRequest") {
            client.requestBridgeFor(owner).closeDirectRequest(conversationID)
        }
        requireOwner(owner)
        check(view.conversationId == conversationID && view.consent == RequestConsent.CLOSED)
        persistView(databases.getDatabase(owner), owner, view)
        view
    }

    suspend fun deliveryEnabled(expectedOwner: String = owner()): Boolean? = withRuntime(expectedOwner) {
        val owner = expectedOwner
        requireOwner(owner)
        val result = guardFfi("getDirectRequestDeliveryEnabled") {
            client.requestBridgeFor(owner).getDirectRequestDeliveryEnabled()
        }
        requireOwner(owner)
        result
    }

    suspend fun setDeliveryEnabled(enabled: Boolean, expectedOwner: String = owner()): Unit = withRuntime(expectedOwner) {
        val owner = expectedOwner
        requireOwner(owner)
        guardFfi("setDirectRequestDeliveryEnabled") {
            client.requestBridgeFor(owner).setDirectRequestDeliveryEnabled(enabled)
        }
        requireOwner(owner)
        // Native success requires the exact retained publication revision to be acknowledged.
    }

}
