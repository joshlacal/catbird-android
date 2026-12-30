package blue.catbird.feature.circles.ui

import android.graphics.Bitmap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.feature.circles.data.CircleAvailability
import blue.catbird.feature.circles.data.CircleImage
import blue.catbird.feature.circles.data.CircleInfo
import blue.catbird.feature.circles.data.CirclePendingAttachment
import blue.catbird.feature.circles.data.CirclePostItem
import blue.catbird.feature.circles.data.CircleReportReason
import blue.catbird.feature.circles.media.CirclePhotos
import blue.catbird.theme.CatbirdCornerShapes
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdTopAppBar
import blue.catbird.util.InAppBrowser

private data class PendingReportTarget(
    val item: CirclePostItem?,
    val authorDid: String,
    val authorHandle: String,
    val memberOnly: Boolean,
)

@Composable
internal fun CirclesScreen(
    onBack: () -> Unit,
    onBackToHome: () -> Unit = onBack,
    onOpenCircle: ((String) -> Unit)? = null,
    onOpenThread: ((String) -> Unit)? = null,
    onOpenEncryptedSetup: (() -> Unit)? = null,
    model: CirclesViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by model.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.pendingAuthUrl) {
        val url = state.pendingAuthUrl ?: return@LaunchedEffect
        model.clearTransientState(clearAuthUrl = true)
        InAppBrowser.openUrl(context, url, useInApp = true)
    }

    LaunchedEffect(state.statusMessage, state.actionError) {
        val msg = state.actionError ?: state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        model.clearTransientState(clearMessages = true)
    }

    key(state.ownerDid) {
        CirclesContent(
            state = state,
            snackbarHostState = snackbarHostState,
            onBack = onBack,
            onBackToHome = onBackToHome,
            onOpenCircle = onOpenCircle,
            onOpenThread = onOpenThread,
            onOpenEncryptedSetup = onOpenEncryptedSetup,
            onRefresh = model::refresh,
            onNextPage = model::nextPage,
            loadImage = model::loadImage,
            onToggleLike = model::toggleLike,
            onEnableCircles = model::requestEnableCircles,
            onSearchCandidates = { q, excluded -> model.searchCandidates(q, excluded) },
            onSearchCandidatesWithEncryption = model::searchCandidates,
            onVerifyCandidate = model.verifyCandidate,
            onCreateCircle = { name, desc, members, expectedEncrypted ->
                model.createCircle(name, desc, members, expectedEncrypted) { createdSpace ->
                    onOpenCircle?.invoke(createdSpace)
                }
            },
            onManageMembers = model::loadMembersAndManage,
            onConfirmRoster = { approved -> model.loadMembersAndManage(confirmApprovedDids = approved) },
            onPublishPost = model::publishPost,
            onModerate = model::moderateCircleItem,
        )
    }
}

