package blue.catbird.feature.profile

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.services.moderation.GlobalLabels
import blue.catbird.services.moderation.InterpretedLabelDefinition
import blue.catbird.services.moderation.LabelBlurs
import blue.catbird.services.moderation.LabelSeverity
import blue.catbird.services.moderation.LabelerView
import blue.catbird.services.moderation.LabelerSubscriptionService
import blue.catbird.services.moderation.MaxLabelersException
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import blue.catbird.util.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.time.Instant
import javax.inject.Inject

enum class LockedReason { ADULT_DISABLED, GLOBAL_LABEL, NOT_SUBSCRIBED }

data class LabelerLabelRow(
    val def: InterpretedLabelDefinition,
    val name: String,
    val description: String,
    val current: LabelPreference,
    val canWarn: Boolean,
    val lockedReason: LockedReason?,
)

data class LabelerUiState(
    val labeler: LabelerView? = null,
    val isLoading: Boolean = true,
    val error: String? = null,
    val isSubscribed: Boolean = false,
    val isSubscribing: Boolean = false,
    val isLiked: Boolean = false,
    val likeCount: Int = 0,
    val likeUri: String? = null,
    val isLiking: Boolean = false,
    val showMaxLabelersPrompt: Boolean = false,
    val labelRows: List<LabelerLabelRow> = emptyList(),
    val adultContentEnabled: Boolean = false,
)

