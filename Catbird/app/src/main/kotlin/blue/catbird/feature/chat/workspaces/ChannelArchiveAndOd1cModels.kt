package blue.catbird.feature.chat.workspaces

import androidx.compose.runtime.Immutable
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.feature.chat.ChatMessageItem
import blue.catbird.mls.ChannelArchiveIndexerConfig
import blue.catbird.mls.ChannelAuthOutageState
import blue.catbird.mls.ChannelEraStateDto
import blue.catbird.mls.ChannelHistoryVisibilityDto
import blue.catbird.mls.ChannelScrollbackPage
import blue.catbird.mls.ChannelScrollbackSource
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.ParsedMlsControlMessage
import blue.catbird.mls.VerifiedChannelArchiveMessage
import blue.catbird.mls.applyMlsTextEditToPayloadJson
import blue.catbird.mls.mlsMessageSummaryText
import blue.catbird.mls.parseMlsControlPayload
import blue.catbird.mls.parseMlsPayload

/**
 * Per-channel Wave 3 Partridge v2 archive, era state, and scrollback pagination state.
 */
@Immutable
data class ChannelArchiveScrollbackState(
    val conversationId: String,
    val eraState: ChannelEraStateDto? = null,
    val historyVisibility: ChannelHistoryVisibilityDto? = null,
    val indexerConfig: ChannelArchiveIndexerConfig? = null,
    val archivedMessages: List<VerifiedChannelArchiveMessage> = emptyList(),
    val lastSource: ChannelScrollbackSource? = null,
    val nextBeforeSeq: ULong? = null,
    val hasMore: Boolean = true,
    val hasFetchedAnyPage: Boolean = false,
    val isLoadingScrollback: Boolean = false,
    val isUpdatingHistoryVisibility: Boolean = false,
    val isRollingEra: Boolean = false,
    val fallbackReason: String? = null,
    val rejectedItemCount: Int = 0,
    val recoveredEraLinks: Int = 0,
    val witnessRecoveredCount: Int = 0,
    val errorMessage: String? = null,
) {
    val effectiveHistoryVisibility: ChannelHistoryVisibilityDto
        get() = historyVisibility ?: eraState?.historyVisibility ?: ChannelHistoryVisibilityDto.Shared

    val isEraArchiveUnavailable: Boolean
        get() = eraState?.eraArchiveUnavailable == true
}

/**
 * Consolidated Wave 3 + Wave 4 state owned by [WorkspaceUiState].
 */
@Immutable
data class ChannelArchiveAndOd1cUiState(
    val od1cEnforcementEnabled: Boolean = false,
    val isUpdatingOd1cEnforcement: Boolean = false,
    val archiveByConversationId: Map<String, ChannelArchiveScrollbackState> = emptyMap(),
    val authOutageByConversationId: Map<String, ChannelAuthOutageState> = emptyMap(),
    val bindingConversationIds: Set<String> = emptySet(),
    val strippingSecretConversationIds: Set<String> = emptySet(),
    val pendingJoinRequestConversationIds: Set<String> = emptySet(),
    val spacesUnsupportedError: String? = null,
)

/**
 * Pure reducer merging a verified Wave 3 [ChannelScrollbackPage] into [previous], preserving
 * chronological order and deduplicating by `messageId`.
 */
internal fun mergeScrollbackPage(
    previous: ChannelArchiveScrollbackState,
    page: ChannelScrollbackPage,
): ChannelArchiveScrollbackState {
    val byId = LinkedHashMap<String, VerifiedChannelArchiveMessage>()
    for (existing in previous.archivedMessages) {
        byId[existing.messageId] = existing
    }
    for (incoming in page.messages) {
        byId[incoming.messageId] = incoming
    }
    val ordered =
        byId.values.sortedWith(
            compareBy<VerifiedChannelArchiveMessage>({ it.seq }, { it.timestampMs }, { it.messageId }),
        )
    return previous.copy(
        archivedMessages = ordered,
        lastSource = page.source,
        nextBeforeSeq = page.nextBeforeSeq,
        hasMore = page.hasMore,
        hasFetchedAnyPage = true,
        isLoadingScrollback = false,
        fallbackReason = page.fallbackReason,
        rejectedItemCount = previous.rejectedItemCount + page.rejectedItemCount.toInt(),
        recoveredEraLinks = previous.recoveredEraLinks + page.recoveredEraLinks.toInt(),
        witnessRecoveredCount = previous.witnessRecoveredCount + page.witnessRecoveredCount.toInt(),
        errorMessage = null,
    )
}

