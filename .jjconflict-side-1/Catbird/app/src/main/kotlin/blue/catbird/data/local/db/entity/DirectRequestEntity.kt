package blue.catbird.data.local.db.entity

import androidx.room.Entity

/** Replayable presentation only. Native SQLCipher storage owns signed request authority. */
@Entity(tableName = "direct_request_drafts", primaryKeys = ["ownerUserDID", "draftID"])
data class DirectRequestDraftEntity(
    val ownerUserDID: String,
    val draftID: String,
    val recipientDID: String,
    val text: String,
    val phase: String = "draft",
    val requestID: String? = null,
    val conversationID: String? = null,
    val firstMessageID: String? = null,
    val errorCode: String? = null,
    val updatedAtMs: Long,
    val invitationJSON: String? = null,
)

/** Encrypted by the account's Room/SQLCipher database; never used as consent authority. */
@Entity(tableName = "direct_request_views", primaryKeys = ["ownerUserDID", "conversationID"])
data class DirectRequestEntity(
    val ownerUserDID: String,
    val conversationID: String,
    val firstMessageID: String?,
    val consent: String,
    val crypto: String,
    val previewText: String?,
    val unavailableCode: String?,
    val invitationJSON: String?,
    val isOwnIntroduction: Boolean?,
    val canPreview: Boolean,
    val canAccept: Boolean,
    val canClose: Boolean,
    val canSend: Boolean,
    val canEmitReceipts: Boolean,
    val canAdminister: Boolean,
    val generation: Long,
    val stateVersion: Long,
    val updatedAtMs: Long,
    val senderDID: String? = null,
    val senderDeviceID: String? = null,
    val receivedAt: String? = null,
    val epoch: Long? = null,
    val sequenceNumber: Long? = null,
)