@HiltViewModel
class LabelerViewModel @Inject constructor(
    private val labelerSubscriptionService: LabelerSubscriptionService,
    private val preferencesRepository: PreferencesRepository,
    private val atProtoClient: ATProtoClient,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    val did: String = savedStateHandle.get<String>("did") ?: ""

    private val _labeler = MutableStateFlow<LabelerView?>(null)
    private val _isLoading = MutableStateFlow(true)
    private val _isSubscribing = MutableStateFlow(false)
    private val _isLiking = MutableStateFlow(false)
    private val _showMaxLabelersPrompt = MutableStateFlow(false)
    private val _likeOverride = MutableStateFlow<Pair<Boolean, Int>?>(null)
    private val _error = MutableStateFlow<String?>(null)

    val uiState: StateFlow<LabelerUiState> = combine(
        _labeler,
        _isLoading,
        _isSubscribing,
        _isLiking,
        _showMaxLabelersPrompt,
        _likeOverride,
        preferencesRepository.preferences,
        _error
    ) { labeler, isLoading, isSubscribing, isLiking, showMaxPrompt, likeOverride, prefs, error ->
        val modPrefs = prefs.moderationPrefs
        val isSubscribed = did in modPrefs.labelers
        val adultContentEnabled = modPrefs.adultContentEnabled
        val labelerPrefs = modPrefs.labelersPrefs[did] ?: emptyMap()

        val labelRows = if (labeler != null) {
            labeler.definitions.map { def ->
                val canWarn = !(def.blurs == LabelBlurs.NONE && def.severity == LabelSeverity.NONE)
                val pref = labelerPrefs[def.identifier] ?: def.defaultSetting

                val lockedReason = when {
                    !isSubscribed -> LockedReason.NOT_SUBSCRIBED
                    def.definedBy == null -> LockedReason.GLOBAL_LABEL
                    def.adultOnly && !adultContentEnabled -> LockedReason.ADULT_DISABLED
                    else -> null
                }

                val currentPref = if (def.adultOnly && !adultContentEnabled) {
                    LabelPreference.HIDE
                } else if (!canWarn && pref == LabelPreference.WARN) {
                    LabelPreference.IGNORE
                } else {
                    pref
                }

                val name = when (def.identifier) {
                    "porn", "sexual" -> "Adult Content"
                    "graphic-media", "gore" -> "Graphic Media"
                    "nudity" -> "Non-sexual Nudity"
                    else -> def.localizedName ?: def.identifier
                }

                val desc = def.localizedDescription
                    ?: GlobalLabels.DEFS[def.identifier]?.localizedDescription
                    ?: "Label declared by labeler."

                LabelerLabelRow(
                    def = def,
                    name = name,
                    description = desc,
                    current = currentPref,
                    canWarn = canWarn,
                    lockedReason = lockedReason
                )
            }
        } else emptyList()

        val effectiveIsLiked = likeOverride?.first ?: (labeler?.likeUri != null)
        val effectiveLikeCount = likeOverride?.second ?: (labeler?.likeCount ?: 0)

        LabelerUiState(
            labeler = labeler,
            isLoading = isLoading,
            error = error,
            isSubscribed = isSubscribed,
            isSubscribing = isSubscribing,
            isLiked = effectiveIsLiked,
            likeCount = effectiveLikeCount,
            likeUri = labeler?.likeUri,
            isLiking = isLiking,
            showMaxLabelersPrompt = showMaxPrompt,
            labelRows = labelRows,
            adultContentEnabled = adultContentEnabled
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        LabelerUiState(isLoading = true)
    )

    init {
        loadLabeler()
    }

    fun loadLabeler() {
        if (did.isBlank()) return
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null
            labelerSubscriptionService.getLabeler(did)
                .onSuccess { view ->
                    _labeler.value = view
                    _isLoading.value = false
                }
                .onFailure { e ->
                    Timber.e(e, "Failed to load labeler: $did")
                    _error.value = e.message ?: "Failed to load labeler"
                    _isLoading.value = false
                }
        }
    }

    fun toggleSubscription() {
        val currentSubscribed = uiState.value.isSubscribed
        viewModelScope.launch {
            _isSubscribing.value = true
            try {
                if (currentSubscribed) {
                    labelerSubscriptionService.unsubscribe(did).getOrThrow()
                } else {
                    labelerSubscriptionService.subscribe(did).getOrThrow()
                }
            } catch (e: MaxLabelersException) {
                _showMaxLabelersPrompt.value = true
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update subscription"
            } finally {
                _isSubscribing.value = false
            }
        }
    }

    fun dismissMaxLabelersPrompt() {
        _showMaxLabelersPrompt.value = false
    }

    fun setLabelPref(identifier: String, pref: LabelPreference) {
        viewModelScope.launch {
            preferencesRepository.setContentLabelPref(identifier, pref, labelerDid = did)
        }
    }

    fun toggleLike() {
        val labeler = _labeler.value ?: return
        val currentlyLiked = uiState.value.isLiked
        val currentCount = uiState.value.likeCount

        val newLiked = !currentlyLiked
        val newCount = if (newLiked) currentCount + 1 else (currentCount - 1).coerceAtLeast(0)
        _likeOverride.value = newLiked to newCount

        viewModelScope.launch {
            _isLiking.value = true
            try {
                if (newLiked) {
                    val record = buildJsonObject {
                        put("\$type", "app.bsky.feed.like")
                        put("subject", buildJsonObject {
                            put("uri", labeler.uri)
                            put("cid", "")
                        })
                        put("createdAt", Instant.now().toString())
                    }
                    atProtoClient.com.atproto.repo.createRecord(
                        ComAtprotoRepoCreateRecordInput(
                            repo = ATIdentifier.parse(did),
                            collection = NSID.parse("app.bsky.feed.like"),
                            record = record
                        )
                    )
                } else {
                    val likeUri = labeler.likeUri
                    if (likeUri != null) {
                        val repo = likeUri.substringAfter("at://").substringBefore("/")
                        val rkey = likeUri.substringAfterLast("/")
                        atProtoClient.com.atproto.repo.deleteRecord(
                            ComAtprotoRepoDeleteRecordInput(
                                repo = ATIdentifier.parse(repo),
                                collection = NSID.parse("app.bsky.feed.like"),
                                rkey = rkey
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to toggle like on labeler")
                _likeOverride.value = currentlyLiked to currentCount
            } finally {
                _isLiking.value = false
            }
        }
    }
}
