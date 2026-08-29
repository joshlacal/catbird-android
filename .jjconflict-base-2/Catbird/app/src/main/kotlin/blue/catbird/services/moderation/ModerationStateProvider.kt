package blue.catbird.services.moderation

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.di.ApplicationScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ModerationStateProvider @Inject constructor(
    private val preferencesRepository: PreferencesRepository,
    private val definitionsRepository: LabelerDefinitionsRepository,
    private val accountManager: AccountManager,
    @ApplicationScope private val scope: CoroutineScope,
) {
    /** Bumps whenever any engine input changes: moderation prefs, label defs, current account. */
    val revision: StateFlow<Long> = combine(
        preferencesRepository.preferences.map { it.moderationPrefs }.distinctUntilChanged(),
        definitionsRepository.labelDefs,
        accountManager.currentDid
    ) { _, _, _ -> Unit }
        .scan(0L) { acc, _ -> acc + 1L }
        .stateIn(scope, SharingStarted.Eagerly, 0L)

    /** True once the Bluesky labeler's definitions are resolvable (Room-seeded on cold start). */
    val ready: StateFlow<Boolean> = definitionsRepository.labelDefs
        .map { BSKY_MODERATION_DID in it }
        .stateIn(scope, SharingStarted.Eagerly, false)
}
