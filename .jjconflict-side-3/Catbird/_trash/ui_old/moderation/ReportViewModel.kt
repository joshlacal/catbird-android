package blue.catbird.ui.moderation

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.domain.model.ReportSubject
import blue.catbird.domain.model.ReportType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class ReportViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val moderationRepository: ModerationRepository
) : ViewModel() {

    companion object {
        private const val TAG = "ReportViewModel"
    }

    private val _uiState = MutableStateFlow(ReportUiState())
    val uiState: StateFlow<ReportUiState> = _uiState.asStateFlow()

    init {
        val subjectType = savedStateHandle.get<String>("subjectType")
        val subjectUri = savedStateHandle.get<String>("subjectUri")
        val subjectCid = savedStateHandle.get<String>("subjectCid")
        val subjectDid = savedStateHandle.get<String>("subjectDid")
        val previewTitle = savedStateHandle.get<String>("previewTitle")
        val previewSubtitle = savedStateHandle.get<String>("previewSubtitle")
        val previewAvatar = savedStateHandle.get<String>("previewAvatar")

        val subject = when (subjectType) {
            "post" -> {
                if (subjectUri != null && subjectCid != null) {
                    ReportSubject.Post(uri = subjectUri, cid = subjectCid)
                } else null
            }
            "account" -> {
                subjectDid?.let { ReportSubject.Account(did = it) }
            }
            else -> null
        }

        _uiState.update { state ->
            state.copy(
                subject = subject,
                subjectPreview = previewTitle?.let { title ->
                    SubjectPreview(
                        title = title,
                        subtitle = previewSubtitle,
                        avatarUrl = previewAvatar
                    )
                }
            )
        }
    }

    fun onEvent(event: ReportUiEvent) {
        when (event) {
            is ReportUiEvent.SelectReason -> selectReason(event.type)
            is ReportUiEvent.UpdateDescription -> updateDescription(event.text)
            is ReportUiEvent.Submit -> submitReport()
            is ReportUiEvent.DismissError -> dismissError()
            is ReportUiEvent.DismissSuccess -> dismissSuccess()
        }
    }

    private fun selectReason(type: ReportType) {
        _uiState.update { it.copy(selectedReasonType = type) }
    }

    private fun updateDescription(text: String) {
        _uiState.update { it.copy(description = text) }
    }

    private fun submitReport() {
        val state = _uiState.value
        val subject = state.subject ?: return
        val reasonType = state.selectedReasonType ?: return

        _uiState.update { it.copy(isSubmitting = true, error = null) }

        viewModelScope.launch {
            val reason = state.description.takeIf { it.isNotBlank() }
            moderationRepository.createReport(
                reasonType = reasonType.apiValue,
                subject = subject,
                reason = reason
            ).onSuccess {
                Timber.d("Report submitted successfully")
                _uiState.update { it.copy(isSubmitting = false, isSuccess = true) }
            }.onFailure { e ->
                Timber.e(e, "Failed to submit report")
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        error = e.message ?: "Failed to submit report"
                    )
                }
            }
        }
    }

    private fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }

    private fun dismissSuccess() {
        _uiState.update { it.copy(isSuccess = false) }
    }
}
