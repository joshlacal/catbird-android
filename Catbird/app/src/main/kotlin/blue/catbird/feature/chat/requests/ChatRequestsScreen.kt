package blue.catbird.feature.chat.requests

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth
import androidx.compose.material3.adaptive.navigation.BackNavigationBehavior
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.feature.chat.bluesky.BskyConversationScreen
import blue.catbird.feature.chat.bluesky.ReportMessageDialog
import blue.catbird.ui.adaptive.CatbirdListDetailScaffold
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.components.CatbirdPullToRefreshBox
import blue.catbird.ui.components.CatbirdTopAppBar
import blue.catbird.ui.delight.BirdMood
import blue.catbird.ui.delight.BirdRole
import blue.catbird.ui.delight.CatbirdBirdCompanion
import blue.catbird.ui.insets.CatbirdWindowInsets
import kotlinx.coroutines.launch

internal sealed interface ChatRequestDialogState {
    val convoId: String
    val displayName: String
    val requesterDid: String?

    data class RejectSheet(
        override val convoId: String,
        override val displayName: String,
        override val requesterDid: String?,
    ) : ChatRequestDialogState

    data class BlockConfirm(
        override val convoId: String,
        override val displayName: String,
        override val requesterDid: String?,
    ) : ChatRequestDialogState
}

