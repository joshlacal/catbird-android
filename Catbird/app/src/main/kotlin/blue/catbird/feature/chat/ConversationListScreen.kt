package blue.catbird.feature.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.domain.model.UnifiedConversation
import blue.catbird.theme.CatbirdCornerShapes
import blue.catbird.theme.CatbirdGradients
import blue.catbird.theme.LocalAccentColor
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.theme.TitleMediumEmphasized
import blue.catbird.theme.accentTextColor
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.insets.CatbirdWindowInsets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationListScreen(
    onConversationClick: (String) -> Unit,
    onNewConversation: () -> Unit,
    onBlueskyConversationClick: (String) -> Unit = {},
    onRequestsClick: () -> Unit = {},
    onNavigateToProfile: ((String) -> Unit)? = null,
    onOpenChatSettings: () -> Unit = {},
    onOpenLabyrinthSettings: () -> Unit = {},
    onOpenDeviceManagement: () -> Unit = onOpenLabyrinthSettings,
    selectedConversation: SelectedConversation? = null,
    viewModel: ConversationListViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    viewModel.onResume()
                } else if (event == Lifecycle.Event.ON_PAUSE) {
                    viewModel.onPause()
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onPause()
        }
    }

    var mlsActionTarget by remember { mutableStateOf<UnifiedConversation.Mls?>(null) }
    var bskyActionTarget by remember { mutableStateOf<UnifiedConversation.Bluesky?>(null) }
    var muteTarget by remember { mutableStateOf<UnifiedConversation.Mls?>(null) }
    var leaveMlsTarget by remember { mutableStateOf<UnifiedConversation.Mls?>(null) }
    var leaveBskyTarget by remember { mutableStateOf<UnifiedConversation.Bluesky?>(null) }
    var blockBskyTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    ConversationInboxContent(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onNewConversation = onNewConversation,
        onRequestsClick = onRequestsClick,
        onRefresh = viewModel::refresh,
        onOpen = { conversation ->
            when (conversation) {
                is UnifiedConversation.Mls -> onConversationClick(conversation.id)
                is UnifiedConversation.Bluesky -> onBlueskyConversationClick(conversation.id)
            }
        },
        onLongPress = { conversation ->
            when (conversation) {
                is UnifiedConversation.Mls -> mlsActionTarget = conversation
                is UnifiedConversation.Bluesky -> {
                    bskyActionTarget = conversation
                    viewModel.resolveOtherMemberDid(conversation)?.let { otherDid ->
                        viewModel.loadBlockStateForDid(otherDid)
                    }
                }
            }
        },
        onOpenChatSettings = onOpenChatSettings,
        onOpenLabyrinthSettings = onOpenLabyrinthSettings,
        onOpenDeviceManagement = onOpenDeviceManagement,
        onGrantSpacesPermissions = { viewModel.requestSpacesScopeUpgrade(context) },
        onDismissSpacesBanner = viewModel::dismissSpacesBanner,
        selectedConversation = selectedConversation,
    )

    // MLS action sheet
    mlsActionTarget?.let { target ->
        MlsConversationActionSheet(
            conversation = target,
            onDismiss = { mlsActionTarget = null },
            onMute = {
                mlsActionTarget = null
                muteTarget = target
            },
            onMarkRead = {
                viewModel.markAllRead(target.id)
                mlsActionTarget = null
            },
            onLeave = {
                mlsActionTarget = null
                leaveMlsTarget = target
            },
        )
    }

    // Bluesky action sheet
    bskyActionTarget?.let { target ->
        val otherDid = viewModel.resolveOtherMemberDid(target)
        val isBlocked = otherDid != null && uiState.blockedByMeUris.containsKey(otherDid)
        BlueskyConversationActionSheet(
            conversation = target,
            canBlock = otherDid != null,
            isBlocked = isBlocked,
            onDismiss = { bskyActionTarget = null },
            onMute = {
                viewModel.setBlueskyMuted(target.id, !target.isMuted)
                bskyActionTarget = null
            },
            onMarkRead = {
                viewModel.markBlueskyRead(target.id)
                bskyActionTarget = null
            },
            onGoToProfile =
                if (otherDid != null && onNavigateToProfile != null) {
                    {
                        bskyActionTarget = null
                        onNavigateToProfile(otherDid)
                    }
                } else {
                    null
                },
            onBlockToggle = {
                bskyActionTarget = null
                if (otherDid != null) {
                    if (isBlocked) {
                        viewModel.unblockUser(otherDid)
                    } else {
                        blockBskyTarget = otherDid to target.title
                    }
                }
            },
            onLeave = {
                bskyActionTarget = null
                leaveBskyTarget = target
            },
        )
    }

    // Bluesky Block confirmation
    blockBskyTarget?.let { (did, title) ->
        AlertDialog(
            onDismissRequest = { blockBskyTarget = null },
            title = {
                Text(
                    if (title.isNotBlank()) {
                        stringResource(R.string.chat_block_user_confirm_title, title)
                    } else {
                        stringResource(R.string.feed_block_account)
                    },
                )
            },
            text = {
                Text(stringResource(R.string.chat_block_user_confirm_body))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.blockUser(did)
                        blockBskyTarget = null
                    },
                ) {
                    Text(
                        stringResource(R.string.lists_block),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { blockBskyTarget = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    // Mute duration picker (MLS)
    muteTarget?.let { target ->
        MuteDurationSheet(
            isCurrentlyMuted = target.isMuted,
            onDismiss = { muteTarget = null },
            onSelect = { mutedUntil ->
                viewModel.setMuted(target.id, mutedUntil)
                muteTarget = null
            },
        )
    }

    // MLS Leave confirmation
    leaveMlsTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { leaveMlsTarget = null },
            title = {
                Text(
                    if (target.isGroup) stringResource(R.string.chat_leave_group_2) else stringResource(R.string.chat_leave_conversation_2),
                )
            },
            text = {
                Text(stringResource(R.string.chat_you_ll_no_longer_receive_messages))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.leaveConversation(target.id)
                        leaveMlsTarget = null
                    },
                ) {
                    Text(
                        stringResource(R.string.chat_leave),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { leaveMlsTarget = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    // Bluesky Leave confirmation
    leaveBskyTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { leaveBskyTarget = null },
            title = {
                Text(stringResource(R.string.chat_leave_conversation_2))
            },
            text = {
                Text(stringResource(R.string.chat_your_messages_will_be_deleted_for))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.leaveBlueskyConvo(target.id)
                        leaveBskyTarget = null
                    },
                ) {
                    Text(
                        stringResource(R.string.chat_leave),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { leaveBskyTarget = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationInboxContent(
    uiState: ConversationListUiState,
    onNewConversation: () -> Unit,
    onRequestsClick: () -> Unit,
    onRefresh: () -> Unit,
    onOpen: (UnifiedConversation) -> Unit,
    onLongPress: (UnifiedConversation) -> Unit,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onOpenChatSettings: () -> Unit = {},
    onOpenLabyrinthSettings: () -> Unit = {},
    onOpenDeviceManagement: () -> Unit = onOpenLabyrinthSettings,
    onGrantSpacesPermissions: (() -> Unit)? = null,
    onDismissSpacesBanner: () -> Unit = {},
    selectedConversation: SelectedConversation? = null,
) {
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val listState = rememberLazyListState()
    val isNewChatFabExpanded by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 48
        }
    }

    val hasInboxItems = uiState.conversations.isNotEmpty() || uiState.requestCount > 0
    val showEmpty = !hasInboxItems && !uiState.isLoading && uiState.error == null

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
                title = {
                    Text(
                        text = stringResource(R.string.nav_chats),
                        style = expressiveTopAppBarTitleStyle(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    IconButton(onClick = onOpenChatSettings) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = "Chat settings",
                        )
                    }
                },
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            if (!showEmpty) {
                val accent = LocalAccentColor.current
                val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
                ExtendedFloatingActionButton(
                    onClick = onNewConversation,
                    expanded = isNewChatFabExpanded,
                    modifier =
                        Modifier
                            .border(
                                width = 1.dp,
                                brush = CatbirdGradients.brandGradient(accent),
                                shape = CatbirdCornerShapes.pill,
                            ).semantics { contentDescription = "New chat" },
                    shape = CatbirdCornerShapes.pill,
                    containerColor = CatbirdGradients.composeFabContainerColor(accentColor = accent, darkTheme = isDark),
                    contentColor = CatbirdGradients.composeFabContentColor(accentColor = accent, darkTheme = isDark),
                    icon = {
                        Icon(Icons.Default.Edit, contentDescription = null)
                    },
                    text = { Text(stringResource(R.string.chat_new_chat), modifier = Modifier.clearAndSetSemantics {}) },
                )
            }
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            onRefresh = onRefresh,
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
        ) {
            val currentError = uiState.error
            if (currentError != null && !hasInboxItems) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ConversationListErrorView(
                        error = currentError,
                        onRetry = onRefresh,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag("conversation_error"),
                    )
                }
            } else if (showEmpty) {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (uiState.ownDeviceSecurityAlerts.isNotEmpty() || !uiState.witnessAnomaly.isNullOrBlank()) {
                        blue.catbird.mls.OwnDeviceSecurityBanner(
                            alerts = uiState.ownDeviceSecurityAlerts,
                            witnessAnomaly = uiState.witnessAnomaly,
                            onReviewAndRevoke = onOpenDeviceManagement,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    if (uiState.isCurrentDevicePendingApproval) {
                        CurrentDevicePendingApprovalGateBanner(
                            onOpenDevices = onOpenDeviceManagement,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }
                    if (uiState.mlsEnabled && !uiState.spacesStatus.eligible && !uiState.isSpacesBannerDismissed) {
                        blue.catbird.mls.SpacesRequiredBanner(
                            status = uiState.spacesStatus,
                            mlsEnabled = uiState.mlsEnabled,
                            isDismissed = uiState.isSpacesBannerDismissed,
                            onDismiss = onDismissSpacesBanner,
                            onOpenLabyrinthSettings = onOpenLabyrinthSettings,
                            onGrantPermissions = onGrantSpacesPermissions,
                        )
                    }
                    Box(
                        modifier =
                            Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                    ) {
                        EmptyInbox(onNewConversation)
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 6.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .testTag("conversation_list"),
                ) {
                    if (uiState.ownDeviceSecurityAlerts.isNotEmpty() || !uiState.witnessAnomaly.isNullOrBlank()) {
                        item(key = "own_device_security_banner") {
                            blue.catbird.mls.OwnDeviceSecurityBanner(
                                alerts = uiState.ownDeviceSecurityAlerts,
                                witnessAnomaly = uiState.witnessAnomaly,
                                onReviewAndRevoke = onOpenDeviceManagement,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                        }
                    }
                    if (uiState.isCurrentDevicePendingApproval) {
                        item(key = "current_device_pending_approval_gate") {
                            CurrentDevicePendingApprovalGateBanner(
                                onOpenDevices = onOpenDeviceManagement,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                        }
                    }
                    if (uiState.mlsEnabled && !uiState.spacesStatus.eligible && !uiState.isSpacesBannerDismissed) {
                        item(key = "spaces_required_banner") {
                            blue.catbird.mls.SpacesRequiredBanner(
                                status = uiState.spacesStatus,
                                mlsEnabled = uiState.mlsEnabled,
                                isDismissed = uiState.isSpacesBannerDismissed,
                                onDismiss = onDismissSpacesBanner,
                                onOpenLabyrinthSettings = onOpenLabyrinthSettings,
                                onGrantPermissions = onGrantSpacesPermissions,
                            )
                        }
                    }
                    val inlineError = uiState.error
                    if (inlineError != null) {
                        item(key = "conversation_list_error") {
                            ConversationListErrorView(
                                error = inlineError,
                                onRetry = onRefresh,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp)
                                        .testTag("conversation_error"),
                            )
                        }
                    }
                    // Requests Banner
                    if (uiState.requestCount > 0) {
                        item(key = "requests_banner") {
                            RequestsBanner(
                                requestCount = uiState.requestCount,
                                avatars = uiState.requestAvatars,
                                onClick = onRequestsClick,
                            )
                        }
                    }

                    items(
                        uiState.conversations,
                        key = { it.id },
                        contentType = { "conversation" },
                    ) { convo ->
                        val isSelected =
                            when (selectedConversation) {
                                is SelectedConversation.Mls ->
                                    convo is UnifiedConversation.Mls && convo.id == selectedConversation.conversationId
                                is SelectedConversation.Bluesky ->
                                    convo is UnifiedConversation.Bluesky && convo.id == selectedConversation.convoId
                                null -> false
                            }
                        ConversationRow(
                            conversation = convo,
                            isSelected = isSelected,
                            onClick = { onOpen(convo) },
                            onLongClick = { onLongPress(convo) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CurrentDevicePendingApprovalGateBanner(
    onOpenDevices: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier =
            modifier
                .fillMaxWidth()
                .testTag("chat_list_pending_approval_gate"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.chat_approve_this_device_to_unlock_encrypted),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text =
                    stringResource(R.string.chat_this_device_is_waiting_for_approval),
                style = MaterialTheme.typography.bodySmall,
            )
            Button(
                onClick = onOpenDevices,
                shape = CircleShape,
                modifier =
                    Modifier
                        .heightIn(min = 48.dp)
                        .testTag("chat_list_unlock_device_button"),
            ) {
                Text(stringResource(R.string.chat_unlock_this_device))
            }
        }
    }
}

@Composable
private fun EmptyInbox(onNewConversation: () -> Unit) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(width = 116.dp, height = 88.dp)) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(72.dp, 54.dp)
                    .rotate(9f)
                    .background(
                        MaterialTheme.colorScheme.tertiaryContainer,
                        RoundedCornerShape(24.dp, 24.dp, 4.dp, 24.dp),
                    ),
            )
            Row(
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .size(80.dp, 62.dp)
                        .rotate(-7f)
                        .background(
                            MaterialTheme.colorScheme.primary,
                            RoundedCornerShape(24.dp, 24.dp, 24.dp, 4.dp),
                        ),
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(3) { Spacer(Modifier.size(7.dp).background(MaterialTheme.colorScheme.onPrimary, CircleShape)) }
            }
        }
        Text(
            text = stringResource(R.string.chat_no_conversations_yet),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Button(onClick = onNewConversation) {
            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.chat_new_chat))
        }
    }
}

@Composable
private fun RequestsBanner(
    requestCount: Int,
    avatars: List<String?>,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 36.dp, bottomEnd = 8.dp, bottomStart = 22.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(modifier = Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy((-12).dp)) {
                    if (avatars.isNotEmpty()) {
                        avatars.take(3).forEach { avatarUrl ->
                            AvatarImage(
                                avatarUrl = avatarUrl,
                                displayName = "Request",
                                size = 32.dp,
                                modifier =
                                    Modifier
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.surface),
                            )
                        }
                    } else {
                        Box(
                            modifier =
                                Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = requestCount.toString(),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }

                Text(
                    text = pluralStringResource(R.plurals.chat_requests_count, requestCount, requestCount),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }

            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(
    conversation: UnifiedConversation,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    isSelected: Boolean = false,
) {
    val hasUnread = conversation.unreadCount > 0
    val isMuted = conversation.isMuted

    val unreadText = if (hasUnread && !isMuted) "${conversation.unreadCount} unread, " else ""
    val mutedText = if (isMuted) "Muted, " else ""
    val encryptedText = if (conversation is UnifiedConversation.Mls) "Encrypted, " else ""
    val lastMsg = conversation.lastMessagePreview?.let { "Last message: $it" } ?: ""
    val timestamp = conversation.lastActivityAt.takeIf { it > 0 }?.let(::formatTimestamp)
    val timeText = timestamp?.let { ", $it" }.orEmpty()
    val rowDescription = "${conversation.title}, $encryptedText$mutedText$unreadText$lastMsg$timeText"
    val rowShape = if (isSelected) RoundedCornerShape(28.dp) else RoundedCornerShape(20.dp)
    val rowBackground =
        when {
            isSelected -> MaterialTheme.colorScheme.secondaryContainer
            hasUnread && !isMuted -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .clip(rowShape)
                .background(rowBackground, rowShape)
                .testTag("conversation_item")
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = rowDescription
                    if (isSelected) selected = true
                }.combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarImage(
            avatarUrl = conversation.avatarUrl,
            displayName = conversation.title,
            size = 48.dp,
        )

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (conversation is UnifiedConversation.Mls) {
                        Icon(
                            imageVector = Icons.Filled.VerifiedUser,
                            contentDescription = "Encrypted",
                            modifier = Modifier.size(16.dp),
                            tint = LocalCatbirdSemanticColors.current.encryptionShield,
                        )
                    }
                    Text(
                        text = conversation.title,
                        style =
                            if (isSelected || (hasUnread && !isMuted)) {
                                TitleMediumEmphasized
                            } else {
                                MaterialTheme.typography.titleMedium
                            },
                        color =
                            if (isSelected) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (isMuted) {
                        Icon(
                            Icons.Default.NotificationsOff,
                            contentDescription = "Muted",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                timestamp?.let { time ->
                    Text(
                        text = time,
                        style = MaterialTheme.typography.labelMedium,
                        color =
                            when {
                                isSelected -> MaterialTheme.colorScheme.onSecondaryContainer
                                isMuted -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                hasUnread -> accentTextColor()
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                    )
                }
            }

            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = conversation.lastMessagePreview ?: "",
                    style = MaterialTheme.typography.bodyMedium,
                    color =
                        if (isSelected) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (hasUnread && !isMuted) {
                    Spacer(Modifier.width(8.dp))
                    Badge(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Text(
                            text =
                                if (conversation.unreadCount > 99) {
                                    "99+"
                                } else {
                                    conversation.unreadCount.toString()
                                },
                        )
                    }
                }
            }
        }
    }
}

private fun formatTimestamp(epochMs: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - epochMs
    return when {
        diff < 60_000 -> "now"
        diff < 3_600_000 -> "${diff / 60_000}m"
        diff < 86_400_000 -> "${diff / 3_600_000}h"
        diff < 604_800_000 -> "${diff / 86_400_000}d"
        else -> {
            val date = java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault())
            date.format(java.util.Date(epochMs))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MlsConversationActionSheet(
    conversation: UnifiedConversation.Mls,
    onDismiss: () -> Unit,
    onMute: () -> Unit,
    onMarkRead: () -> Unit,
    onLeave: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isMuted = conversation.isMuted
    val hasUnread = conversation.unreadCount > 0

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp),
        ) {
            Text(
                text = conversation.title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            )

            ActionSheetRow(
                icon = if (isMuted) Icons.Default.Notifications else Icons.Default.NotificationsOff,
                label = if (isMuted) "Unmute" else "Mute",
                onClick = onMute,
            )

            if (hasUnread) {
                ActionSheetRow(
                    icon = Icons.Default.MarkEmailRead,
                    label = "Mark as read",
                    onClick = onMarkRead,
                )
            }

            ActionSheetRow(
                icon = Icons.AutoMirrored.Filled.ExitToApp,
                label = if (conversation.isGroup) "Leave group" else "Leave conversation",
                onClick = onLeave,
                destructive = true,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BlueskyConversationActionSheet(
    conversation: UnifiedConversation.Bluesky,
    canBlock: Boolean,
    isBlocked: Boolean,
    onDismiss: () -> Unit,
    onMute: () -> Unit,
    onMarkRead: () -> Unit,
    onGoToProfile: (() -> Unit)?,
    onBlockToggle: () -> Unit,
    onLeave: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isMuted = conversation.isMuted
    val hasUnread = conversation.unreadCount > 0

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp),
        ) {
            Text(
                text = conversation.title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            )

            ActionSheetRow(
                icon = if (isMuted) Icons.Default.Notifications else Icons.Default.NotificationsOff,
                label = if (isMuted) "Unmute" else "Mute",
                onClick = onMute,
            )

            if (hasUnread) {
                ActionSheetRow(
                    icon = Icons.Default.MarkEmailRead,
                    label = "Mark as read",
                    onClick = onMarkRead,
                )
            }

            onGoToProfile?.let { goToProfile ->
                ActionSheetRow(
                    icon = Icons.Default.Person,
                    label = "Go to profile",
                    onClick = goToProfile,
                )
            }

            if (canBlock) {
                ActionSheetRow(
                    icon = Icons.Default.Block,
                    label = if (isBlocked) "Unblock account" else "Block account",
                    onClick = onBlockToggle,
                    destructive = !isBlocked,
                )
            }

            ActionSheetRow(
                icon = Icons.AutoMirrored.Filled.ExitToApp,
                label = "Leave conversation",
                onClick = onLeave,
                destructive = true,
            )
        }
    }
}

@Composable
private fun ActionSheetRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    destructive: Boolean = false,
) {
    val tint =
        if (destructive) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurface
        }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = tint,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = tint,
        )
    }
}

@Composable
fun ConversationListErrorView(
    error: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier =
            modifier
                .semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(24.dp),
            )
            Text(
                text = error,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = onRetry,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    text = stringResource(R.string.common_retry),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}
