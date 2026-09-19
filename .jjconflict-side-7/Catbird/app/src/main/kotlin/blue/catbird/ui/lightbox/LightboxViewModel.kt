package blue.catbird.ui.lightbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.services.media.MediaDownloadService
import blue.catbird.services.media.MediaShareService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LightboxViewModel @Inject constructor(
    private val downloadService: MediaDownloadService,
    private val shareService: MediaShareService,
) : ViewModel() {
    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    fun saveImage(uri: String) {
        viewModelScope.launch {
            val result = downloadService.downloadAndSaveFromUrl(uri, mimeType = "image/jpeg")
            _snackbarMessage.value = if (result.isSuccess) {
                "Image saved"
            } else {
                "Failed to save image"
            }
        }
    }

    fun shareImage(uri: String) {
        viewModelScope.launch {
            val result = shareService.shareMediaFromUrl(uri, "image/jpeg")
            if (result.isFailure) {
                _snackbarMessage.value = "Failed to share image"
            }
        }
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(message: String) {
        _snackbarMessage.value = message
    }
}
