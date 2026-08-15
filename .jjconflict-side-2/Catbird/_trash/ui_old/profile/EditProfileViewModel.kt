package blue.catbird.ui.profile

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class EditProfileUiState(
    val displayName: String = "",
    val description: String = "",
    val avatarUrl: String? = null,
    val bannerUrl: String? = null,
    val newAvatarUri: Uri? = null,
    val newBannerUri: Uri? = null,
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val error: String? = null,
    val hasChanges: Boolean = false,
)

sealed interface EditProfileEffect {
    data object SaveSuccess : EditProfileEffect
    data class SaveError(val message: String) : EditProfileEffect
}

@HiltViewModel
class EditProfileViewModel @Inject constructor(
    private val profileRepository: ProfileRepository,
    private val sessionManager: SessionManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(EditProfileUiState())
    val uiState: StateFlow<EditProfileUiState> = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<EditProfileEffect>()
    val effects: SharedFlow<EditProfileEffect> = _effects.asSharedFlow()

    private var originalDisplayName = ""
    private var originalDescription = ""

    init {
        loadCurrentProfile()
    }

    private fun loadCurrentProfile() {
        viewModelScope.launch {
            try {
                val did = sessionManager.getSession()?.did ?: return@launch
                val profile = profileRepository.getProfile(did).getOrThrow()
                originalDisplayName = profile.displayName ?: ""
                originalDescription = profile.description ?: ""
                _uiState.value = EditProfileUiState(
                    displayName = originalDisplayName,
                    description = originalDescription,
                    avatarUrl = profile.avatarUrl,
                    bannerUrl = profile.bannerUrl,
                    isLoading = false,
                )
            } catch (e: Exception) {
                Timber.e(e, "Failed to load profile for editing")
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = "Failed to load profile: ${e.message}",
                )
            }
        }
    }

    fun updateDisplayName(name: String) {
        _uiState.value = _uiState.value.copy(
            displayName = name,
            hasChanges = name != originalDisplayName || _uiState.value.description != originalDescription
                    || _uiState.value.newAvatarUri != null || _uiState.value.newBannerUri != null,
        )
    }

    fun updateDescription(desc: String) {
        _uiState.value = _uiState.value.copy(
            description = desc,
            hasChanges = _uiState.value.displayName != originalDisplayName || desc != originalDescription
                    || _uiState.value.newAvatarUri != null || _uiState.value.newBannerUri != null,
        )
    }

    fun updateAvatarUri(uri: Uri?) {
        _uiState.value = _uiState.value.copy(
            newAvatarUri = uri,
            hasChanges = true,
        )
    }

    fun updateBannerUri(uri: Uri?) {
        _uiState.value = _uiState.value.copy(
            newBannerUri = uri,
            hasChanges = true,
        )
    }

    fun save() {
        val state = _uiState.value
        if (state.isSaving) return

        viewModelScope.launch {
            _uiState.value = state.copy(isSaving = true, error = null)
            try {
                profileRepository.updateProfile(
                    displayName = state.displayName,
                    description = state.description,
                    avatar = null, // TODO: load bytes from newAvatarUri via ContentResolver
                    banner = null, // TODO: load bytes from newBannerUri via ContentResolver
                ).getOrThrow()
                _effects.emit(EditProfileEffect.SaveSuccess)
            } catch (e: Exception) {
                Timber.e(e, "Failed to save profile")
                _uiState.value = _uiState.value.copy(
                    isSaving = false,
                    error = "Failed to save: ${e.message}",
                )
                _effects.emit(EditProfileEffect.SaveError(e.message ?: "Unknown error"))
            }
        }
    }
}