internal data class ChatRequestActionTarget(
    val convoId: String,
    val displayName: String,
    val requesterDid: String?,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun ChatRequestsScreen(
    onBack: () -> Unit,
    onConvoClick: (String) -> Unit = {},
    onNavigateToProfile: ((String) -> Unit)? = null,
    onNavigateToThread: ((String) -> Unit)? = null,
    onNavigateToFeed: ((String) -> Unit)? = null,
    onNavigateToList: ((String) -> Unit)? = null,
    onNavigateToStarterPack: ((String) -> Unit)? = null,
    viewModel: ChatRequestsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val adaptiveInfo = currentWindowAdaptiveInfo()
    val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(adaptiveInfo)
    val navigator = rememberListDetailPaneScaffoldNavigator<String>(scaffoldDirective = directive)
    val isSinglePane = navigator.scaffoldDirective.maxHorizontalPartitions == 1
    val selectedConvoId = navigator.currentDestination?.contentKey

    var dialogState by remember { mutableStateOf<ChatRequestDialogState?>(null) }
    var reportingTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

    val navigateBackOrExit: () -> Unit = {
        coroutineScope.launch {
            if (navigator.canNavigateBack(BackNavigationBehavior.PopUntilContentChange)) {
                navigator.navigateBack(BackNavigationBehavior.PopUntilContentChange)
            } else if (isSinglePane) {
                onBack()
            }
        }
    }

    LaunchedEffect(uiState.currentUserDid) {
        dialogState = null
        reportingTarget = null
        if (navigator.canNavigateBack(BackNavigationBehavior.PopUntilContentChange)) {
            navigator.navigateBack(BackNavigationBehavior.PopUntilContentChange)
        }
    }

    LaunchedEffect(uiState.isLoading, uiState.requests, selectedConvoId) {
        val activeMissing =
            !uiState.isLoading &&
                selectedConvoId != null &&
                uiState.requests.none { it.id == selectedConvoId }
        if (activeMissing && navigator.canNavigateBack(BackNavigationBehavior.PopUntilContentChange)) {
            navigator.navigateBack(BackNavigationBehavior.PopUntilContentChange)
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    CatbirdListDetailScaffold(
        navigator = navigator,
        defaultBackBehavior = BackNavigationBehavior.PopUntilContentChange,
        listPane = {
            AnimatedPane(modifier = Modifier.fillMaxSize()) {
                ChatRequestsListPane(
                    uiState = uiState,
                    selectedConvoId = if (!isSinglePane) selectedConvoId else null,
                    snackbarHostState = snackbarHostState,
                    onBack = onBack,
                    onRefresh = { viewModel.refresh() },
                    onMarkAllRead = { viewModel.markAllRead() },
                    onRequestClick = { convoId ->
                        coroutineScope.launch {
                            navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, convoId)
                        }
                    },
                    onAvatarClick = onNavigateToProfile,
                    onAccept = { convoId -> viewModel.accept(convoId) },
                    onRejectClick = { target ->
                        dialogState =
                            ChatRequestDialogState.RejectSheet(
                                convoId = target.convoId,
                                displayName = target.displayName,
                                requesterDid = target.requesterDid,
                            )
                    },
                )
            }
        },
        detailPane = { showDetailBackButton ->
            AnimatedPane(modifier = Modifier.fillMaxSize()) {
                ChatRequestsDetailPane(
                    selectedConvoId = selectedConvoId,
                    showDetailBackButton = showDetailBackButton,
                    onBack = navigateBackOrExit,
                    onNavigateToProfile = onNavigateToProfile,
                    onNavigateToThread = onNavigateToThread,
                    onNavigateToFeed = onNavigateToFeed,
                    onNavigateToList = onNavigateToList,
                    onNavigateToStarterPack = onNavigateToStarterPack,
                )
            }
        },
    )

    ChatRequestsOverlays(
        dialogState = dialogState,
        reportingTarget = reportingTarget,
        onDismissDialog = { dialogState = null },
        onDeleteForMe = { convoId ->
            dialogState = null
            viewModel.reject(convoId)
        },
        onRequestBlockConfirm = { state ->
            dialogState =
                ChatRequestDialogState.BlockConfirm(
                    convoId = state.convoId,
                    displayName = state.displayName,
                    requesterDid = state.requesterDid,
                )
        },
        onConfirmBlock = { convoId, requesterDid ->
            dialogState = null
            if (requesterDid != null) {
                viewModel.rejectAndBlock(convoId, requesterDid)
            } else {
                viewModel.reject(convoId)
            }
        },
        onRequestReport = { convoId, requesterDid ->
            dialogState = null
            reportingTarget = convoId to requesterDid
        },
        onDismissReport = { reportingTarget = null },
        onSubmitReport = { convoId, requesterDid, reasonType, details ->
            reportingTarget = null
            viewModel.report(convoId, requesterDid, reasonType, details)
        },
    )
}

@Composable
private fun ChatRequestsDetailPane(
    selectedConvoId: String?,
    showDetailBackButton: Boolean,
    onBack: () -> Unit,
    onNavigateToProfile: ((String) -> Unit)?,
    onNavigateToThread: ((String) -> Unit)?,
    onNavigateToFeed: ((String) -> Unit)?,
    onNavigateToList: ((String) -> Unit)?,
    onNavigateToStarterPack: ((String) -> Unit)?,
) {
    if (selectedConvoId == null) {
        ChatRequestDetailPlaceholder()
    } else {
        BskyConversationScreen(
            convoId = selectedConvoId,
            showBackButton = showDetailBackButton,
            onBack = onBack,
            onNavigateToProfile = onNavigateToProfile,
            onNavigateToThread = onNavigateToThread,
            onNavigateToFeed = onNavigateToFeed,
            onNavigateToList = onNavigateToList,
            onNavigateToStarterPack = onNavigateToStarterPack,
        )
    }
}

@Composable
private fun ChatRequestsOverlays(
    dialogState: ChatRequestDialogState?,
    reportingTarget: Pair<String, String>?,
    onDismissDialog: () -> Unit,
    onDeleteForMe: (String) -> Unit,
    onRequestBlockConfirm: (ChatRequestDialogState.RejectSheet) -> Unit,
    onConfirmBlock: (String, String?) -> Unit,
    onRequestReport: (String, String) -> Unit,
    onDismissReport: () -> Unit,
    onSubmitReport: (String, String, String, String?) -> Unit,
) {
    when (dialogState) {
        is ChatRequestDialogState.RejectSheet -> {
            RejectRequestActionSheet(
                displayName = dialogState.displayName,
                canReport = dialogState.requesterDid != null,
                onDismiss = onDismissDialog,
                onDeleteForMe = { onDeleteForMe(dialogState.convoId) },
                onBlockAccount = { onRequestBlockConfirm(dialogState) },
                onReport = {
                    dialogState.requesterDid?.let { did ->
                        onRequestReport(dialogState.convoId, did)
                    }
                },
            )
        }
        is ChatRequestDialogState.BlockConfirm -> {
            BlockRequesterConfirmationDialog(
                displayName = dialogState.displayName,
                onDismiss = onDismissDialog,
                onConfirm = { onConfirmBlock(dialogState.convoId, dialogState.requesterDid) },
            )
        }
        null -> Unit
    }

    reportingTarget?.let { (convoId, requesterDid) ->
        ReportMessageDialog(
            title = "Report Account",
            onDismiss = onDismissReport,
            onSubmit = { reasonType, details ->
                onSubmitReport(convoId, requesterDid, reasonType, details)
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatRequestsListPane(
    uiState: ChatRequestsUiState,
    selectedConvoId: String?,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onMarkAllRead: () -> Unit,
    onRequestClick: (String) -> Unit,
    onAvatarClick: ((String) -> Unit)?,
    onAccept: (String) -> Unit,
    onRejectClick: (ChatRequestActionTarget) -> Unit,
) {
    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            CatbirdTopAppBar(
                title = stringResource(R.string.chat_chat_requests),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                actions = {
                    if (uiState.hasUnread) {
                        TextButton(onClick = onMarkAllRead) {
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
            onRefresh = onRefresh,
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
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .testTag("chat_requests_empty_state"),
                    contentAlignment = Alignment.Center,
                ) {
                    CatbirdEmptyState(
                        title = stringResource(R.string.chat_no_chat_requests),
                        message = stringResource(R.string.chat_you_re_all_caught_up),
                        companionSlot = {
                            CatbirdBirdCompanion(
                                size = 64.dp,
                                role = BirdRole.COMPANION,
                                mood = BirdMood.NEUTRAL,
                            )
                        },
                    )
                }
            } else {
                LazyColumn(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .testTag("chat_requests_list"),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        items = uiState.requests,
                        key = { it.id },
                    ) { convo ->
                        val requester = convo.primaryPartner(uiState.currentUserDid)
                        val displayName = requester?.effectiveDisplayName ?: "Unknown"
                        val handle = requester?.handle ?: ""
                        val preview = convo.lastMessage?.text.orEmpty()
                        val timestamp = convo.lastMessageAt?.time?.let { formatRequestTimestamp(it) }

                        RequestItemRow(
                            convoId = convo.id,
                            avatarUrl = requester?.avatarUrl,
                            displayName = displayName,
                            handle = handle,
                            previewText = preview,
                            timestamp = timestamp,
                            unread = convo.unreadCount > 0,
                            isSelected = selectedConvoId == convo.id,
                            onClick = { onRequestClick(convo.id) },
                            onAvatarClick =
                                if (requester != null && onAvatarClick != null) {
                                    { onAvatarClick(requester.did) }
                                } else {
                                    null
                                },
                            onAccept = { onAccept(convo.id) },
                            onRejectClick = {
                                onRejectClick(
                                    ChatRequestActionTarget(
                                        convoId = convo.id,
                                        displayName = displayName,
                                        requesterDid = requester?.did,
                                    ),
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}
