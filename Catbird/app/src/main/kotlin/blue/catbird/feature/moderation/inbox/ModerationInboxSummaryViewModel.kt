package blue.catbird.feature.moderation.inbox

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import blue.catbird.R
import blue.catbird.data.auth.AccountManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
internal class ModerationInboxSummaryViewModel
    @Inject
    constructor(
        accounts: AccountManager,
        repository: ModerationInboxRepository,
    ) : ViewModel() {
        // The row gets fresh counts when the user returns after reading the inbox.
        val unread =
            accounts.currentDid
                .mapLatest { did ->
                    if (did == null) return@mapLatest null
                    inboxRequest { repository.counts(did).total }.getOrNull()
                }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), null)
    }

@Composable
internal fun moderationInboxEntryTitle(): String {
    val model: ModerationInboxSummaryViewModel = hiltViewModel()
    val unread by model.unread.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val total = unread ?: 0
    return if (total > 0) stringResource(R.string.inbox_title_unread, total) else stringResource(R.string.inbox_title)
}
