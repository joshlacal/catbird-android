package blue.catbird.ui.outbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.local.entities.OutboxActionType
import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.data.local.entities.OutboxStatus
import blue.catbird.data.outbox.MessageOutboxPayload
import blue.catbird.data.outbox.OutboxManager
import blue.catbird.data.outbox.PostOutboxPayload
import blue.catbird.domain.error.UiError
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.network.NetworkMonitor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import javax.inject.Inject

data class OutboxQueueItemUi(
    val id: String,
    val title: String,
    val preview: String?,
    val status: OutboxStatus,
    val errorMessage: String?,
    val retryCount: Int,
    val canEdit: Boolean = false,
    val isAuthError: Boolean = false,
)

data class OutboxStatusUiState(
    val isOnline: Boolean = true,
    val pendingCount: Int = 0,
    val failedCount: Int = 0,
    val items: List<OutboxQueueItemUi> = emptyList(),
) {
    val shouldShowBar: Boolean
        get() = !isOnline || pendingCount > 0 || failedCount > 0
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class OutboxStatusViewModel
    @Inject
    constructor(
        private val outboxManager: OutboxManager,
        private val networkMonitor: NetworkMonitor,
        private val accountManager: AccountManager,
        private val json: Json,
    ) : ViewModel() {
        private val activePendingCount: Flow<Int> =
            accountManager.currentDid.flatMapLatest { did ->
                if (did.isNullOrBlank()) flowOf(0) else outboxManager.observePendingCount(did)
            }

        private val activeOutboxEntities: Flow<List<OutboxEntity>> =
            accountManager.currentDid.flatMapLatest { did ->
                if (did.isNullOrBlank()) flowOf(emptyList()) else outboxManager.observeOutbox(did)
            }

        val uiState: StateFlow<OutboxStatusUiState> =
            combine(
                networkMonitor.isOnline,
                activePendingCount,
                activeOutboxEntities,
            ) { isOnline, pendingCount, entities ->
                val activeEntities = entities.filter { it.status != OutboxStatus.COMPLETED }
                val failedCount = activeEntities.count { it.status == OutboxStatus.FAILED_TERMINAL }
                val items = activeEntities.map { toItemUi(it) }
                OutboxStatusUiState(
                    isOnline = isOnline,
                    pendingCount = pendingCount,
                    failedCount = failedCount,
                    items = items,
                )
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = OutboxStatusUiState(isOnline = networkMonitor.isCurrentlyOnline()),
            )

        fun retryAction(id: String) {
            viewModelScope.launch {
                outboxManager.retryAction(id)
            }
        }

        fun removeAction(id: String) {
            viewModelScope.launch {
                outboxManager.removeAction(id)
            }
        }

        fun retryAllFailed() {
            viewModelScope.launch {
                uiState.value.items
                    .filter {
                        (it.status == OutboxStatus.FAILED_TERMINAL || it.status == OutboxStatus.FAILED_RETRYABLE) &&
                            !it.isAuthError
                    }.forEach { outboxManager.retryAction(it.id) }
            }
        }

        private fun toItemUi(entity: OutboxEntity): OutboxQueueItemUi {
            val title =
                when (entity.actionType) {
                    OutboxActionType.CREATE_POST -> "Post"
                    OutboxActionType.LIKE_POST -> "Like"
                    OutboxActionType.UNLIKE_POST -> "Remove like"
                    OutboxActionType.REPOST -> "Repost"
                    OutboxActionType.UNREPOST -> "Remove repost"
                    OutboxActionType.DELETE_POST -> "Delete post"
                    OutboxActionType.SEND_MLS_MESSAGE -> "Encrypted message"
                    OutboxActionType.SEND_BSKY_DM -> "Direct message"
                }
            val preview =
                when (entity.actionType) {
                    OutboxActionType.CREATE_POST ->
                        runCatching {
                            json.decodeFromString<PostOutboxPayload>(entity.payloadJson).text.takeIf { it.isNotBlank() }
                        }.getOrNull()
                    OutboxActionType.SEND_MLS_MESSAGE, OutboxActionType.SEND_BSKY_DM ->
                        runCatching {
                            json.decodeFromString<MessageOutboxPayload>(entity.payloadJson).text.takeIf { it.isNotBlank() }
                        }.getOrNull()
                    else -> null
                }
            val isFailed =
                entity.status == OutboxStatus.FAILED_TERMINAL ||
                    entity.status == OutboxStatus.FAILED_RETRYABLE
            val (sanitizedError, isAuthError) = sanitizeOutboxError(entity.errorMessage)
            return OutboxQueueItemUi(
                id = entity.id,
                title = title,
                preview = preview,
                status = entity.status,
                errorMessage = sanitizedError,
                retryCount = entity.retryCount,
                canEdit = entity.actionType == OutboxActionType.CREATE_POST && isFailed,
                isAuthError = isAuthError,
            )
        }

        companion object {
            private const val AUTH_EXPIRED_MESSAGE =
                "Your session expired. Please sign in again to continue."

            private val RAW_EXCEPTION_MARKERS =
                listOf(
                    "exception",
                    "http ",
                    "status ",
                    "status:",
                    "java.",
                    "kotlin.",
                    "io.ktor.",
                    "invalid_token",
                    "expired_token",
                    "session_expired",
                    "sessionexpired",
                    "notauthenticated",
                    "bad request",
                    "invalidrequest",
                )

            private val AUTH_RAW_MARKERS =
                listOf(
                    "invalid_token",
                    "expired_token",
                    "session_expired",
                    "sessionexpired",
                    "notauthenticated",
                )

            internal fun sanitizeOutboxError(rawError: String?): Pair<String?, Boolean> {
                val trimmed = rawError?.trim()?.takeIf { it.isNotEmpty() }
                return if (trimmed == null) {
                    null to false
                } else {
                    val lower = trimmed.lowercase()
                    when {
                        trimmed == AUTH_EXPIRED_MESSAGE || AUTH_RAW_MARKERS.any { lower.contains(it) } ->
                            AUTH_EXPIRED_MESSAGE to true
                        else -> {
                            val mapped =
                                UiErrorMapper.map(
                                    throwable = RuntimeException(trimmed),
                                    fallbackTitle = "Couldn't send",
                                    fallbackMessage = "We couldn't complete this action. Please try again.",
                                )
                            when {
                                mapped.kind == UiError.Kind.AUTH -> mapped.message to true
                                mapped.kind != UiError.Kind.UNKNOWN ||
                                    RAW_EXCEPTION_MARKERS.any { lower.contains(it) } -> mapped.message to false
                                else -> trimmed to false
                            }
                        }
                    }
                }
            }
        }
    }
