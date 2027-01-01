package blue.catbird.data.chat

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.di.ApplicationScope
import blue.catbird.domain.model.UnreadCounts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Singleton holder for unread conversation counts (accepted & request).
 * Sentinel-capped at 100 ("more than 99").
 */
@Singleton
class UnreadCountsHolder
    @Inject
    constructor(
        private val repo: BlueskyConversationRepository,
        private val bus: ChatEventBus,
        @ApplicationScope private val scope: CoroutineScope,
        private val accountManager: AccountManager? = null,
    ) {
        private val _counts = MutableStateFlow(UnreadCounts(accepted = 0, requests = 0))
        val counts: StateFlow<UnreadCounts> = _counts.asStateFlow()

        init {
            val initialDid = accountManager?.currentDid?.value
            refreshFor(initialDid)
            accountManager?.let { manager ->
                scope.launch {
                    var lastDid = initialDid
                    manager.currentDid.collect { did ->
                        if (did != lastDid) {
                            lastDid = did
                            onAccountChanged(did)
                        }
                    }
                }
            }
            scope.launch {
                bus.events.collect { event ->
                    if (event is ChatEventBus.BusEvent.Logs || event is ChatEventBus.BusEvent.Connected) {
                        refresh()
                    }
                }
            }
        }

        fun refresh() = refreshFor(accountManager?.currentDid?.value)

        private fun refreshFor(did: String?) {
            // The holder is constructed even on the sign-in screen. Restoration or
            // sign-in will emit the first account through currentDid.
            if (accountManager != null && did == null) return
            scope.launch {
                if (accountManager?.currentDid?.value != did) return@launch
                repo.getUnreadCounts().fold(
                    onSuccess = { unread ->
                        if (accountManager?.currentDid?.value == did) _counts.value = unread
                    },
                    onFailure = { err ->
                        Timber.w(err, "Failed to refresh unread counts")
                    },
                )
            }
        }

        /**
         * The active account changed: the previous account's badge must not show for even one
         * frame. Zero the counts, restart the chat log cursor for the new account (its first
         * poll emits Connected, which refreshes again), and fetch the new account's counts.
         */
        internal fun onAccountChanged(did: String?) {
            _counts.value = UnreadCounts(accepted = 0, requests = 0)
            bus.resetForAccountChange()
            if (did != null) refresh()
        }

        fun optimisticConvoRead(status: String?) {
            _counts.update { current ->
                if (status == "request") {
                    if (current.requests < UnreadCounts.CAP && current.requests > 0) {
                        current.copy(requests = current.requests - 1)
                    } else {
                        current
                    }
                } else {
                    if (current.accepted < UnreadCounts.CAP && current.accepted > 0) {
                        current.copy(accepted = current.accepted - 1)
                    } else {
                        current
                    }
                }
            }
        }

        internal fun setForTest(counts: UnreadCounts) {
            _counts.value = counts
        }
    }
