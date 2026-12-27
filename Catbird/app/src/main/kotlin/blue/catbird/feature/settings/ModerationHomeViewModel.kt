package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.data.repository.ListSubscriptionRepository
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.feature.composer.threadgateSettingsFromPref
import blue.catbird.feature.moderation.inbox.ModerationInboxRepository
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPref
import blue.catbird.services.moderation.BSKY_MODERATION_DID
import blue.catbird.services.moderation.LabelerSubscriptionService
import blue.catbird.services.moderation.LabelerView
import blue.catbird.services.moderation.RegionalModerationAuthorities
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject

data class GlobalLabelPrefItem(
    val identifier: String,
    val name: String,
    val description: String,
    val pref: LabelPreference,
)

private data class AsyncModerationCounts(
    val inboxUnreadCount: Int? = null,
    val subscribedModListsCount: Int? = null,
    val mutedAccountsCount: Int? = null,
    val mutedAccountsHasMore: Boolean = false,
    val blockedAccountsCount: Int? = null,
    val blockedAccountsHasMore: Boolean = false,
)

data class ModerationHomeUiState(
    val isLoading: Boolean = true,
    val error: String? = null,
    val adultContentEnabled: Boolean = false,
    val globalLabelPrefs: List<GlobalLabelPrefItem> = emptyList(),
    val labelers: List<LabelerView> = emptyList(),
    val unavailableLabelerDids: List<String> = emptyList(),
    val isRemovingUnavailable: Boolean = false,
    val moderationInboxUnreadCount: Int? = null,
    val interactionDefaultsSummary: String = "Everyone",
    val activeMutedWordsCount: Int = 0,
    val subscribedModListsCount: Int? = null,
    val mutedAccountsCount: Int? = null,
    val mutedAccountsHasMore: Boolean = false,
    val blockedAccountsCount: Int? = null,
    val blockedAccountsHasMore: Boolean = false,
    val verificationBadgesHidden: Boolean = false,
)

