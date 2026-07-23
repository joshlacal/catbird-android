package blue.catbird.ui.moderation

import blue.catbird.domain.model.ReportSubject
import blue.catbird.domain.model.ReportType

data class ReportUiState(
    val subject: ReportSubject? = null,
    val subjectPreview: SubjectPreview? = null,
    val selectedReasonType: ReportType? = null,
    val description: String = "",
    val isSubmitting: Boolean = false,
    val isSuccess: Boolean = false,
    val error: String? = null
) {
    val canSubmit: Boolean get() = selectedReasonType != null && !isSubmitting
}

data class SubjectPreview(
    val title: String,
    val subtitle: String?,
    val avatarUrl: String? = null
)

sealed class ReportUiEvent {
    data class SelectReason(val type: ReportType) : ReportUiEvent()
    data class UpdateDescription(val text: String) : ReportUiEvent()
    data object Submit : ReportUiEvent()
    data object DismissError : ReportUiEvent()
    data object DismissSuccess : ReportUiEvent()
}
