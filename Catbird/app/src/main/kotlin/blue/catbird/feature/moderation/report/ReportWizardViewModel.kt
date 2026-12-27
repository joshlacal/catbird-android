package blue.catbird.feature.moderation.report

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.ReportModToolMeta
import blue.catbird.domain.model.ReportSubject
import blue.catbird.petrel.generated.ComAtprotoModerationDefsReasonType
import blue.catbird.petrel.generated.ComAtprotoModerationDefsSubjectType
import blue.catbird.services.moderation.LabelerView
import blue.catbird.services.moderation.LabelerSubscriptionService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

const val NCII_FORM_URL = "https://forms.bsky.app/f/ncii"

data class ReportWizardState(
    val step: Int = 1,
    val subject: ReportSubject? = null,
    val category: ReportOptions.Category? = null,
    val option: ReportOptions.Option? = null,
    val nciiIsDepicted: Boolean? = null,
    val eligibleLabelers: List<LabelerView> = emptyList(),
    val labeler: LabelerView? = null,
    val details: String = "",
    val detailsOpen: Boolean = false,
    val includeVideoTimestamp: Boolean = false,
    val videoTimestampSeconds: Int? = null,
    val isSubmitting: Boolean = false,
    val error: String? = null,
    val done: Boolean = false,
)

@HiltViewModel
class ReportWizardViewModel @Inject constructor(
    private val moderationRepository: ModerationRepository,
    private val labelerSubscriptionService: LabelerSubscriptionService,
) : ViewModel() {

    private val _state = MutableStateFlow(ReportWizardState())
    val state: StateFlow<ReportWizardState> = _state.asStateFlow()

    fun setSubject(subject: ReportSubject) {
        _state.update { it.copy(subject = subject) }
    }

    fun setVideoTimestamp(seconds: Int?) {
        _state.update { it.copy(videoTimestampSeconds = seconds) }
    }

    fun selectCategory(categoryKey: String) {
        val cat = ReportOptions.categories.firstOrNull { it.key == categoryKey } ?: return
        if (cat.key == "other") {
            val opt = cat.options.first()
            _state.update {
                it.copy(
                    category = cat,
                    option = opt,
                    detailsOpen = true,
                    step = 3
                )
            }
            updateEligibleLabelers(opt.reason)
        } else {
            _state.update {
                it.copy(
                    category = cat,
                    option = null,
                    step = 2
                )
            }
        }
    }

    fun selectOption(reason: ComAtprotoModerationDefsReasonType) {
        val opt = _state.value.category?.options?.firstOrNull { it.reason == reason } ?: return
        val isNcii = reason == ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALNCII
        val detailsOpen = reason in ReportOptions.detailsReasons

        _state.update {
            it.copy(
                option = opt,
                detailsOpen = detailsOpen,
                step = if (isNcii) 2 else 3
            )
        }

        if (!isNcii) {
            updateEligibleLabelers(reason)
        }
    }

    fun setNciiIsDepicted(isDepicted: Boolean) {
        _state.update { it.copy(nciiIsDepicted = isDepicted) }
        if (!isDepicted) {
            _state.update { it.copy(step = 3) }
            val opt = _state.value.option
            if (opt != null) {
                updateEligibleLabelers(opt.reason)
            }
        }
    }

    private fun updateEligibleLabelers(reason: ComAtprotoModerationDefsReasonType) {
        val allLabelers = labelerSubscriptionService.myLabelers.value
        val isBskyOnlyReason = reason in ReportOptions.bskyOnlyReasons
        val subject = _state.value.subject

        val eligible = allLabelers.filter { labeler ->
            if (isBskyOnlyReason) {
                return@filter labeler.isAppLabeler
            }

            val reasonOk = labeler.reasonTypes == null ||
                reason in labeler.reasonTypes ||
                ReasonCompat.newToOld[reason]?.let { it in labeler.reasonTypes } == true

            val subjectTypeOk = when (subject) {
                is ReportSubject.Account -> labeler.subjectTypes == null || ComAtprotoModerationDefsSubjectType.ACCOUNT in labeler.subjectTypes
                is ReportSubject.Post, is ReportSubject.Record -> labeler.subjectTypes == null || ComAtprotoModerationDefsSubjectType.RECORD in labeler.subjectTypes
                is ReportSubject.ConvoMessage, is ReportSubject.ChatMessage -> labeler.isAppLabeler
                null -> true
            }

            val collectionOk = when (subject) {
                is ReportSubject.Post -> labeler.subjectCollections == null || "app.bsky.feed.post" in labeler.subjectCollections
                is ReportSubject.Record -> {
                    val nsid = subject.uri.removePrefix("at://").split("/").getOrNull(1)
                    labeler.subjectCollections == null || nsid == null || nsid in labeler.subjectCollections
                }
                else -> true
            }

            reasonOk && subjectTypeOk && collectionOk
        }

        val autoSelected = if (eligible.size == 1) eligible.first() else null

        _state.update {
            it.copy(
                eligibleLabelers = eligible,
                labeler = autoSelected,
                step = if (autoSelected != null) 4 else 3
            )
        }
    }

    fun selectLabeler(labeler: LabelerView) {
        _state.update {
            it.copy(
                labeler = labeler,
                step = 4
            )
        }
    }

    fun setDetails(details: String) {
        _state.update { it.copy(details = details) }
    }

    fun setIncludeVideoTimestamp(include: Boolean) {
        _state.update { it.copy(includeVideoTimestamp = include) }
    }

    fun goBack() {
        _state.update { current ->
            when (current.step) {
                4 -> if (current.eligibleLabelers.size == 1) current.copy(step = 2) else current.copy(step = 3)
                3 -> current.copy(step = if (current.category?.key == "other") 1 else 2)
                2 -> current.copy(step = 1, option = null, nciiIsDepicted = null)
                else -> current
            }
        }
    }

    fun submit() {
        val s = _state.value
        val subject = s.subject ?: return
        val option = s.option ?: return
        val labeler = s.labeler ?: return

        val effectiveReason = ReasonCompat.effectiveReason(option.reason, labeler.reasonTypes)
        val modToolMeta = if (s.includeVideoTimestamp && labeler.isAppLabeler && s.videoTimestampSeconds != null) {
            ReportModToolMeta(s.videoTimestampSeconds)
        } else null

        _state.update { it.copy(isSubmitting = true, error = null) }

        viewModelScope.launch {
            moderationRepository.createReport(
                reasonType = effectiveReason,
                subject = subject,
                reason = s.details.takeIf { it.isNotBlank() },
                labelerDid = if (labeler.isAppLabeler) null else labeler.did,
                modToolMeta = modToolMeta
            ).onSuccess {
                _state.update { it.copy(isSubmitting = false, done = true) }
            }.onFailure { e ->
                Timber.e(e, "Report submission failed")
                val mapped =
                    UiErrorMapper.map(
                        throwable = e,
                        fallbackTitle = "Couldn't submit report",
                        fallbackMessage = "We couldn't submit your report right now. Please try again.",
                    )
                _state.update { it.copy(isSubmitting = false, error = mapped.message) }
            }
        }
    }
}
