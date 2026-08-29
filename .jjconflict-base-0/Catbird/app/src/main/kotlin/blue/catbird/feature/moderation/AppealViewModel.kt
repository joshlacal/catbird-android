package blue.catbird.feature.moderation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.domain.model.LabelValue
import blue.catbird.domain.model.ReportSubject
import blue.catbird.petrel.generated.ComAtprotoModerationDefsReasonType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class AppealUiState(
    val selectedLabel: LabelValue? = null,
    val reasonText: String = "",
    val isSubmitting: Boolean = false,
    val error: String? = null,
    val success: Boolean = false,
)

@HiltViewModel
class AppealViewModel @Inject constructor(
    private val moderationRepository: ModerationRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AppealUiState())
    val uiState: StateFlow<AppealUiState> = _uiState.asStateFlow()

    fun selectLabel(label: LabelValue) {
        _uiState.update { it.copy(selectedLabel = label, reasonText = "", error = null, success = false) }
    }

    fun setReasonText(text: String) {
        if (text.length <= 300) {
            _uiState.update { it.copy(reasonText = text) }
        }
    }

    fun submitAppeal() {
        val label = _uiState.value.selectedLabel ?: return
        val text = _uiState.value.reasonText.trim()

        val subject = if (label.cid != null) {
            ReportSubject.Record(uri = label.uri, cid = label.cid)
        } else if (label.uri.startsWith("did:")) {
            ReportSubject.Account(did = label.uri)
        } else {
            ReportSubject.Record(uri = label.uri, cid = "")
        }

        _uiState.update { it.copy(isSubmitting = true, error = null) }

        viewModelScope.launch {
            moderationRepository.createReport(
                reasonType = ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONAPPEAL,
                subject = subject,
                reason = text.takeIf { it.isNotBlank() },
                labelerDid = label.src.takeIf { it.isNotBlank() }
            ).onSuccess {
                _uiState.update { it.copy(isSubmitting = false, success = true) }
            }.onFailure { e ->
                Timber.e(e, "Failed to submit appeal")
                val msg = if (e.message?.contains("AlreadyAppealed", ignoreCase = true) == true ||
                    e.message?.contains("already appealed", ignoreCase = true) == true
                ) {
                    "You've already appealed this label and it's being reviewed by our moderation team."
                } else {
                    e.message ?: "Failed to submit appeal"
                }
                _uiState.update { it.copy(isSubmitting = false, error = msg) }
            }
        }
    }

    fun clear() {
        _uiState.value = AppealUiState()
    }
}