@Composable
internal fun CirclesContent(
    state: CirclesState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onBackToHome: () -> Unit = onBack,
    onOpenCircle: ((String) -> Unit)?,
    onOpenThread: ((String) -> Unit)?,
    onOpenEncryptedSetup: (() -> Unit)?,
    onRefresh: () -> Unit,
    onNextPage: () -> Unit,
    loadImage: suspend (CircleImage) -> Bitmap,
    onToggleLike: (String) -> Unit,
    onEnableCircles: () -> Unit,
    onSearchCandidates: (String, Set<String>) -> Unit,
    onCreateCircle: (String, String?, List<blue.catbird.feature.circles.data.CircleMemberProfile>, Boolean) -> Unit,
    onManageMembers: (List<blue.catbird.feature.circles.data.CircleMemberProfile>?, String?) -> Unit,
    onConfirmRoster: (List<String>) -> Unit,
    onPublishPost: (String, CirclePostItem?, List<CirclePendingAttachment>, () -> Unit) -> Unit,
    onModerate: (CirclePostItem?, String, CircleModerationAction) -> Unit,
    onSearchCandidatesWithEncryption: (String, Set<String>, Boolean) -> Unit = { q, excluded, _ -> onSearchCandidates(q, excluded) },
    onVerifyCandidate: (
        blue.catbird.feature.circles.data.CircleMemberProfile,
        (blue.catbird.feature.circles.data.CircleMemberProfile) -> Unit,
    ) -> Unit = { candidate, onVerified -> onVerified(candidate) },
) {
    val listingCircles = onOpenCircle != null
    val inCircleFeed = !listingCircles && onOpenThread != null
    var showCreateSheet by remember { mutableStateOf(false) }
    var showManageSheet by remember { mutableStateOf(false) }
    var showComposerSheet by remember { mutableStateOf(false) }
    var replyTarget by remember { mutableStateOf<CirclePostItem?>(null) }
    var blockConfirmTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var reportTarget by remember { mutableStateOf<PendingReportTarget?>(null) }

    val screenTitle = CirclesScreenChrome.resolveScreenTitle(listingCircles, inCircleFeed, state.activeCircle?.name)

    Scaffold(
        topBar = {
            CirclesScreenChrome.TopBar(
                title = screenTitle,
                showManageButton = !listingCircles && state.availability == CircleAvailability.Available,
                refreshEnabled = !state.loading && !state.writing,
                onBack = onBack,
                onOpenManage = {
                    onManageMembers(null, null)
                    showManageSheet = true
                },
                onRefresh = onRefresh,
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        floatingActionButton = {
            CirclesScreenChrome.PrimaryFab(
                visible = state.availability == CircleAvailability.Available,
                listingCircles = listingCircles,
                inCircleFeed = inCircleFeed,
                onClick = {
                    if (listingCircles) {
                        showCreateSheet = true
                    } else {
                        replyTarget = if (inCircleFeed) null else state.posts.firstOrNull()
                        showComposerSheet = true
                    }
                },
            )
        },
    ) { padding ->
        CirclesScreenChrome.MainLazyList(
            state = state,
            padding = padding,
            listingCircles = listingCircles,
            onOpenCircle = onOpenCircle,
            onOpenThread = onOpenThread,
            loadImage = loadImage,
            onToggleLike = onToggleLike,
            onEnableCircles = onEnableCircles,
            onBackToHome = onBackToHome,
            onRefresh = onRefresh,
            onNextPage = onNextPage,
            onReply = { item ->
                replyTarget = item
                showComposerSheet = true
            },
            onModerate = onModerate,
            onConfirmBlock = { did, handle -> blockConfirmTarget = did to handle },
            onRequestReport = { target -> reportTarget = target },
        )
    }

    CirclesScreenChrome.ModalSheets(
        state = state,
        showCreateSheet = showCreateSheet,
        showManageSheet = showManageSheet,
        showComposerSheet = showComposerSheet,
        replyTarget = replyTarget,
        onDismissCreate = { showCreateSheet = false },
        onDismissManage = { showManageSheet = false },
        onDismissComposer = { showComposerSheet = false },
        onSearchCandidates = onSearchCandidatesWithEncryption,
        onVerifyCandidate = onVerifyCandidate,
        onOpenEncryptedSetup = onOpenEncryptedSetup,
        onCreateCircle = { name, desc, members, expectedEncrypted ->
            showCreateSheet = false
            onCreateCircle(name, desc, members, expectedEncrypted)
        },
        onManageMembers = onManageMembers,
        onConfirmRoster = onConfirmRoster,
        onPublishPost = { text, attachments ->
            onPublishPost(text, replyTarget, attachments) {
                showComposerSheet = false
            }
        },
    )

    CirclesScreenChrome.ModerationDialogs(
        busy = state.writing,
        blockConfirmTarget = blockConfirmTarget,
        reportTarget = reportTarget,
        onDismissBlock = { blockConfirmTarget = null },
        onConfirmBlock = { did ->
            blockConfirmTarget = null
            onModerate(null, did, CircleModerationAction.Block)
        },
        onDismissReport = { reportTarget = null },
        onConfirmReport = { target, reason ->
            reportTarget = null
            onModerate(target.item, target.authorDid, CircleModerationAction.Report(reason, target.memberOnly))
        },
    )
}

private object CirclesScreenChrome {
    @Composable
    fun resolveScreenTitle(
        listingCircles: Boolean,
        inCircleFeed: Boolean,
        activeName: String?,
    ): String =
        when {
            listingCircles -> stringResource(R.string.circle_list_title)
            inCircleFeed -> activeName ?: stringResource(R.string.circle_feed_title)
            else -> stringResource(R.string.circle_thread_title)
        }

    @Composable
    fun MainLazyList(
        state: CirclesState,
        padding: PaddingValues,
        listingCircles: Boolean,
        onOpenCircle: ((String) -> Unit)?,
        onOpenThread: ((String) -> Unit)?,
        loadImage: suspend (CircleImage) -> Bitmap,
        onToggleLike: (String) -> Unit,
        onEnableCircles: () -> Unit,
        onBackToHome: () -> Unit,
        onRefresh: () -> Unit,
        onNextPage: () -> Unit,
        onReply: (CirclePostItem) -> Unit,
        onModerate: (CirclePostItem?, String, CircleModerationAction) -> Unit,
        onConfirmBlock: (String, String) -> Unit,
        onRequestReport: (PendingReportTarget) -> Unit,
    ) {
        val needsAuthCard =
            state.availability in
                setOf(
                    CircleAvailability.AccessRequired,
                    CircleAvailability.SessionExpired,
                    CircleAvailability.Removed,
                )
        val needsUnavailableCard =
            state.availability in
                setOf(
                    CircleAvailability.Unsupported,
                    CircleAvailability.Disabled,
                )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
            contentPadding = PaddingValues(bottom = 88.dp),
        ) {
            if (needsAuthCard) {
                item {
                    EnableCirclesConsentCard(
                        availability = requireNotNull(state.availability),
                        busy = state.writing,
                        onEnable = onEnableCircles,
                        onRetry = onRefresh,
                    )
                }
            } else if (needsUnavailableCard) {
                item {
                    CirclesUnavailableCard(
                        availability = requireNotNull(state.availability),
                        busy = state.loading || state.writing,
                        onBackToHome = onBackToHome,
                        onRetry = onRefresh,
                    )
                }
            }
            items(state.circles, key = { it.space }) { circle ->
                CircleSummaryCard(circle = circle, onClick = { onOpenCircle?.invoke(circle.space) })
            }
            items(state.posts, key = { it.uri }) { item ->
                CirclePostRow(
                    item = item,
                    viewerDid = state.ownerDid,
                    likeStatus = state.likes[item.uri],
                    loading = state.loading,
                    onOpenThread = onOpenThread,
                    loadImage = loadImage,
                    onToggleLike = onToggleLike,
                    onReply = { onReply(item) },
                    onDeleteOwn = {
                        onModerate(
                            item,
                            item.post
                                ?.author
                                ?.did
                                .orEmpty(),
                            CircleModerationAction.DeleteOwnPost,
                        )
                    },
                    onMute = { did -> onModerate(item, did, CircleModerationAction.Mute) },
                    onBlock = { did -> onConfirmBlock(did, item.post?.author?.handle ?: did) },
                    onReportPost = { did ->
                        onRequestReport(PendingReportTarget(item, did, item.post?.author?.handle ?: did, memberOnly = false))
                    },
                    onReportMember = { did ->
                        onRequestReport(PendingReportTarget(item, did, item.post?.author?.handle ?: did, memberOnly = true))
                    },
                )
                HorizontalDivider()
            }
            if (!needsAuthCard && !needsUnavailableCard) {
                item { CircleListFooter(state, listingCircles, onRefresh, onNextPage) }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun TopBar(
        title: String,
        showManageButton: Boolean,
        refreshEnabled: Boolean,
        onBack: () -> Unit,
        onOpenManage: () -> Unit,
        onRefresh: () -> Unit,
    ) {
        CatbirdTopAppBar(
            title = title,
            navigationIcon = {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.circle_back))
                }
            },
            actions = {
                if (showManageButton) {
                    IconButton(
                        onClick = onOpenManage,
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag("circle_manage_button"),
                    ) {
                        Icon(Icons.Default.Group, stringResource(R.string.circle_manage_members))
                    }
                }
                IconButton(
                    onClick = onRefresh,
                    enabled = refreshEnabled,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(Icons.Default.Refresh, stringResource(R.string.circle_refresh))
                }
            },
        )
    }

    @Composable
    fun PrimaryFab(
        visible: Boolean,
        listingCircles: Boolean,
        inCircleFeed: Boolean,
        onClick: () -> Unit,
    ) {
        if (!visible) return
        val labelRes =
            when {
                listingCircles -> R.string.circle_new_button
                inCircleFeed -> R.string.circle_compose_button
                else -> R.string.circle_reply_button
            }
        ExtendedFloatingActionButton(
            onClick = onClick,
            shape = CatbirdCornerShapes.xl,
            modifier = Modifier.heightIn(min = 56.dp).testTag("circles_primary_fab"),
            icon = {
                Icon(
                    imageVector = if (listingCircles) Icons.Default.Add else Icons.Default.Edit,
                    contentDescription = null,
                )
            },
            text = { Text(stringResource(labelRes)) },
        )
    }

    @Composable
    fun ModalSheets(
        state: CirclesState,
        showCreateSheet: Boolean,
        showManageSheet: Boolean,
        showComposerSheet: Boolean,
        replyTarget: CirclePostItem?,
        onDismissCreate: () -> Unit,
        onDismissManage: () -> Unit,
        onDismissComposer: () -> Unit,
        onSearchCandidates: (String, Set<String>, Boolean) -> Unit,
        onVerifyCandidate: (
            blue.catbird.feature.circles.data.CircleMemberProfile,
            (blue.catbird.feature.circles.data.CircleMemberProfile) -> Unit,
        ) -> Unit,
        onOpenEncryptedSetup: (() -> Unit)?,
        onCreateCircle: (String, String?, List<blue.catbird.feature.circles.data.CircleMemberProfile>, Boolean) -> Unit,
        onManageMembers: (List<blue.catbird.feature.circles.data.CircleMemberProfile>?, String?) -> Unit,
        onConfirmRoster: (List<String>) -> Unit,
        onPublishPost: (String, List<CirclePendingAttachment>) -> Unit,
    ) {
        if (showCreateSheet) {
            CreateCircleSheet(
                state = state,
                onDismiss = onDismissCreate,
                onSearchCandidates = { q, requireEncrypted -> onSearchCandidates(q, emptySet(), requireEncrypted) },
                onVerifyCandidate = onVerifyCandidate,
                onOpenEncryptedSetup = onOpenEncryptedSetup,
                onCreate = onCreateCircle,
            )
        }
        if (showManageSheet) {
            CircleManagementSheet(
                circle = state.activeCircle,
                state = state,
                onDismiss = onDismissManage,
                onSearchCandidates = onSearchCandidates,
                onVerifyCandidate = onVerifyCandidate,
                onInviteMembers = { invited -> onManageMembers(invited, null) },
                onRemoveMember = { did -> onManageMembers(null, did) },
                onConfirmRoster = onConfirmRoster,
            )
        }
        if (showComposerSheet) {
            CirclePostComposerSheet(
                circle = state.activeCircle,
                replyTarget = replyTarget,
                supportsImages = state.supportsImages,
                busy = state.writing,
                onDismiss = onDismissComposer,
                onPublishWithAttachments = onPublishPost,
            )
        }
    }

    @Composable
    fun ModerationDialogs(
        busy: Boolean,
        blockConfirmTarget: Pair<String, String>?,
        reportTarget: PendingReportTarget?,
        onDismissBlock: () -> Unit,
        onConfirmBlock: (String) -> Unit,
        onDismissReport: () -> Unit,
        onConfirmReport: (PendingReportTarget, CircleReportReason) -> Unit,
    ) {
        blockConfirmTarget?.let { (did, handle) ->
            AlertDialog(
                onDismissRequest = onDismissBlock,
                title = { Text(stringResource(R.string.misc_block_2, handle)) },
                text = { Text(stringResource(R.string.misc_their_posts_will_be_hidden_and)) },
                confirmButton = {
                    TextButton(
                        onClick = { onConfirmBlock(did) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.lists_block), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismissBlock, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.common_cancel))
                    }
                },
            )
        }
        reportTarget?.let { pending ->
            CircleReportDialog(
                targetHandle = pending.authorHandle,
                reportMemberOnly = pending.memberOnly,
                busy = busy,
                onDismiss = onDismissReport,
                onSubmit = { reason -> onConfirmReport(pending, reason) },
            )
        }
    }
}

