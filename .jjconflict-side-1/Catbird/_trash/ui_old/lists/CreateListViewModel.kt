package blue.catbird.ui.lists

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ListRepository
import blue.catbird.domain.model.ListPurpose
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class CreateListUiState(
  val name: String = "",
  val description: String = "",
  val purpose: ListPurpose = ListPurpose.CURATE_LIST,
  val avatarBytes: ByteArray? = null,
  val isSaving: Boolean = false,
  val error: String? = null,
  val isEditing: Boolean = false,
  val editListUri: String? = null,
) {
  val isValid: Boolean
    get() = name.isNotBlank()

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is CreateListUiState) return false
    return name == other.name &&
      description == other.description &&
      purpose == other.purpose &&
      avatarBytes.contentEquals(other.avatarBytes) &&
      isSaving == other.isSaving &&
      error == other.error &&
      isEditing == other.isEditing &&
      editListUri == other.editListUri
  }

  override fun hashCode(): Int {
    var result = name.hashCode()
    result = 31 * result + description.hashCode()
    result = 31 * result + purpose.hashCode()
    result = 31 * result + (avatarBytes?.contentHashCode() ?: 0)
    result = 31 * result + isSaving.hashCode()
    result = 31 * result + (error?.hashCode() ?: 0)
    result = 31 * result + isEditing.hashCode()
    result = 31 * result + (editListUri?.hashCode() ?: 0)
    return result
  }
}

@HiltViewModel
class CreateListViewModel @Inject constructor(
  private val listRepository: ListRepository,
  savedStateHandle: SavedStateHandle,
) : ViewModel() {

  private val editUri: String? = savedStateHandle["editUri"]

  private val _uiState = MutableStateFlow(CreateListUiState())
  val uiState: StateFlow<CreateListUiState> = _uiState.asStateFlow()

  init {
    if (editUri != null) {
      loadForEditing(editUri)
    }
  }

  private fun loadForEditing(uri: String) {
    viewModelScope.launch {
      listRepository.getList(uri).fold(
        onSuccess = { result ->
          _uiState.value = _uiState.value.copy(
            name = result.list.name,
            description = result.list.description ?: "",
            purpose = result.list.purpose,
            isEditing = true,
            editListUri = uri,
          )
        },
        onFailure = { e ->
          Timber.e(e, "Failed to load list for editing")
          _uiState.value = _uiState.value.copy(error = "Failed to load list")
        },
      )
    }
  }

  fun updateName(name: String) {
    _uiState.value = _uiState.value.copy(name = name, error = null)
  }

  fun updateDescription(description: String) {
    _uiState.value = _uiState.value.copy(description = description, error = null)
  }

  fun updatePurpose(purpose: ListPurpose) {
    _uiState.value = _uiState.value.copy(purpose = purpose, error = null)
  }

  fun updateAvatar(bytes: ByteArray?) {
    _uiState.value = _uiState.value.copy(avatarBytes = bytes, error = null)
  }

  fun save(onSuccess: () -> Unit) {
    val state = _uiState.value
    if (!state.isValid) {
      _uiState.value = state.copy(error = "Name is required")
      return
    }

    viewModelScope.launch {
      _uiState.value = state.copy(isSaving = true, error = null)

      val result = if (state.isEditing && state.editListUri != null) {
        listRepository.updateList(
          listUri = state.editListUri,
          name = state.name,
          description = state.description.ifBlank { null },
          avatar = state.avatarBytes,
        ).map { state.editListUri }
      } else {
        listRepository.createList(
          name = state.name,
          purpose = state.purpose,
          description = state.description.ifBlank { null },
          avatar = state.avatarBytes,
        )
      }

      result.fold(
        onSuccess = { onSuccess() },
        onFailure = { e ->
          Timber.e(e, "Failed to save list")
          _uiState.value = _uiState.value.copy(
            isSaving = false,
            error = e.message ?: "Failed to save list",
          )
        },
      )
    }
  }
}
