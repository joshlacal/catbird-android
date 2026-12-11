package blue.catbird.feature.moderation.inbox

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.R
import blue.catbird.data.auth.AccountManager
import blue.catbird.petrel.generated.ToolsOzoneInboxDefsNotificationPreferences
import blue.catbird.petrel.generated.ToolsOzoneInboxDefsSubjectViewDetail
import blue.catbird.petrel.generated.ToolsOzoneInboxGetAccountStatusOutput
import blue.catbird.petrel.generated.ToolsOzoneInboxGetReportOutput
import blue.catbird.petrel.generated.ToolsOzoneInboxGetUnreadCountUnreadCounts
import blue.catbird.util.Graphemes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

internal sealed interface InboxDetail {
    data class Report(
        val data: ToolsOzoneInboxGetReportOutput,
    ) : InboxDetail

    data class Subject(
        val data: ToolsOzoneInboxDefsSubjectViewDetail,
    ) : InboxDetail

    data class Preferences(
        val data: ToolsOzoneInboxDefsNotificationPreferences,
    ) : InboxDetail
}

internal data class InboxOverlay(
    val target: InboxTarget? = null, // null opens notification preferences
    val detail: InboxDetail? = null,
    val preview: InboxPreview? = null,
    val loading: Boolean = true,
    val saving: Boolean = false,
    val appealed: Boolean = false,
    @StringRes val error: Int? = null,
)

internal data class ModerationInboxState(
    val section: InboxSection = InboxSection.Activity,
    val items: List<InboxRow> = emptyList(),
    val cursor: String? = null,
    val standing: ToolsOzoneInboxGetAccountStatusOutput? = null,
    val loading: Boolean = true,
    val available: Boolean = false,
    val failedLoadMore: Boolean = false,
    @StringRes val error: Int? = null,
    val overlay: InboxOverlay? = null,
)