@Composable
private fun CircleSummaryCard(
    circle: CircleInfo,
    onClick: () -> Unit,
) {
    val semantic = LocalCatbirdSemanticColors.current
    Card(
        onClick = onClick,
        shape = CatbirdCornerShapes.xl,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).heightIn(min = 64.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = if (circle.encrypted) Icons.Default.Lock else Icons.Default.Group,
                contentDescription = null,
                tint = if (circle.encrypted) semantic.encryptionShield else MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(circle.name, style = MaterialTheme.typography.titleMedium)
                val subtitle =
                    buildString {
                        append(stringResource(if (circle.encrypted) R.string.circle_encrypted else R.string.circle_members_only))
                        if (circle.memberCount > 0) append(" · ${circle.memberCount} member(s)")
                    }
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun circleListFooterStatus(
    state: CirclesState,
    listingCircles: Boolean,
): Int? =
    when {
        state.failed -> R.string.circle_failed
        !state.loading && state.circles.isEmpty() && state.posts.isEmpty() ->
            if (listingCircles) R.string.circle_list_empty else R.string.circle_feed_empty
        else -> null
    }

@Composable
private fun CircleListFooter(
    state: CirclesState,
    listingCircles: Boolean,
    onRefresh: () -> Unit,
    onNextPage: () -> Unit,
) {
    val status = circleListFooterStatus(state, listingCircles)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.loading) LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
        if (status != null) Text(stringResource(status), Modifier.padding(vertical = 12.dp))
        if (!state.loading && (state.failed || state.nextCursor != null)) {
            Button(
                enabled = !state.writing,
                shape = CatbirdCornerShapes.pill,
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = if (state.nextCursor == null) onRefresh else onNextPage,
            ) {
                Text(stringResource(if (state.failed) R.string.circle_retry else R.string.circle_load_more))
            }
        }
    }
}

