package blue.catbird.feature.composer.interactionsettings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.feature.composer.ListRef
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.feature.composer.toActorDefsAllowUnion
import blue.catbird.feature.composer.threadgateSettingsFromPref
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPrefPostgateEmbeddingRulesUnion
import blue.catbird.petrel.generated.AppBskyFeedPostgateDisableRule
import blue.catbird.petrel.generated.AppBskyGraphGetListsParameters
import blue.catbird.petrel.generated.getLists
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class PostInteractionDefaultsUiState(
    val isLoading: Boolean = true,
    val myLists: List<ListRef> = emptyList(),
    val settings: List<ThreadgateSetting> = listOf(ThreadgateSetting.Everybody),
    val quotesDisabled: Boolean = false,
    val canSave: Boolean = false,
    val isSaving: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class PostInteractionDefaultsViewModel @Inject constructor(
    private val preferencesRepository: PreferencesRepository,
    private val atProtoClient: ATProtoClient,
    private val sessionManager: SessionManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PostInteractionDefaultsUiState())
    val uiState: StateFlow<PostInteractionDefaultsUiState> = _uiState.asStateFlow()

    private var baselineSettings: List<ThreadgateSetting> = listOf(ThreadgateSetting.Everybody)
    private var baselineQuotesDisabled: Boolean = false

    init {
        loadData()
    }

    private fun loadData() {
        viewModelScope.launch {
            try {
                // 1. Fetch current preference
                val bskyPrefs = preferencesRepository.preferences.first()
                val (loadedSettings, loadedQuotesDisabled) = threadgateSettingsFromPref(bskyPrefs.postInteractionSettings)

                baselineSettings = loadedSettings
                baselineQuotesDisabled = loadedQuotesDisabled

                // 2. Fetch user's curate lists
                val session = sessionManager.getSession()
                val lists = if (session != null) {
                    val resp = atProtoClient.app.bsky.graph.getLists(
                        AppBskyGraphGetListsParameters(
                            actor = ATIdentifier.parse(session.did),
                            limit = 50,
                        )
                    )
                    resp.data?.lists?.map { list ->
                        ListRef(
                            uri = list.uri.toString(),
                            name = list.name,
                            avatar = list.avatar?.toString(),
                        )
                    } ?: emptyList()
                } else {
                    emptyList()
                }

                _uiState.update {
                    it.copy(
                        isLoading = false,
                        settings = loadedSettings,
                        quotesDisabled = loadedQuotesDisabled,
                        myLists = lists,
                        canSave = false,
                    )
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to load interaction defaults")
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun onChange(settings: List<ThreadgateSetting>, quotesDisabled: Boolean) {
        val isDifferent = settings != baselineSettings || quotesDisabled != baselineQuotesDisabled
        _uiState.update {
            it.copy(
                settings = settings,
                quotesDisabled = quotesDisabled,
                canSave = isDifferent,
                error = null,
            )
        }
    }

    fun save() {
        val state = _uiState.value
        if (!state.canSave || state.isSaving) return

        _uiState.update { it.copy(isSaving = true, error = null) }

        viewModelScope.launch {
            try {
                val threadgateAllow = state.settings.toActorDefsAllowUnion()
                val postgateRules = if (state.quotesDisabled) {
                    listOf(
                        AppBskyActorDefsPostInteractionSettingsPrefPostgateEmbeddingRulesUnion.DisableRule(
                            AppBskyFeedPostgateDisableRule()
                        )
                    )
                } else {
                    emptyList()
                }

                val result = preferencesRepository.setPostInteractionSettings(threadgateAllow, postgateRules)
                if (result.isSuccess) {
                    baselineSettings = state.settings
                    baselineQuotesDisabled = state.quotesDisabled
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            canSave = false,
                            error = null,
                        )
                    }
                } else {
                    val failure = result.exceptionOrNull()
                    Timber.e(failure, "Failed to save interaction defaults")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = failure ?: IllegalStateException("Failed to save interaction defaults"),
                            fallbackTitle = "Couldn't save settings",
                            fallbackMessage = "We couldn't save your settings right now. Please try again.",
                        )
                    _uiState.update {
                        it.copy(isSaving = false, error = mapped.message)
                    }
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to save interaction defaults")
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        error = "Failed to save settings. Please try again.",
                    )
                }
            }
        }
    }
}