/**
 * Converts a cryptographically verified Partridge v2 [VerifiedChannelArchiveMessage] into a
 * [ChatMessageItem] using the same [parseMlsPayload] parser as live SQLCipher messages.
 */
internal fun verifiedArchiveMessageToChatItem(
    message: VerifiedChannelArchiveMessage,
    currentUserDid: String,
    senderNames: Map<String, String>,
): ChatMessageItem {
    val bareSender = MlsSdkManager.stripDidFragment(message.senderDid)
    val isOwn = currentUserDid.isNotBlank() && MlsSdkManager.canonicalDidEquals(bareSender, currentUserDid)
    val parsedPayload = parseMlsPayload(message.plaintextJson)
    val displayText = mlsMessageSummaryText(parsedPayload.message)
    return ChatMessageItem(
        id = message.messageId,
        senderDid = bareSender,
        senderName = senderNames[bareSender] ?: senderNames[message.senderDid],
        text = displayText,
        timestamp = message.timestampMs.toLong(),
        isOwn = isOwn,
        isDelivered = true,
        deliveryStatus = MessageDeliveryStatus.DELIVERED,
        errorMessage = null,
        isSystem = false,
        parsedMessage = parsedPayload.message,
        replyTo = parsedPayload.replyTo,
    )
}

/**
 * Merges live local SQLCipher messages with verified Partridge v2 archive scrollback messages,
 * filtering non-display control frames, applying same-sender archive edits, deduplicating by
 * message ID (preferring live local rows), and sorting chronologically.
 */
internal fun mergeLiveAndArchivedChannelMessages(
    liveItems: List<ChatMessageItem>,
    archivedMessages: List<VerifiedChannelArchiveMessage>,
    currentUserDid: String,
    senderNames: Map<String, String>,
): List<ChatMessageItem> {
    if (archivedMessages.isEmpty()) return liveItems
    val archiveEditsByTargetAndSender = LinkedHashMap<Pair<String, String>, String>()
    val displayableArchived = ArrayList<VerifiedChannelArchiveMessage>(archivedMessages.size)
    val chronologicalArchived =
        archivedMessages.sortedWith(
            compareBy<VerifiedChannelArchiveMessage>({ it.seq }, { it.timestampMs }),
        )
    for (msg in chronologicalArchived) {
        when (val control = parseMlsControlPayload(msg.plaintextJson)) {
            is ParsedMlsControlMessage.Edit -> {
                val sender = MlsSdkManager.stripDidFragment(msg.senderDid)
                if (sender.isNotBlank()) {
                    archiveEditsByTargetAndSender[control.targetMessageId to sender] = control.newText
                }
            }
            null -> displayableArchived += msg
            else -> Unit
        }
    }
    val liveIds = liveItems.mapTo(HashSet(liveItems.size)) { it.id }
    val olderArchived =
        displayableArchived
            .filterNot { it.messageId in liveIds }
            .map { msg ->
                val canonicalSender = MlsSdkManager.stripDidFragment(msg.senderDid)
                val newText =
                    canonicalSender
                        .takeIf { it.isNotBlank() }
                        ?.let { archiveEditsByTargetAndSender[msg.messageId to it] }
                val effective =
                    if (newText != null) {
                        msg.copy(plaintextJson = applyMlsTextEditToPayloadJson(msg.plaintextJson, newText))
                    } else {
                        msg
                    }
                verifiedArchiveMessageToChatItem(effective, currentUserDid, senderNames)
            }
    return if (olderArchived.isEmpty()) {
        liveItems
    } else {
        (olderArchived + liveItems).sortedWith(compareBy<ChatMessageItem>({ it.timestamp }, { it.id }))
    }
}

/**
 * Computes ceiling remaining Policy B stale-allow grace minutes (`>= 1`) or `null` when expired.
 */
internal fun remainingOutageGraceMinutes(
    staleGraceExpiresAtMs: Long?,
    nowMs: Long = System.currentTimeMillis(),
): Int? =
    staleGraceExpiresAtMs
        ?.let { it - nowMs }
        ?.takeIf { it > 0L }
        ?.let { remainingMs -> ((remainingMs + 59_999L) / 60_000L).coerceAtLeast(1L).toInt() }

internal fun hasActiveChannelAuthOutage(state: ChannelAuthOutageState?): Boolean = state?.active == true

internal fun activeRateLimitRetryAfterSeconds(state: ChannelAuthOutageState?): Int? =
    state
        ?.takeUnless { it.active }
        ?.retryAfterSeconds
        ?.takeIf { it > 0uL }
        ?.toInt()
