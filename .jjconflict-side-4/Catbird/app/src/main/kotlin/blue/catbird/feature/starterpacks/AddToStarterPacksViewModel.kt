package blue.catbird.feature.starterpacks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ListRepository
import blue.catbird.data.repository.StarterPackRepository
import blue.catbird.domain.model.StarterPack
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class AddToStarterPackRow(
    val pack: StarterPack,
    val isMember: Boolean,
    val membershipItemUri: String?,
)

data class AddToStarterPacksUiState(
    val rows: List<AddToStarterPackRow> = emptyList(),
    val isLoading: Boolean = false,
    val cursor: String? = null,
    val hasMore: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class AddToStarterPacksViewModel @Inject constructor(
    private val starterPackRepository: StarterPackRepository,
    private val listRepository: ListRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    val targetDid: String = checkNotNull(savedStateHandle["targetDid"]) { "targetDid argument required" }

    private val _uiState = MutableStateFlow(AddToStarterPacksUiState(isLoading = true))
    val uiState: StateFlow<AddToStarterPacksUiState> = _uiState.asStateFlow()

    init {
        loadPacks()
    }

    fun loadPacks() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            starterPackRepository.getStarterPacksWithMembership(targetDid, null).fold(
                onSuccess = { (items, cursor) ->
                    val rows = items.map {
                        AddToStarterPackRow(
                            pack = it.pack,
                            isMember = it.membershipItemUri != null,
                            membershipItemUri = it.membershipItemUri,
                        )
                    }
                    _uiState.value = AddToStarterPacksUiState(
                        rows = rows,
                        cursor = cursor,
                        hasMore = cursor != null,
                        isLoading = false,
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load starter packs with membership")
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        error = e.message ?: "Failed to load starter packs",
                    )
                }
            )
        }
    }

    fun toggle(pack: StarterPack) {
        val listUri = pack.listUri ?: return
        val currentRows = _uiState.value.rows
        val rowIndex = currentRows.indexOfFirst { it.pack.uri == pack.uri }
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
                        val idx = refreshed.indexOfFirst { it.pack.uri == pack.uri }
                        if (idx != -1) {
                            refreshed[idx] = refreshed[idx].copy(isMember = false, membershipItemUri = null)
                            _uiState.value = _uiState.value.copy(rows = refreshed)
                        }
                    },
                    onFailure = { e ->
                        Timber.e(e, "Failed to remove member from starter pack")
                        val reverted = _uiState.value.rows.toMutableList()
                        val idx = reverted.indexOfFirst { it.pack.uri == pack.uri }
                        if (idx != -1) {
                            reverted[idx] = targetRow
                            _uiState.value = _uiState.value.copy(rows = reverted, error = "Failed to update starter pack")
                        }
                    }
                )
            } else {
                listRepository.addMember(listUri, targetDid).fold(
                    onSuccess = { newItemUri ->
                        val refreshed = _uiState.value.rows.toMutableList()
                        val idx = refreshed.indexOfFirst { it.pack.uri == pack.uri }
                        if (idx != -1) {
                            refreshed[idx] = refreshed[idx].copy(isMember = true, membershipItemUri = newItemUri)
                            _uiState.value = _uiState.value.copy(rows = refreshed)
                        }
                    },
                    onFailure = { e ->
                        Timber.e(e, "Failed to add member to starter pack")
                        val reverted = _uiState.value.rows.toMutableList()
                        val idx = reverted.indexOfFirst { it.pack.uri == pack.uri }
                        if (idx != -1) {
                            reverted[idx] = targetRow
                            _uiState.value = _uiState.value.copy(rows = reverted, error = "Failed to update starter pack")
                        }
                    }
                )
            }
        }
    }
}