@HiltViewModel
class ModerationHomeViewModel
    @Inject
    constructor(
        private val preferencesRepository: PreferencesRepository,
        private val labelerSubscriptionService: LabelerSubscriptionService,
        private val moderationRepository: ModerationRepository,
        private val listSubscriptionRepository: ListSubscriptionRepository,
        private val moderationInboxRepository: ModerationInboxRepository,
        private val accountManager: AccountManager,
    ) : ViewModel() {
        private val _isRemovingUnavailable = MutableStateFlow(false)
        private val _asyncCounts = MutableStateFlow(AsyncModerationCounts())
        private val _refreshTicks = MutableStateFlow(0L)

        init {
            viewModelScope.launch {
                combine(accountManager.currentDid, _refreshTicks) { did, _ -> did }
                    .collectLatest { did ->
                        if (did == null) {
                            _asyncCounts.value = AsyncModerationCounts()
                            return@collectLatest
                        }
                        hydrateAsyncCounts(did)
                    }
            }
        }

        fun refreshAsyncCounts() {
            _refreshTicks.update { it + 1 }
        }

        val uiState: StateFlow<ModerationHomeUiState> =
            combine(
                preferencesRepository.preferences,
                labelerSubscriptionService.myLabelers,
                _isRemovingUnavailable,
                _asyncCounts,
            ) { prefs, labelersList, isRemoving, asyncCounts ->
                val modPrefs = prefs.moderationPrefs
                val adultEnabled = modPrefs.adultContentEnabled
                val now = Instant.now()
                val activeMutedWords =
                    modPrefs.mutedWords.count { word ->
                        word.expiresAt == null || word.expiresAt.isAfter(now)
                    }

                val globalItems =
                    listOf(
                        GlobalLabelPrefItem(
                            identifier = "porn",
                            name = "Adult Content",
                            description = "Explicit sexual images and videos.",
                            pref = modPrefs.labels["porn"] ?: LabelPreference.HIDE,
                        ),
                        GlobalLabelPrefItem(
                            identifier = "sexual",
                            name = "Sexually Suggestive",
                            description = "Does not include nudity.",
                            pref = modPrefs.labels["sexual"] ?: LabelPreference.WARN,
                        ),
                        GlobalLabelPrefItem(
                            identifier = "graphic-media",
                            name = "Graphic Media",
                            description = "Media that may be disturbing (gore, violence, etc.).",
                            pref = modPrefs.labels["graphic-media"] ?: modPrefs.labels["gore"] ?: LabelPreference.WARN,
                        ),
                        GlobalLabelPrefItem(
                            identifier = "nudity",
                            name = "Non-sexual Nudity",
                            description = "Artistic or other non-sexual nudity.",
                            pref = modPrefs.labels["nudity"] ?: LabelPreference.WARN,
                        ),
                    )

                val fetchedDids = labelersList.map { it.did }.toSet()
                val unavailableDids =
                    modPrefs.labelers.filter { did ->
                        did !in fetchedDids &&
                            did != BSKY_MODERATION_DID &&
                            !RegionalModerationAuthorities.isNonConfigurable(did)
                    }

                ModerationHomeUiState(
                    isLoading = false,
                    error = null,
                    adultContentEnabled = adultEnabled,
                    globalLabelPrefs = globalItems,
                    labelers = labelersList,
                    unavailableLabelerDids = unavailableDids,
                    isRemovingUnavailable = isRemoving,
                    moderationInboxUnreadCount = asyncCounts.inboxUnreadCount,
                    interactionDefaultsSummary = formatInteractionDefaultsSummary(prefs.postInteractionSettings),
                    activeMutedWordsCount = activeMutedWords,
                    subscribedModListsCount = asyncCounts.subscribedModListsCount,
                    mutedAccountsCount = asyncCounts.mutedAccountsCount,
                    mutedAccountsHasMore = asyncCounts.mutedAccountsHasMore,
                    blockedAccountsCount = asyncCounts.blockedAccountsCount,
                    blockedAccountsHasMore = asyncCounts.blockedAccountsHasMore,
                    verificationBadgesHidden = prefs.verificationHideBadges,
                )
            }.stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5000),
                ModerationHomeUiState(isLoading = true),
            )

        private suspend fun hydrateAsyncCounts(did: String) {
            coroutineScope {
                val inboxDeferred =
                    async {
                        runCatchingNonCancellation { moderationInboxRepository.counts(did).total.toInt() }
                    }
                val modListsDeferred =
                    async {
                        runCatchingNonCancellation { listSubscriptionRepository.getSubscribedModLists().getOrNull()?.size }
                    }
                val mutedAccountsDeferred =
                    async {
                        runCatchingNonCancellation { moderationRepository.getMutedAccounts().getOrNull() }
                    }
                val blockedAccountsDeferred =
                    async {
                        runCatchingNonCancellation { moderationRepository.getBlockedAccounts().getOrNull() }
                    }

                val inboxUnread = inboxDeferred.await()
                val modListsCount = modListsDeferred.await()
                val mutedPage = mutedAccountsDeferred.await()
                val blockedPage = blockedAccountsDeferred.await()

                _asyncCounts.value =
                    AsyncModerationCounts(
                        inboxUnreadCount = inboxUnread,
                        subscribedModListsCount = modListsCount,
                        mutedAccountsCount = mutedPage?.profiles?.size,
                        mutedAccountsHasMore = mutedPage?.cursor != null,
                        blockedAccountsCount = blockedPage?.profiles?.size,
                        blockedAccountsHasMore = blockedPage?.cursor != null,
                    )
            }
        }

        private inline fun <T> runCatchingNonCancellation(block: () -> T): T? =
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }

        fun setAdultContentEnabled(enabled: Boolean) {
            viewModelScope.launch {
                preferencesRepository.setAdultContentEnabled(enabled)
            }
        }

        fun setGlobalLabelPref(
            label: String,
            pref: LabelPreference,
        ) {
            viewModelScope.launch {
                preferencesRepository.setContentLabelPref(label, pref, labelerDid = null)
            }
        }

        fun removeUnavailableLabelers() {
            val dids = uiState.value.unavailableLabelerDids
            if (dids.isEmpty()) return
            viewModelScope.launch {
                _isRemovingUnavailable.value = true
                try {
                    labelerSubscriptionService.removeUnavailable(dids)
                } finally {
                    _isRemovingUnavailable.value = false
                }
            }
        }
    }

internal fun formatInteractionDefaultsSummary(pref: AppBskyActorDefsPostInteractionSettingsPref?): String {
    val (settings, quotesDisabled) = threadgateSettingsFromPref(pref)
    return when {
        settings.any { it is ThreadgateSetting.Nobody } -> "Nobody"
        settings.any { it is ThreadgateSetting.Everybody } -> if (quotesDisabled) "No quotes" else "Everyone"
        settings.size == 1 ->
            when (settings.first()) {
                is ThreadgateSetting.Followers -> "Followers"
                is ThreadgateSetting.Following -> "Following"
                is ThreadgateSetting.Mention -> "Mentioned"
                is ThreadgateSetting.ListRule -> "1 list"
                is ThreadgateSetting.Everybody -> if (quotesDisabled) "No quotes" else "Everyone"
                is ThreadgateSetting.Nobody -> "Nobody"
            }
        else -> "Custom"
    }
}