@Composable
private fun CirclePostRow(
    item: CirclePostItem,
    viewerDid: String?,
    likeStatus: CircleLikeStatus?,
    loading: Boolean,
    onOpenThread: ((String) -> Unit)?,
    loadImage: suspend (CircleImage) -> Bitmap,
    onToggleLike: (String) -> Unit,
    onReply: () -> Unit,
    onDeleteOwn: () -> Unit,
    onMute: (String) -> Unit,
    onBlock: (String) -> Unit,
    onReportPost: (String) -> Unit,
    onReportMember: (String) -> Unit,
) {
    val post = item.post
    val openLabel = stringResource(R.string.circle_open_thread)
    val action =
        if (post != null && onOpenThread != null) {
            Modifier.clickable(role = Role.Button, onClickLabel = openLabel) { onOpenThread(item.uri) }
        } else {
            Modifier
        }
    Column(
        Modifier
            .fillMaxWidth()
            .then(action)
            .heightIn(min = 56.dp)
            .padding(start = 16.dp + 12.dp * item.depth.coerceIn(0, 3), end = 8.dp, top = 12.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (post == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    Icons.Default.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    item.unavailableReason ?: stringResource(R.string.circle_post_unavailable),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AvatarImage(avatarUrl = post.author.avatarUrl, displayName = post.author.displayName ?: post.author.handle, size = 36.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        post.author.displayName?.takeIf { it.isNotBlank() } ?: post.author.handle,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "@${post.author.handle}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                CirclePostOverflowMenu(
                    item = item,
                    viewerDid = viewerDid,
                    onDeleteOwnPost = onDeleteOwn,
                    onMuteAuthor = onMute,
                    onBlockAuthor = onBlock,
                    onReportPost = onReportPost,
                    onReportMember = onReportMember,
                )
            }
            Text(post.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(end = 8.dp))
            if (item.images.isNotEmpty()) CirclePhotos(item.images, loadImage)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (item.canLike) CircleLikeAction(item, likeStatus, loading, onToggleLike)
                TextButton(
                    onClick = onReply,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.circle_reply_button))
                }
            }
        }
    }
}
