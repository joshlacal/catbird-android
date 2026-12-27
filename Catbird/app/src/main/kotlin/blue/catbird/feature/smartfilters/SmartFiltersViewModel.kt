package blue.catbird.feature.smartfilters

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.feed.SmartFilterRule
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.IOException
import javax.inject.Inject

internal data class SmartFiltersUiState(
    val ownerDid: String? = null,
    val rules: List<SmartFilterRule> = emptyList(),
    val loadError: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
internal class SmartFiltersViewModel
    @Inject
    constructor(
        private val accounts: AccountManager,
        private val store: SmartFilterStore,
        private val profiles: ProfileRepository,
    ) : ViewModel() {
        val state =
            accounts.currentDid
                .flatMapLatest { did ->
                    if (did == null) {
                        flowOf(SmartFiltersUiState())
                    } else {
                        store.observe(did).map { SmartFiltersUiState(did, it) }.catch {
                            emit(SmartFiltersUiState(did, loadError = true))
                        }
                    }
                }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SmartFiltersUiState())

        private val _busy = MutableStateFlow(false)
        val busy = _busy.asStateFlow()
        private val _error = MutableStateFlow<String?>(null)
        val error = _error.asStateFlow()

        fun clearError() {
            _error.value = null
        }

        fun save(
            did: String,
            rule: SmartFilterRule,
            actor: String,
            done: () -> Unit,
        ) {
            mutate(did) {
                val input = actor.trim().removePrefix("@")
                val resolved =
                    when {
                        input.isBlank() -> rule.copy(targetDid = null, targetHandle = null)
                        rule.targetDid != null && input in listOf(rule.targetHandle, rule.targetDid) -> rule
                        else -> {
                            val profile =
                                profiles.getProfile(input).getOrElse {
                                    if (it is CancellationException) throw it
                                    Timber.w(it, "Failed to resolve smart filter account")
                                    if (did == accounts.currentDid.value) {
                                        _error.value = "Could not find this account"
                                    }
                                    return@mutate
                                }
                            if (profile.did == did) {
                                if (did == accounts.currentDid.value) {
                                    _error.value = "Leave the account blank for a Home-wide filter"
                                }
                                return@mutate
                            }
                            rule.copy(targetDid = profile.did, targetHandle = profile.handle)
                        }
                    }
                store.update(did) { existing -> existing.filterNot { it.id == rule.id } + resolved }
                if (did == accounts.currentDid.value) done()
            }
        }

        fun enable(
            did: String,
            ruleId: String,
            enabled: Boolean,
        ) = mutate(did) {
            store.update(did) { rules -> rules.map { if (it.id == ruleId) it.copy(enabled = enabled) else it } }
        }

        fun remove(
            did: String,
            ruleId: String,
        ) = mutate(did) {
            store.update(did) { rules -> rules.filterNot { it.id == ruleId } }
        }

        private fun reportFailure(
            did: String,
            failure: Exception,
        ) {
            Timber.e(failure, "Failed to update smart filter")
            if (did == accounts.currentDid.value) _error.value = UiErrorMapper.map(failure).message
        }

        private fun mutate(
            did: String,
            action: suspend () -> Unit,
        ) {
            if (_busy.value || did != accounts.currentDid.value) return
            _busy.value = true
            clearError()
            viewModelScope.launch {
                try {
                    action()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: IOException) {
                    reportFailure(did, failure)
                } catch (failure: IllegalArgumentException) {
                    reportFailure(did, failure)
                } catch (failure: IllegalStateException) {
                    reportFailure(did, failure)
                } finally {
                    _busy.value = false
                }
            }
        }
    }
