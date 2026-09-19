package blue.catbird.mls

import androidx.room.withTransaction
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.entity.DirectRequestDraftEntity
import blue.catbird.data.local.db.entity.DirectRequestEntity
import blue.catbird.di.DatabaseProvider
import blue.catbird.di.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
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
    fun observeOwner(): Flow<String?> = accounts.currentDid

    fun owner(): String = accounts.currentDid.value?.takeIf { it.isNotBlank() }
        ?: error("Sign in to use encrypted messages")

    private fun requireOwner(expected: String) {
        check(owner() == expected) { "The messaging account changed" }
    }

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

    suspend fun draft(draftID: String): DirectRequestDraftEntity? = withContext(dispatcher) {
        val owner = owner()
        databases.getDatabase(owner).directRequestDao().draft(owner, draftID)
    }

    suspend fun createDraft(recipientDID: String, draftID: String = UUID.randomUUID().toString()): DirectRequestDraftEntity =
        withContext(dispatcher) {
            val owner = owner()
            require(recipientDID != owner && recipientDID.startsWith("did:"))
            val db = databases.getDatabase(owner)
            db.withTransaction {
                requireOwner(owner)
                db.directRequestDao().draft(owner, draftID)?.also {
                    require(it.recipientDID == recipientDID) { "Draft recipient cannot change" }
                } ?: DirectRequestDraftEntity(owner, draftID, recipientDID, "", updatedAtMs = System.currentTimeMillis()).also {
                    db.directRequestDao().insertDraft(it)
                }
            }
        }

    suspend fun editDraft(draftID: String, text: String) = withContext(dispatcher) {
        require(text.toByteArray(Charsets.UTF_8).size <= 16_384) { "Message is too long" }
        val owner = owner()
        check(databases.getDatabase(owner).directRequestDao().editDraft(owner, draftID, text, System.currentTimeMillis()) == 1) {
            "Wait for this request's outcome before editing its message"
        }
    }

    suspend fun send(draftID: String): DirectRequestOutcome = withContext(dispatcher) {
        val owner = owner()
        val db = databases.getDatabase(owner)
        val draft = db.withTransaction {
            val draft = requireNotNull(db.directRequestDao().draft(owner, draftID))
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
                DirectRequestInput(draftID, draft.recipientDID, draft.text, null),
            )
        }
        requireOwner(owner)
        saveOutcome(db, owner, draftID, result)
        if (result is DirectRequestOutcome.RequestSent) {
            try { refresh(result.conversationId) } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Publication is already proven. A failed presentation refresh
                // must not turn that result into an ambiguous send failure.
            }
        }
        result
    }

    suspend fun cancel(draftID: String): DirectRequestOutcome = withContext(dispatcher) {
        val owner = owner()
        val db = databases.getDatabase(owner)
        val result = guardFfi("cancelDirectRequest") {
            client.requestBridgeFor(owner).cancelDirectRequest(draftID)
        }
        requireOwner(owner)
        saveOutcome(db, owner, draftID, result)
        result
    }

    private suspend fun saveOutcome(db: MLSDatabase, owner: String, draftID: String, result: DirectRequestOutcome) {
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

    suspend fun refresh(conversationID: String): DirectRequestView = withContext(dispatcher) {
        val owner = owner()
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
    suspend fun hydrate(): List<DirectRequestView> = withContext(dispatcher) {
        val owner = owner()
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
        db.withTransaction {
            val old = db.directRequestDao().view(owner, conversationID)
            if (old != null && (view.generation.toLong() < old.generation ||
                (view.generation.toLong() == old.generation && view.stateVersion.toLong() < old.stateVersion))) {
                return@withTransaction
            }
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
                old?.isOwnIntroduction ?: when (view.consent) {
                    RequestConsent.OUTGOING_PENDING -> true
                    RequestConsent.INCOMING_PENDING -> false
                    else -> null
                },
                view.capabilities.canPreview, view.capabilities.canAccept, view.capabilities.canClose,
                view.capabilities.canSend, view.capabilities.canEmitReceipts, view.capabilities.canAdminister,
                view.generation.toLong(), view.stateVersion.toLong(), System.currentTimeMillis(),
            ))
        }
    }

    suspend fun accept(conversationID: String): DirectRequestView = withContext(dispatcher) {
        val owner = owner()
        val current = refresh(conversationID)
        check(current.capabilities.canAccept) { "This request cannot be accepted" }
        guardFfi("acceptConversation") { client.requestOrchestratorFor(owner).acceptConversation(conversationID) }
        requireOwner(owner)
        refresh(conversationID)
    }

    suspend fun ordinarySendAllowed(conversationID: String): Boolean = withContext(dispatcher) {
        val owner = owner()
        val result = guardFfi("ensureConversationReady") {
            client.requestOrchestratorFor(owner).ensureConversationReady(conversationID)
        }
        requireOwner(owner)
        result.sendAllowed
    }

    suspend fun close(conversationID: String): DirectRequestView = withContext(dispatcher) {
        val owner = owner()
        val view = guardFfi("closeDirectRequest") {
            client.requestBridgeFor(owner).closeDirectRequest(conversationID)
        }
        requireOwner(owner)
        check(view.conversationId == conversationID && view.consent == RequestConsent.CLOSED)
        persistView(databases.getDatabase(owner), owner, view)
        view
    }

    suspend fun deliveryEnabled(): Boolean? = withContext(dispatcher) {
        val owner = owner()
        val result = guardFfi("getDirectRequestDeliveryEnabled") {
            client.requestBridgeFor(owner).getDirectRequestDeliveryEnabled()
        }
        requireOwner(owner)
        result
    }

    suspend fun setDeliveryEnabled(enabled: Boolean): Unit = withContext(dispatcher) {
        val owner = owner()
        guardFfi("setDirectRequestDeliveryEnabled") {
            client.requestBridgeFor(owner).setDirectRequestDeliveryEnabled(enabled)
        }
        requireOwner(owner)
        // Native success requires the exact retained publication revision to be acknowledged.
    }

}
