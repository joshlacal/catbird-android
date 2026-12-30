package blue.catbird.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import blue.catbird.R
import blue.catbird.data.auth.Account
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AuthRepository
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import coil3.compose.AsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AccountSwitcherUiState(
    val accounts: List<Account> = emptyList(),
    val currentDid: String? = null,
    /** Account being activated; rows are disabled and the sheet cannot close meanwhile. */
    val switchingDid: String? = null,
    /** Plain-language failure for the last attempt; the previous account is still active. */
    val errorMessage: String? = null,
    /** Account the failed attempt targeted, for Try again. */
    val failedDid: String? = null,
) {
    val isSwitching: Boolean get() = switchingDid != null
}

private data class SwitchProgress(
    val switchingDid: String? = null,
    val errorMessage: String? = null,
    val failedDid: String? = null,
)

/** Activates another saved account. Production uses [AuthRepository.switchAccount]. */
fun interface AccountSwitchAction {
    suspend fun switchTo(did: String): Result<Unit>
}

@HiltViewModel
class AccountSwitcherViewModel internal constructor(
    private val accountManager: AccountManager,
    private val switchAction: AccountSwitchAction,
) : ViewModel() {
    @Inject
    constructor(
        accountManager: AccountManager,
        authRepository: AuthRepository,
    ) : this(accountManager, AccountSwitchAction { authRepository.switchAccount(it) })

    private val progress = MutableStateFlow(SwitchProgress())

    val uiState: StateFlow<AccountSwitcherUiState> =
        combine(
            accountManager.accounts,
            accountManager.currentDid,
            progress,
        ) { accounts, currentDid, p ->
            AccountSwitcherUiState(accounts, currentDid, p.switchingDid, p.errorMessage, p.failedDid)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue =
                AccountSwitcherUiState(
                    accounts = accountManager.accounts.value,
                    currentDid = accountManager.currentDid.value,
                ),
        )

    /**
     * Starts a switch unless one is already running. [onSwitched] runs only when the new
     * account is active; on failure the sheet stays open with an error and Try again.
     */
    fun switchAccount(
        did: String,
        onSwitched: () -> Unit,
    ) {
        if (progress.value.switchingDid != null) return
        progress.value = SwitchProgress(switchingDid = did)
        viewModelScope.launch {
            val result =
                try {
                    switchAction.switchTo(did)
                } catch (e: CancellationException) {
                    progress.value = SwitchProgress()
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            if (result.isSuccess) {
                progress.value = SwitchProgress()
                onSwitched()
            } else {
                progress.value = SwitchProgress(errorMessage = SWITCH_FAILED_MESSAGE, failedDid = did)
            }
        }
    }

    fun retry(onSwitched: () -> Unit) {
        val did = progress.value.failedDid ?: return
        switchAccount(did, onSwitched)
    }

    fun dismissError() {
        if (progress.value.switchingDid == null) progress.value = SwitchProgress()
    }

    companion object {
        const val SWITCH_FAILED_MESSAGE =
            "Couldn't switch accounts. You're still signed in to your current account. " +
                "Check your connection and try again."
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountSwitcherSheet(
    onDismiss: () -> Unit,
    onAddAccount: () -> Unit = {},
    onAccountSwitched: () -> Unit = {},
    viewModel: AccountSwitcherViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isSwitching = uiState.isSwitching
    val sheetState =
        rememberModalBottomSheetState(
            // Block swipe-to-dismiss while a switch is in flight.
            confirmValueChange = { target -> target != SheetValue.Hidden || !viewModel.uiState.value.isSwitching },
        )

    CatbirdModalBottomSheet(
        onDismissRequest = { if (!isSwitching) onDismiss() },
        sheetState = sheetState,
        shape =
            androidx.compose.foundation.shape
                .RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_detail_switch_account),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )

            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(uiState.accounts, key = { it.did }) { account ->
                    val isCurrent = account.did == uiState.currentDid
                    val isSwitchingTo = account.did == uiState.switchingDid

                    Surface(
                        shape =
                            androidx.compose.foundation.shape
                                .RoundedCornerShape(18.dp),
                        color =
                            if (isCurrent) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(
                                    androidx.compose.foundation.shape
                                        .RoundedCornerShape(18.dp),
                                ).selectable(selected = isCurrent, enabled = !isSwitching, role = Role.RadioButton) {
                                    if (!isCurrent) {
                                        viewModel.switchAccount(account.did) {
                                            onAccountSwitched()
                                            onDismiss()
                                        }
                                    } else {
                                        onDismiss()
                                    }
                                },
                    ) {
                        ListItem(
                            colors =
                                androidx.compose.material3.ListItemDefaults.colors(
                                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                                ),
                            headlineContent = {
                                Text(
                                    text = account.handle?.let { "@$it" } ?: account.did,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                )
                            },
                            leadingContent = {
                                if (account.avatarUrl != null) {
                                    AsyncImage(
                                        model = account.avatarUrl,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier =
                                            Modifier
                                                .size(40.dp)
                                                .clip(CircleShape),
                                    )
                                } else {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier.size(40.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = account.handle?.take(1)?.uppercase() ?: "@",
                                                style = MaterialTheme.typography.titleSmall,
                                            )
                                        }
                                    }
                                }
                            },
                            trailingContent = {
                                if (isSwitchingTo) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        modifier =
                                            Modifier
                                                .size(24.dp)
                                                .semantics { contentDescription = "Switching account" },
                                    )
                                } else if (isCurrent) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = "Current account",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            },
                        )
                    }
                }
            }

            uiState.errorMessage?.let { message ->
                AccountSwitchErrorCard(
                    message = message,
                    onRetry = {
                        viewModel.retry(
                            onSwitched = {
                                onAccountSwitched()
                                onDismiss()
                            },
                        )
                    },
                )
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
            )

            OutlinedButton(
                enabled = !isSwitching,
                onClick = {
                    onDismiss()
                    onAddAccount()
                },
                shape = CircleShape,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.settings_add_another_account))
            }
        }
    }
}

@Composable
private fun AccountSwitchErrorCard(
    message: String,
    onRetry: () -> Unit,
) {
    Surface(
        shape =
            androidx.compose.foundation.shape
                .RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            TextButton(onClick = onRetry, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.streamplace_retry))
            }
        }
    }
}
