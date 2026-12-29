package blue.catbird.feature.moderation.report

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.ReportModToolMeta
import blue.catbird.domain.model.ReportSubject
import blue.catbird.petrel.generated.ComAtprotoModerationDefsReasonType
import blue.catbird.petrel.generated.ComAtprotoModerationDefsSubjectType
import blue.catbird.services.moderation.BSKY_MODERATION_DID
import blue.catbird.services.moderation.LabelerSubscriptionService
import blue.catbird.services.moderation.LabelerView
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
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
    val isLoadingLabelers: Boolean = false,
    val labelerLoadError: String? = null,
)

@Suppress("TooManyFunctions")
@HiltViewModel
class ReportWizardViewModel
    @Inject
    constructor(
        private val moderationRepository: ModerationRepository,
        private val labelerSubscriptionService: LabelerSubscriptionService,
    ) : ViewModel() {
        private val _state = MutableStateFlow(ReportWizardState())
        val state: StateFlow<ReportWizardState> = _state.asStateFlow()

        private var sessionId: Long = 0L
        private var labelerRefreshJob: Job? = null
        private var labelerObserverJob: Job? = null

        fun reset() {
            sessionId++
            labelerRefreshJob?.cancel()
            labelerRefreshJob = null
            labelerObserverJob?.cancel()
            labelerObserverJob = null
            _state.value = ReportWizardState()
        }

        fun resetForSession(
            subject: ReportSubject,
            videoTimestampSeconds: Int? = null,
        ) {
            sessionId++
            labelerRefreshJob?.cancel()
            labelerRefreshJob = null
            labelerObserverJob?.cancel()
            labelerObserverJob = null
            _state.value =
                ReportWizardState(
                    subject = subject,
                    videoTimestampSeconds = videoTimestampSeconds,
                )
            ensureObservingLabelers()
        }

        fun setSubject(subject: ReportSubject) {
            _state.update { it.copy(subject = subject) }
            ensureObservingLabelers()
        }

        fun setVideoTimestamp(seconds: Int?) {
            _state.update { it.copy(videoTimestampSeconds = seconds) }
        }

        fun setError(message: String?) {
            _state.update { it.copy(error = message) }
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
                        error = null,
                        step = 3,
                    )
                }
                updateEligibleLabelers(opt.reason)
            } else {
                _state.update {
                    it.copy(
                        category = cat,
                        option = null,
                        error = null,
                        step = 2,
                    )
                }
            }
        }

        fun selectOption(reason: ComAtprotoModerationDefsReasonType) {
            val opt =
                _state.value.category
                    ?.options
                    ?.firstOrNull { it.reason == reason } ?: return
            val isNcii = reason == ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONSEXUALNCII
            val detailsOpen = reason in ReportOptions.detailsReasons

            _state.update {
                it.copy(
                    option = opt,
                    detailsOpen = detailsOpen,
                    error = null,
                    step = if (isNcii) 2 else 3,
                )
            }

            if (!isNcii) {
                updateEligibleLabelers(reason)
            }
        }

        fun setNciiIsDepicted(isDepicted: Boolean) {
            _state.update { it.copy(nciiIsDepicted = isDepicted, error = null) }
            if (!isDepicted) {
                _state.update { it.copy(step = 3) }
                val opt = _state.value.option
                if (opt != null) {
                    updateEligibleLabelers(opt.reason)
                }
            }
        }

        fun retryLoadLabelers() {
            val reason = _state.value.option?.reason ?: return
            ensureObservingLabelers()
            refreshLabelersAsync(reason)
        }

        private fun ensureObservingLabelers() {
            if (labelerObserverJob?.isActive == true) return
            val activeSession = sessionId
            labelerObserverJob =
                viewModelScope.launch {
                    labelerSubscriptionService.myLabelers.collect { labelers ->
                        if (activeSession != sessionId) return@collect
                        val current = _state.value
                        val reason = current.option?.reason
                        if (current.step == 3 && reason != null && labelers.isNotEmpty()) {
                            applyEligibleLabelers(
                                allLabelers = labelers,
                                reason = reason,
                                loadError = null,
                            )
                        }
                    }
                }
        }

        private fun updateEligibleLabelers(reason: ComAtprotoModerationDefsReasonType) {
            ensureObservingLabelers()
            val allLabelers = labelerSubscriptionService.myLabelers.value
            if (allLabelers.isEmpty()) {
                refreshLabelersAsync(reason)
                return
            }

            applyEligibleLabelers(
                allLabelers = allLabelers,
                reason = reason,
                loadError = null,
            )
        }

        private fun refreshLabelersAsync(reason: ComAtprotoModerationDefsReasonType) {
            val activeSession = sessionId
            labelerRefreshJob?.cancel()
            _state.update {
                it.copy(
                    step = 3,
                    eligibleLabelers = emptyList(),
                    labeler = null,
                    isLoadingLabelers = true,
                    labelerLoadError = null,
                )
            }

            labelerRefreshJob =
                viewModelScope.launch {
                    val result = labelerSubscriptionService.refreshLabelers()
                    if (activeSession != sessionId) return@launch
                    val current = _state.value
                    if (current.step != 3 || current.option?.reason != reason) return@launch

                    result
                        .onSuccess {
                            applyEligibleLabelers(
                                allLabelers = labelerSubscriptionService.myLabelers.value,
                                reason = reason,
                                loadError = null,
                            )
                        }.onFailure { e ->
                            Timber.e(e, "Failed to refresh subscribed labelers")
                            val mapped =
                                UiErrorMapper.map(
                                    throwable = e,
                                    fallbackTitle = "Couldn't load moderation services",
                                    fallbackMessage = "Couldn't load your subscribed moderation services.",
                                )
                            applyEligibleLabelers(
                                allLabelers = emptyList(),
                                reason = reason,
                                loadError = mapped.message,
                            )
                        }
                }
        }

        private fun applyEligibleLabelers(
            allLabelers: List<LabelerView>,
            reason: ComAtprotoModerationDefsReasonType,
            loadError: String?,
        ) {
            val eligible = filterEligibleLabelers(allLabelers, reason, _state.value.subject)

            if (eligible.isEmpty()) {
                _state.update {
                    it.copy(
                        eligibleLabelers = listOf(DEFAULT_BSKY_LABELER),
                        labeler = null,
                        step = 3,
                        isLoadingLabelers = false,
                        labelerLoadError = loadError,
                    )
                }
                return
            }

            val autoSelected = if (eligible.size == 1 && loadError == null) eligible.first() else null

            _state.update {
                it.copy(
                    eligibleLabelers = eligible,
                    labeler = autoSelected,
                    step = if (autoSelected != null) 4 else 3,
                    isLoadingLabelers = false,
                    labelerLoadError = loadError,
                )
            }
        }

        fun selectLabeler(labeler: LabelerView) {
            _state.update {
                it.copy(
                    labeler = labeler,
                    step = 4,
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
            val currentStep = _state.value.step
            if (currentStep == 3) {
                labelerRefreshJob?.cancel()
                labelerRefreshJob = null
            }
            _state.update { current ->
                when (current.step) {
                    4 ->
                        if (current.eligibleLabelers.size == 1 && current.labelerLoadError == null) {
                            if (current.category?.key == "other") {
                                current.copy(
                                    step = 1,
                                    category = null,
                                    option = null,
                                    labeler = null,
                                    error = null,
                                )
                            } else {
                                current.copy(
                                    step = 2,
                                    labeler = null,
                                    error = null,
                                )
                            }
                        } else {
                            current.copy(step = 3, error = null)
                        }
                    3 ->
                        if (current.category?.key == "other") {
                            current.copy(
                                step = 1,
                                category = null,
                                option = null,
                                isLoadingLabelers = false,
                                labelerLoadError = null,
                                error = null,
                            )
                        } else {
                            current.copy(
                                step = 2,
                                isLoadingLabelers = false,
                                labelerLoadError = null,
                                error = null,
                            )
                        }
                    2 -> current.copy(step = 1, option = null, nciiIsDepicted = null, error = null)
                    else -> current
                }
            }
        }

        fun submit() {
            val s = _state.value
            if (s.isSubmitting || s.done) return
            val subject = s.subject ?: return
            val option = s.option ?: return
            val labeler = s.labeler ?: return

            val effectiveReason = ReasonCompat.effectiveReason(option.reason, labeler.reasonTypes)
            val modToolMeta =
                if (s.includeVideoTimestamp && labeler.isAppLabeler && s.videoTimestampSeconds != null) {
                    ReportModToolMeta(s.videoTimestampSeconds)
                } else {
                    null
                }

            val activeSession = sessionId
            _state.update { it.copy(isSubmitting = true, error = null) }

            viewModelScope.launch {
                moderationRepository
                    .createReport(
                        reasonType = effectiveReason,
                        subject = subject,
                        reason = s.details.takeIf { it.isNotBlank() },
                        labelerDid = if (labeler.isAppLabeler) null else labeler.did,
                        modToolMeta = modToolMeta,
                    ).onSuccess {
                        if (activeSession != sessionId) return@launch
                        _state.update { it.copy(isSubmitting = false, done = true) }
                    }.onFailure { e ->
                        if (activeSession != sessionId) return@launch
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

        companion object {
            val DEFAULT_BSKY_LABELER: LabelerView =
                LabelerView(
                    uri = "at://$BSKY_MODERATION_DID/app.bsky.labeler.service/self",
                    did = BSKY_MODERATION_DID,
                    handle = "moderation.bsky.app",
                    displayName = "Bluesky Moderation Service",
                    description = null,
                    avatarUrl = null,
                    likeCount = 0,
                    likeUri = null,
                    labelValues = emptyList(),
                    definitions = emptyList(),
                    reasonTypes = null,
                    subjectTypes = null,
                    subjectCollections = null,
                    isAppLabeler = true,
                    isRegionallyMandated = false,
                )
        }
    }

private fun filterEligibleLabelers(
    allLabelers: List<LabelerView>,
    reason: ComAtprotoModerationDefsReasonType,
    subject: ReportSubject?,
): List<LabelerView> {
    val isBskyOnlyReason = reason in ReportOptions.bskyOnlyReasons
    return allLabelers.filter { labeler ->
        if (isBskyOnlyReason) {
            labeler.isAppLabeler
        } else {
            isReasonEligible(labeler, reason) &&
                isSubjectTypeEligible(labeler, subject) &&
                isCollectionEligible(labeler, subject)
        }
    }
}

private fun isReasonEligible(
    labeler: LabelerView,
    reason: ComAtprotoModerationDefsReasonType,
): Boolean {
    val reasonTypes = labeler.reasonTypes ?: return true
    return reason in reasonTypes || ReasonCompat.newToOld[reason]?.let { it in reasonTypes } == true
}

private fun isSubjectTypeEligible(
    labeler: LabelerView,
    subject: ReportSubject?,
): Boolean =
    when (subject) {
        is ReportSubject.Account ->
            labeler.subjectTypes == null ||
                ComAtprotoModerationDefsSubjectType.ACCOUNT in labeler.subjectTypes
        is ReportSubject.Post, is ReportSubject.Record ->
            labeler.subjectTypes == null ||
                ComAtprotoModerationDefsSubjectType.RECORD in labeler.subjectTypes
        is ReportSubject.ConvoMessage, is ReportSubject.ChatMessage -> labeler.isAppLabeler
        null -> true
    }

private fun isCollectionEligible(
    labeler: LabelerView,
    subject: ReportSubject?,
): Boolean =
    when (subject) {
        is ReportSubject.Post ->
            labeler.subjectCollections == null ||
                "app.bsky.feed.post" in labeler.subjectCollections
        is ReportSubject.Record -> {
            val nsid =
                subject.uri
                    .removePrefix("at://")
                    .split("/")
                    .getOrNull(1)
            labeler.subjectCollections == null || nsid == null || nsid in labeler.subjectCollections
        }
        else -> true
    }
