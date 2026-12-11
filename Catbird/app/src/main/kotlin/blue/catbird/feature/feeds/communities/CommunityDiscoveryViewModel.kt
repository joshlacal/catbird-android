package blue.catbird.feature.feeds.communities

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.R
import blue.catbird.data.auth.AccountManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

internal data class CommunityState(
    val query: String = "",
    val entries: List<CommunitySummary> = emptyList(),
    val cursor: String? = null,
    val selected: CommunitySummary? = null,
    val detail: CommunityDetail? = null,
    val loading: Boolean = true,
    @StringRes val error: Int? = null,
) {
    val canLoadMore: Boolean get() = !loading && error == null

    fun append(
        page: CommunityPage,
        usedCursor: String?,
    ) = copy(
        entries = (entries + page.entries).distinctBy { it.id },
        cursor = page.cursor?.takeIf { it.isNotEmpty() && it != usedCursor },
    )
}

@HiltViewModel
internal class CommunityDiscoveryViewModel
    @Inject
    constructor(
        private val catalog: CommunityCatalog,
        private val accounts: AccountManager,
    ) : ViewModel() {
        private val mutable = MutableStateFlow(CommunityState())
        val state = mutable.asStateFlow()
        private var job: Job? = null

        init {
            viewModelScope.launch {
                accounts.currentDid.collect { did ->
                    job?.cancel()
                    mutable.value = CommunityState()
                    if (did == null) {
                        mutable.value = CommunityState(loading = false, error = R.string.communities_signed_out)
                    } else {
                        loadPage()
                    }
                }
            }
        }

        fun search(query: String) {
            if (query == state.value.query) return
            mutable.value = CommunityState(query = query)
            loadPage(debounce = true)
        }

        fun more() {
            if (!state.value.loading && state.value.cursor != null) loadPage()
        }

        private fun loadPage(debounce: Boolean = false) {
            val before = state.value
            request { did ->
                if (debounce) delay(300)
                val page = catalog.page(did, before.query, before.cursor)
                before.append(page, before.cursor)
            }
        }

        fun open(summary: CommunitySummary) {
            mutable.update { it.copy(selected = summary, detail = null) }
            request { did -> state.value.copy(detail = catalog.detail(did, summary.id)) }
        }

        fun moreMembers() {
            val detail = state.value.detail ?: return
            request { did -> state.value.copy(detail = catalog.moreMembers(did, detail)) }
        }

        fun retry() {
            val before = state.value
            when {
                before.detail != null -> moreMembers()
                before.selected != null -> open(before.selected)
                else -> loadPage()
            }
        }

        fun close() {
            job?.cancel()
            mutable.update { it.copy(selected = null, detail = null, loading = false, error = null) }
        }

        private fun request(fetch: suspend (String) -> CommunityState) {
            job?.cancel()
            val did = accounts.currentDid.value ?: return
            mutable.update { it.copy(loading = true, error = null) }
            job =
                viewModelScope.launch {
                    runCatching { fetch(did) }
                        .onSuccess { next ->
                            currentCoroutineContext().ensureActive()
                            if (accounts.currentDid.value == did) mutable.value = next.copy(loading = false, error = null)
                        }.onFailure { failure ->
                            if (failure is CancellationException) throw failure
                            currentCoroutineContext().ensureActive()
                            if (accounts.currentDid.value == did) {
                                mutable.update {
                                    it.copy(
                                        loading = false,
                                        error = (failure as? CatalogFailure)?.messageRes ?: R.string.communities_error,
                                    )
                                }
                            }
                        }
                }
        }
    }
