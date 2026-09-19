package blue.catbird.feature.lists

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ListRepository
import blue.catbird.domain.model.AppList
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class AddToListRow(
    val list: AppList,
    val isMember: Boolean,
    val membershipItemUri: String?,
)

data class AddToListsUiState(
    val rows: List<AddToListRow> = emptyList(),
    val isLoading: Boolean = false,
    val cursor: String? = null,
    val hasMore: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class AddToListsViewModel @Inject constructor(
    private val listRepository: ListRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    val targetDid: String = checkNotNull(savedStateHandle["targetDid"]) { "targetDid argument required" }

    private val _uiState = MutableStateFlow(AddToListsUiState(isLoading = true))
    val uiState: StateFlow<AddToListsUiState> = _uiState.asStateFlow()

    init {
        loadLists()
    }

    fun loadLists() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            listRepository.getListsWithMembership(targetDid, null).fold(
                onSuccess = { (items, cursor) ->
                    val rows = items.map {
                        AddToListRow(
                            list = it.list,
                            isMember = it.membershipItemUri != null,
                            membershipItemUri = it.membershipItemUri,
                        )
                    }
                    _uiState.value = AddToListsUiState(
                        rows = rows,
                        cursor = cursor,
                        hasMore = cursor != null,
                        isLoading = false,
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load lists with membership")
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        error = e.message ?: "Failed to load lists",
                    )
                },
            )
        }
    }

    fun toggle(listUri: String) {
        val currentRows = _uiState.value.rows
        val rowIndex = currentRows.indexOfFirst { it.list.uri == listUri }
        if (rowIndex == -1) return

        val targetRow = currentRows[rowIndex]
        val wasMember = targetRow.isMember
        val willBeMember = !wasMember

        // Optimistic update
        val updatedRows = currentRows.toMutableList()
        updatedRows[rowIndex] = targetRow.copy(isMember = willBeMember)
        _uiState.value = _uiState.value.copy(rows = updatedRows, error = null)

        viewModelScope.launch {
            if (wasMember && targetRow.membershipItemUri != null) {
                listRepository.removeMember(targetRow.membershipItemUri).fold(
                    onSuccess = {
                        val refreshed = _uiState.value.rows.toMutableList()
                        val idx = refreshed.indexOfFirst { it.list.uri == listUri }
                        if (idx != -1) {
                            refreshed[idx] = refreshed[idx].copy(isMember = false, membershipItemUri = null)
                            _uiState.value = _uiState.value.copy(rows = refreshed)
                        }
                    },
                    onFailure = { e ->
                        Timber.e(e, "Failed to remove list member")
                        // Revert
                        val reverted = _uiState.value.rows.toMutableList()
                        val idx = reverted.indexOfFirst { it.list.uri == listUri }
                        if (idx != -1) {
                            reverted[idx] = targetRow
                            _uiState.value = _uiState.value.copy(rows = reverted, error = "Failed to update list")
                        }
                    },
                )
            } else {
                listRepository.addMember(listUri, targetDid).fold(
                    onSuccess = { newItemUri ->
                        val refreshed = _uiState.value.rows.toMutableList()
                        val idx = refreshed.indexOfFirst { it.list.uri == listUri }
                        if (idx != -1) {
                            refreshed[idx] = refreshed[idx].copy(isMember = true, membershipItemUri = newItemUri)
                            _uiState.value = _uiState.value.copy(rows = refreshed)
                        }
                    },
                    onFailure = { e ->
                        Timber.e(e, "Failed to add list member")
                        // Revert
                        val reverted = _uiState.value.rows.toMutableList()
                        val idx = reverted.indexOfFirst { it.list.uri == listUri }
                        if (idx != -1) {
                            reverted[idx] = targetRow
                            _uiState.value = _uiState.value.copy(rows = reverted, error = "Failed to update list")
                        }
                    },
                )
            }
        }
    }
}
