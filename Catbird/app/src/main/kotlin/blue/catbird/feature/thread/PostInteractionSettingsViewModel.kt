package blue.catbird.feature.thread

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ListRepository
import blue.catbird.data.repository.PostgateRepository
import blue.catbird.data.repository.ThreadgateAllowSetting
import blue.catbird.data.repository.ThreadgateRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.petrel.generated.AppBskyFeedPostgateEmbeddingRulesUnion
import blue.catbird.petrel.generated.AppBskyFeedThreadgateAllowUnion
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class InteractionSettingsUiState(
    val rootPostUri: String = "",
    val allowSettings: List<ThreadgateAllowSetting> = listOf(ThreadgateAllowSetting.Everybody),
    val quotesEnabled: Boolean = true,
    val myLists: List<blue.catbird.feature.composer.ListRef> = emptyList(),
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class PostInteractionSettingsViewModel @Inject constructor(
    private val threadgateRepo: ThreadgateRepository,
    private val postgateRepo: PostgateRepository,
    private val listRepository: ListRepository,
    private val sessionManager: SessionManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(InteractionSettingsUiState())
    val uiState: StateFlow<InteractionSettingsUiState> = _uiState.asStateFlow()

    fun load(postUri: String) {
        _uiState.update { it.copy(rootPostUri = postUri, isLoading = true, error = null) }
        viewModelScope.launch {
            try {
                val threadgate = threadgateRepo.getRecord(postUri).getOrNull()
                val postgate = postgateRepo.getRecord(postUri).getOrNull()

                val allow = when (val rules = threadgate?.allow) {
                    null -> listOf(ThreadgateAllowSetting.Everybody)
                    else -> if (rules.isEmpty()) {
                        listOf(ThreadgateAllowSetting.Nobody)
                    } else {
                        val mapped = rules.mapNotNull { rule ->
                            when (rule) {
                                is AppBskyFeedThreadgateAllowUnion.MentionRule -> ThreadgateAllowSetting.Mentioned
                                is AppBskyFeedThreadgateAllowUnion.FollowingRule -> ThreadgateAllowSetting.Following
                                is AppBskyFeedThreadgateAllowUnion.FollowerRule -> ThreadgateAllowSetting.Followers
                                is AppBskyFeedThreadgateAllowUnion.ListRule -> ThreadgateAllowSetting.List(rule.value.list.value)
                                else -> null
                            }
                        }
                        mapped.ifEmpty { listOf(ThreadgateAllowSetting.Everybody) }
                    }
                }

                val quotesDisabled = postgate?.embeddingRules?.any {
                    it is AppBskyFeedPostgateEmbeddingRulesUnion.DisableRule
                } == true

                val did = sessionManager.getSession()?.did
                val lists = if (did != null) {
                    listRepository.getUserLists(did).getOrNull()?.lists?.map {
                        blue.catbird.feature.composer.ListRef(
                            uri = it.uri,
                            name = it.name,
                            avatar = it.avatarUrl,
                        )
                    }.orEmpty()
                } else emptyList()

                _uiState.update {
                    it.copy(
                        allowSettings = allow,
                        quotesEnabled = !quotesDisabled,
                        myLists = lists,
                        isLoading = false,
                        error = null
                    )
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to load interaction settings")
                _uiState.update { it.copy(isLoading = false, error = UiErrorMapper.map(e).message) }
            }
        }
    }

    fun setAllow(setting: ThreadgateAllowSetting, enabled: Boolean) {
        _uiState.update { current ->
            val updated = when (setting) {
                is ThreadgateAllowSetting.Everybody -> listOf(ThreadgateAllowSetting.Everybody)
                is ThreadgateAllowSetting.Nobody -> listOf(ThreadgateAllowSetting.Nobody)
                else -> {
                    val base = current.allowSettings.filter {
                        it !is ThreadgateAllowSetting.Everybody && it !is ThreadgateAllowSetting.Nobody
                    }.toMutableList()
                    if (enabled) {
                        if (!base.contains(setting)) base.add(setting)
                    } else {
                        base.remove(setting)
                    }
                    if (base.isEmpty()) listOf(ThreadgateAllowSetting.Everybody) else base
                }
            }
            current.copy(allowSettings = updated)
        }
    }

    fun setQuotesEnabled(enabled: Boolean) {
        _uiState.update { it.copy(quotesEnabled = enabled) }
    }

    fun save(onDone: () -> Unit) {
        val state = _uiState.value
        if (state.rootPostUri.isBlank() || state.isSaving) return
        _uiState.update { it.copy(isSaving = true, error = null) }

        viewModelScope.launch {
            try {
                threadgateRepo.setAllowRules(state.rootPostUri, state.allowSettings).getOrThrow()
                postgateRepo.setEmbeddingEnabled(state.rootPostUri, state.quotesEnabled).getOrThrow()
                _uiState.update { it.copy(isSaving = false) }
                onDone()
            } catch (e: Exception) {
                Timber.e(e, "Failed to save interaction settings")
                _uiState.update { it.copy(isSaving = false, error = UiErrorMapper.map(e).message) }
            }
        }
    }
}
