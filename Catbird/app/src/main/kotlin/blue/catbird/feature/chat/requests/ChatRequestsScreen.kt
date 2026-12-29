package blue.catbird.feature.chat.requests

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.feature.chat.bluesky.ReportMessageDialog
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdPullToRefreshBox
import blue.catbird.ui.components.CatbirdTopAppBar
import blue.catbird.ui.insets.CatbirdWindowInsets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatRequestsScreen(
    onBack: () -> Unit,
    onConvoClick: (String) -> Unit,
    viewModel: ChatRequestsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var reportingTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(uiState.currentUserDid) {
        reportingTarget = null
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            CatbirdTopAppBar(
                title = stringResource(R.string.chat_chat_requests),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (uiState.hasUnread) {
                        TextButton(onClick = { viewModel.markAllRead() }) {
                            Text(stringResource(R.string.chat_mark_all_read))
                        }
                    }
                },
            )
        },
    ) { padding ->
        CatbirdPullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            isInitialLoading = uiState.isLoading,
            onRefresh = { viewModel.refresh() },
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
        ) {
            if (uiState.isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            } else if (uiState.requests.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Default.DoneAll,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        )
                        Text(
                            text = stringResource(R.string.chat_no_chat_requests),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = stringResource(R.string.chat_you_re_all_caught_up),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                    }
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(
                        uiState.requests,
                        key = { it.id },
                    ) { convo ->
                        val requester = convo.primaryPartner(uiState.currentUserDid)
                        val displayName = requester?.effectiveDisplayName ?: "Unknown"
                        val handle = requester?.handle ?: ""
                        val preview = convo.lastMessage?.text.orEmpty()

                        RequestItemRow(
                            avatarUrl = requester?.avatarUrl,
                            displayName = displayName,
                            handle = handle,
                            previewText = preview,
                            unread = convo.unreadCount > 0,
                            onClick = { onConvoClick(convo.id) },
                            onAccept = { viewModel.accept(convo.id) },
                            onReject = { viewModel.reject(convo.id) },
                            onBlock = {
                                if (requester != null) {
                                    viewModel.rejectAndBlock(convo.id, requester.did)
                                } else {
                                    viewModel.reject(convo.id)
                                }
                            },
                            onReport =
                                if (requester != null) {
                                    { reportingTarget = convo.id to requester.did }
                                } else {
                                    null
                                },
                        )
                    }
                }
            }
        }
    }

    reportingTarget?.let { (convoId, requesterDid) ->
        ReportMessageDialog(
            title = "Report Account",
            onDismiss = { reportingTarget = null },
            onSubmit = { reasonType, details ->
                reportingTarget = null
                viewModel.report(convoId, requesterDid, reasonType, details)
            },
        )
    }
}

@Composable
private fun RequestItemRow(
    avatarUrl: String?,
    displayName: String,
    handle: String,
    previewText: String,
    unread: Boolean,
    onClick: () -> Unit,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onBlock: () -> Unit,
    onReport: (() -> Unit)?,
) {
    var showRejectMenu by remember { mutableStateOf(false) }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AvatarImage(
                avatarUrl = avatarUrl,
                displayName = displayName,
                size = 48.dp,
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (handle.isNotBlank()) {
                    Text(
                        text = "@$handle",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (previewText.isNotBlank()) {
                    Text(
                        text = previewText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (unread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onAccept,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.chat_accept))
            }

            Box(modifier = Modifier.weight(1f)) {
                OutlinedButton(
                    onClick = { showRejectMenu = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.chat_reject))
                }

                DropdownMenu(
                    expanded = showRejectMenu,
                    onDismissRequest = { showRejectMenu = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.chat_delete_for_me)) },
                        onClick = {
                            showRejectMenu = false
                            onReject()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.chat_block_account), color = MaterialTheme.colorScheme.error) },
                        onClick = {
                            showRejectMenu = false
                            onBlock()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.chat_report)) },
                        enabled = onReport != null,
                        onClick = {
                            showRejectMenu = false
                            onReport?.invoke()
                        },
                    )
                }
            }
        }
    }
}
