package blue.catbird.ui.components

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ListRepository
import blue.catbird.domain.error.UiErrorMapper
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber

/** One collection (list or starter pack) and whether the target account is in it. */
data class MembershipPickerRow<T>(
    val item: T,
    val isMember: Boolean,
    val membershipItemUri: String?,
)

data class MembershipPickerUiState<T>(
    val rows: List<MembershipPickerRow<T>> = emptyList(),
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val cursor: String? = null,
    val hasMore: Boolean = false,
    val error: String? = null,
)

/** User-facing and log strings that differ between the list and starter-pack pickers. */
data class MembershipPickerMessages(
    val loadLog: String,
    val loadError: String,
    val addLog: String,
    val removeLog: String,
    val updateError: String,
)

/**
 * Shared state machine behind "Add to Lists" and "Add to Starter Packs": loads the viewer's
 * collections with the target's membership, paginates subsequent pages via [loadMore], and
 * toggles membership optimistically through [ListRepository] with rollback on failure. Subclasses
 * supply the fetch and must call [load] from their own `init` (their constructor properties are
 * not set yet here).
 */
abstract class MembershipPickerViewModel<T>(
    private val listRepository: ListRepository,
    savedStateHandle: SavedStateHandle,
    private val messages: MembershipPickerMessages,
) : ViewModel() {
    val targetDid: String = checkNotNull(savedStateHandle["targetDid"]) { "targetDid argument required" }

    private val _uiState = MutableStateFlow(MembershipPickerUiState<T>(isLoading = true))
    val uiState: StateFlow<MembershipPickerUiState<T>> = _uiState.asStateFlow()

    private var paginationJob: Job? = null
    private var loadGeneration: Long = 0L

    /** Stable key of [item] used to find its row. */
    protected abstract fun keyOf(item: T): String

    /** Items paired with the target's membership record URI (null = not a member), plus cursor. */
    protected abstract suspend fun fetchMembership(
        targetDid: String,
        cursor: String?,
    ): Result<Pair<List<Pair<T, String?>>, String?>>

    protected fun load() {
        paginationJob?.cancel()
        val generation = ++loadGeneration
        _uiState.value = _uiState.value.copy(isLoading = true, isLoadingMore = false, error = null)
        paginationJob =
            viewModelScope.launch {
                when (
                    val outcome =
                        fetchUntilNonEmpty(
                            startCursor = null,
                            existingKeysProvider = { emptySet() },
                        )
                ) {
                    is PageFetchOutcome.Success -> {
                        if (!isActive || generation != loadGeneration) return@launch
                        _uiState.value =
                            MembershipPickerUiState(
                                rows = outcome.newRows,
                                cursor = outcome.nextCursor,
                                hasMore = outcome.nextCursor != null,
                                isLoading = false,
                                isLoadingMore = false,
                            )
                    }
                    is PageFetchOutcome.Failure -> {
                        if (!isActive || generation != loadGeneration) return@launch
                        Timber.e(outcome.error, messages.loadLog)
                        _uiState.value =
                            _uiState.value.copy(
                                isLoading = false,
                                isLoadingMore = false,
                                error = UiErrorMapper.map(outcome.error).message,
                            )
                    }
                }
            }
    }

    /** Loads the next page using the stored [MembershipPickerUiState.cursor], if any. */
    fun loadMore() {
        val state = _uiState.value
        val startCursor = state.cursor ?: return
        if (state.isLoading || state.isLoadingMore || !state.hasMore) return

        val generation = loadGeneration
        _uiState.value = state.copy(isLoadingMore = true, error = null)
        paginationJob =
            viewModelScope.launch {
                when (
                    val outcome =
                        fetchUntilNonEmpty(
                            startCursor = startCursor,
                            existingKeysProvider = {
                                _uiState.value.rows.mapTo(HashSet()) { keyOf(it.item) }
                            },
                        )
                ) {
                    is PageFetchOutcome.Success -> {
                        if (!isActive || generation != loadGeneration) return@launch
                        val latest = _uiState.value
                        val existingKeys = latest.rows.mapTo(HashSet()) { keyOf(it.item) }
                        val dedupedRows = outcome.newRows.filter { existingKeys.add(keyOf(it.item)) }
                        _uiState.value =
                            latest.copy(
                                rows = latest.rows + dedupedRows,
                                cursor = outcome.nextCursor,
                                hasMore = outcome.nextCursor != null,
                                isLoadingMore = false,
                            )
                    }
                    is PageFetchOutcome.Failure -> {
                        if (!isActive || generation != loadGeneration) return@launch
                        Timber.e(outcome.error, messages.loadLog)
                        _uiState.value =
                            _uiState.value.copy(
                                cursor = outcome.lastValidCursor,
                                hasMore = outcome.lastValidCursor != null,
                                isLoadingMore = false,
                                error = UiErrorMapper.map(outcome.error).message,
                            )
                    }
                }
            }
    }

    /**
     * Advances past pages that yield zero new rows (for example, when client-side filtering strips
     * every entry on a page) while bounding consecutive fetches and guarding against repeated
     * cursors.
     */
    private suspend fun fetchUntilNonEmpty(
        startCursor: String?,
        existingKeysProvider: () -> Set<String>,
    ): PageFetchOutcome<T> {
        var currentCursor = startCursor
        val seenCursors = HashSet<String>()
        if (currentCursor != null) {
            seenCursors.add(currentCursor)
        }

        var pagesFetched = 0
        var outcome: PageFetchOutcome<T>? = null
        while (outcome == null && pagesFetched < MAX_EMPTY_PAGE_FETCHES) {
            val result = fetchMembership(targetDid, currentCursor)
            val error = result.exceptionOrNull()
            if (error != null) {
                outcome = PageFetchOutcome.Failure(error = error, lastValidCursor = currentCursor)
            } else {
                val (items, rawNextCursor) = result.getOrThrow()
                pagesFetched++

                val nextCursor =
                    if (rawNextCursor != null && seenCursors.add(rawNextCursor)) {
                        rawNextCursor
                    } else {
                        null
                    }

                val existingKeys = existingKeysProvider().toMutableSet()
                val newRows =
                    buildList {
                        for ((item, membershipItemUri) in items) {
                            if (existingKeys.add(keyOf(item))) {
                                add(
                                    MembershipPickerRow(
                                        item = item,
                                        isMember = membershipItemUri != null,
                                        membershipItemUri = membershipItemUri,
                                    ),
                                )
                            }
                        }
                    }

                if (newRows.isNotEmpty() || nextCursor == null) {
                    outcome = PageFetchOutcome.Success(newRows = newRows, nextCursor = nextCursor)
                } else {
                    currentCursor = nextCursor
                }
            }
        }

        return outcome ?: PageFetchOutcome.Success(newRows = emptyList(), nextCursor = currentCursor)
    }

    private sealed interface PageFetchOutcome<out T> {
        data class Success<T>(
            val newRows: List<MembershipPickerRow<T>>,
            val nextCursor: String?,
        ) : PageFetchOutcome<T>

        data class Failure(
            val error: Throwable,
            val lastValidCursor: String?,
        ) : PageFetchOutcome<Nothing>
    }

    companion object {
        private const val MAX_EMPTY_PAGE_FETCHES = 5
    }

    /** Toggles membership of the row keyed [key]; adds go to the backing list at [listUri]. */
    protected fun toggleRow(
        key: String,
        listUri: String,
    ) {
        val currentRows = _uiState.value.rows
        val rowIndex = currentRows.indexOfFirst { keyOf(it.item) == key }
        if (rowIndex == -1) return

        val targetRow = currentRows[rowIndex]
        val wasMember = targetRow.isMember

        // Optimistic update
        val updatedRows = currentRows.toMutableList()
        updatedRows[rowIndex] = targetRow.copy(isMember = !wasMember)
        _uiState.value = _uiState.value.copy(rows = updatedRows, error = null)

        viewModelScope.launch {
            val removeUri = targetRow.membershipItemUri
            val result: Result<String?> =
                if (wasMember && removeUri != null) {
                    listRepository.removeMember(removeUri).map { null }
                } else {
                    listRepository.addMember(listUri, targetDid)
                }
            result.fold(
                onSuccess = { newItemUri ->
                    updateRow(key) { it.copy(isMember = newItemUri != null, membershipItemUri = newItemUri) }
                },
                onFailure = { e ->
                    Timber.e(e, if (wasMember && removeUri != null) messages.removeLog else messages.addLog)
                    updateRow(key, error = messages.updateError) { targetRow }
                },
            )
        }
    }

    private fun updateRow(
        key: String,
        error: String? = _uiState.value.error,
        transform: (MembershipPickerRow<T>) -> MembershipPickerRow<T>,
    ) {
        val rows = _uiState.value.rows.toMutableList()
        val idx = rows.indexOfFirst { keyOf(it.item) == key }
        if (idx == -1) return
        rows[idx] = transform(rows[idx])
        _uiState.value = _uiState.value.copy(rows = rows, error = error)
    }
}