@HiltViewModel
internal class ModerationInboxViewModel
    @Inject
    constructor(
        private val repository: ModerationInboxRepository,
        private val accounts: AccountManager,
    ) : ViewModel() {
        private val mutableState = MutableStateFlow(ModerationInboxState())
        val state = mutableState.asStateFlow()
        private var pageJob: Job? = null
        private var overlayJob: Job? = null

        init {
            viewModelScope.launch {
                accounts.currentDid.collectLatest { did ->
                    pageJob?.cancel()
                    overlayJob?.cancel()
                    mutableState.value = ModerationInboxState()
                    if (did == null) {
                        mutableState.update { it.copy(loading = false, error = R.string.inbox_refused) }
                    } else {
                        refresh()
                    }
                }
            }
        }

        fun select(section: InboxSection) {
            if (section == state.value.section) return
            pageJob?.cancel()
            mutableState.update { it.copy(section = section, items = emptyList(), cursor = null) }
            loadPage(more = false, summary = false)
        }

        fun refresh() = loadPage(more = false, summary = true)

        fun more() = loadPage(more = true, summary = false)

        private fun loadPage(
            more: Boolean,
            summary: Boolean,
        ) {
            val did = accounts.currentDid.value ?: return
            val before = state.value
            if (more && (before.loading || before.cursor == null)) return
            pageJob?.cancel()
            mutableState.update { it.copy(loading = true, failedLoadMore = false, error = null) }
            pageJob =
                viewModelScope.launch {
                    inboxRequest {
                        val counts = if (!more) repository.counts(did) else null
                        if (summary) {
                            val standing = inboxRequest { repository.standing(did) }.getOrNull()
                            mutableState.update { it.copy(standing = standing) }
                        }
                        val page = repository.page(did, before.section, before.cursor.takeIf { more })
                        val items = if (more) before.items + page.items else page.items
                        mutableState.update {
                            it.copy(
                                items = items.distinctBy(InboxRow::key),
                                cursor = page.cursor.takeUnless { next -> more && next == before.cursor },
                                loading = false,
                                available = true,
                            )
                        }
                        if (counts?.hasUnread(before.section) == true) {
                            inboxRequest { repository.markSeen(did, before.section) }
                        }
                    }.onFailure { e ->
                        val error = e.inboxExplanation()
                        mutableState.update {
                            if (error == R.string.inbox_refused || error == R.string.inbox_unsupported) {
                                ModerationInboxState(section = before.section, loading = false, error = error)
                            } else {
                                it.copy(loading = false, failedLoadMore = more, error = error)
                            }
                        }
                    }
                }
        }

        fun open(target: InboxTarget?) {
            val did = accounts.currentDid.value ?: return
            if (state.value.overlay?.saving == true) return
            overlayJob?.cancel()
            mutableState.update { it.copy(overlay = InboxOverlay(target = target)) }
            overlayJob =
                viewModelScope.launch {
                    inboxRequest {
                        val detail =
                            if (target != null) {
                                repository.detail(did, target)
                            } else {
                                InboxDetail.Preferences(repository.preferences(did))
                            }
                        updateOverlay { it.copy(detail = detail, loading = false) }
                        detail.contextTarget()?.let { reference ->
                            inboxRequest { repository.preview(did, reference) }.onSuccess { preview ->
                                updateOverlay { it.copy(preview = preview) }
                            }
                        }
                    }.onFailure { e ->
                        updateOverlay { it.copy(error = e.inboxExplanation(), loading = false) }
                    }
                }
        }

        fun dismiss() {
            if (state.value.overlay?.saving == true) return
            overlayJob?.cancel()
            mutableState.update { it.copy(overlay = null) }
        }

        fun setPreferences(preferences: ToolsOzoneInboxDefsNotificationPreferences) {
            if (state.value.overlay?.detail !is InboxDetail.Preferences) return
            save { did ->
                val saved = repository.save(did, preferences)
                updateOverlay { it.copy(detail = InboxDetail.Preferences(saved)) }
            }
        }

        fun appeal(reason: String) {
            val detail =
                state.value.overlay
                    ?.takeUnless { it.appealed }
                    ?.detail as? InboxDetail.Subject
            if (detail == null || "appeal" !in detail.data.availableActions.orEmpty()) return
            if (Graphemes.count(reason) > APPEAL_LIMIT || reason.toByteArray().size > MAX_APPEAL_BYTES) {
                updateOverlay { it.copy(error = R.string.inbox_reason_too_long) }
                return
            }
            save { did ->
                val updated = repository.appeal(did, detail.data, reason)
                updateOverlay {
                    it.copy(
                        detail =
                            InboxDetail.Subject(
                                detail.data.copy(appeal = updated.appeal, availableActions = updated.availableActions),
                            ),
                        appealed = true,
                    )
                }
            }
        }

        private fun save(operation: suspend (String) -> Unit) {
            val did = accounts.currentDid.value ?: return
            if (state.value.overlay?.saving != false) return
            overlayJob?.cancel()
            updateOverlay { it.copy(saving = true, error = null) }
            overlayJob =
                viewModelScope.launch {
                    inboxRequest {
                        operation(did)
                        updateOverlay { it.copy(saving = false) }
                    }.onFailure { e ->
                        updateOverlay { it.copy(saving = false, error = e.inboxExplanation()) }
                    }
                }
        }

        private fun updateOverlay(transform: (InboxOverlay) -> InboxOverlay) {
            mutableState.update { it.copy(overlay = it.overlay?.let(transform)) }
        }

        private fun ToolsOzoneInboxGetUnreadCountUnreadCounts.hasUnread(section: InboxSection): Boolean {
            if (total <= 0) return false
            val unspecified = reports == null && subjects == null && accountStatus == null
            return unspecified ||
                when (section) {
                    InboxSection.Activity -> true
                    InboxSection.Actions -> (subjects ?: 0) > 0 || (accountStatus ?: 0) > 0
                    InboxSection.Reports -> (reports ?: 0) > 0
                }
        }

        companion object {
            const val APPEAL_LIMIT = 2_000
            private const val MAX_APPEAL_BYTES = 20_000
        }
    }

@StringRes
private fun Throwable.inboxExplanation(): Int = (this as? InboxException)?.explanation ?: R.string.inbox_load_error

// Network transports and serializers expose different exception classes. Cancellation and fatal
// errors must propagate, while an ordinary request failure belongs to this account's UI state.
@Suppress("TooGenericExceptionCaught")
internal inline fun <T> inboxRequest(operation: () -> T): Result<T> =
    try {
        Result.success(operation())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
