package blue.catbird.feature.moderation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ModerationRepository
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

data class ReportUiState(
    val selectedReason: ComAtprotoModerationDefsReasonType = ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONSPAM,
    val details: String = "",
    val isSubmitting: Boolean = false,
    val submitSuccess: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class ReportViewModel @Inject constructor(
    private val moderationRepository: ModerationRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ReportUiState())
    val uiState: StateFlow<ReportUiState> = _uiState.asStateFlow()

    fun selectReason(reason: ComAtprotoModerationDefsReasonType) {
        _uiState.update { it.copy(selectedReason = reason) }
    }

    fun updateDetails(details: String) {
        _uiState.update { it.copy(details = details) }
    }

    fun submitReport(subject: ReportSubject) {
        val state = _uiState.value
        if (state.isSubmitting) return

        _uiState.update { it.copy(isSubmitting = true, error = null, submitSuccess = false) }

        viewModelScope.launch {
            val reasonTypeString = state.selectedReason.toApiValue()
            val optionalDetails = state.details.trim().takeIf { it.isNotEmpty() }

            moderationRepository.createReport(
                reasonType = reasonTypeString,
                subject = subject,
                reason = optionalDetails
            ).fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            submitSuccess = true,
                            error = null
                        )
                    }
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to submit report")
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            submitSuccess = false,
                            error = e.message ?: "Failed to submit report"
                        )
                    }
                }
            )
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun resetState() {
        _uiState.value = ReportUiState()
    }
}

fun ComAtprotoModerationDefsReasonType.toApiValue(): String {
    return when (this) {
        ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONSPAM -> "com.atproto.moderation.defs#reasonSpam"
        ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION -> "com.atproto.moderation.defs#reasonViolation"
        ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONMISLEADING -> "com.atproto.moderation.defs#reasonMisleading"
        ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONSEXUAL -> "com.atproto.moderation.defs#reasonSexual"
        ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONRUDE -> "com.atproto.moderation.defs#reasonRude"
        ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONOTHER -> "com.atproto.moderation.defs#reasonOther"
        else -> "com.atproto.moderation.defs#reasonOther"
    }
}

fun ComAtprotoModerationDefsReasonType.toDisplayName(): String {
    return when (this) {
        ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONSPAM -> "Spam"
        ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONVIOLATION -> "Community Guidelines Violation"
        ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONMISLEADING -> "Misleading"
        ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONSEXUAL -> "Unwanted Sexual Content"
        ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONRUDE -> "Rude or Harassing"
        ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONOTHER -> "Other"
        else -> "Other"
    }
}
