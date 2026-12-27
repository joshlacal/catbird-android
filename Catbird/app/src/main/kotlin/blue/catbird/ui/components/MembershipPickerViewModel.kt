package blue.catbird.ui.components

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ListRepository
import blue.catbird.domain.error.UiErrorMapper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * collections with the target's membership, then toggles membership optimistically through
 * [ListRepository] and rolls the row back on failure. Subclasses supply the fetch and must
 * call [load] from their own `init` (their constructor properties are not set yet here).
 */
abstract class MembershipPickerViewModel<T>(
    private val listRepository: ListRepository,
    savedStateHandle: SavedStateHandle,
    private val messages: MembershipPickerMessages,
) : ViewModel() {
    val targetDid: String = checkNotNull(savedStateHandle["targetDid"]) { "targetDid argument required" }

    private val _uiState = MutableStateFlow(MembershipPickerUiState<T>(isLoading = true))
    val uiState: StateFlow<MembershipPickerUiState<T>> = _uiState.asStateFlow()

    /** Stable key of [item] used to find its row. */
    protected abstract fun keyOf(item: T): String

    /** Items paired with the target's membership record URI (null = not a member), plus cursor. */
    protected abstract suspend fun fetchMembership(targetDid: String): Result<Pair<List<Pair<T, String?>>, String?>>

    protected fun load() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            fetchMembership(targetDid).fold(
                onSuccess = { (items, cursor) ->
                    _uiState.value =
                        MembershipPickerUiState(
                            rows =
                                items.map { (item, membershipItemUri) ->
                                    MembershipPickerRow(
                                        item = item,
                                        isMember = membershipItemUri != null,
                                        membershipItemUri = membershipItemUri,
                                    )
                                },
                            cursor = cursor,
                            hasMore = cursor != null,
                            isLoading = false,
                        )
                },
                onFailure = { e ->
                    Timber.e(e, messages.loadLog)
                    _uiState.value =
                        _uiState.value.copy(
                            isLoading = false,
                            error = UiErrorMapper.map(e).message,
                        )
                },
            )
        }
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
