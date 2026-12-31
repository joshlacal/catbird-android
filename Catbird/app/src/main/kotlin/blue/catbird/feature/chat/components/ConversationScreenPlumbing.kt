package blue.catbird.feature.chat.components

import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.os.bundleOf
import androidx.hilt.lifecycle.viewmodel.HiltViewModelFactory
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.SavedStateViewModelFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import blue.catbird.R
import blue.catbird.feature.chat.calculateChatBubbleMaxWidth
import blue.catbird.security.BiometricPromptHelper
import blue.catbird.security.findFragmentActivity
import blue.catbird.security.rememberBiometricAuthManager
import blue.catbird.theme.topBarInlineTitleStyle
import blue.catbird.ui.delight.CatbirdFeedback
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback
import blue.catbird.ui.insets.CatbirdWindowInsets
import blue.catbird.ui.security.AppLockOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import blue.catbird.ui.insets.nestedScaffoldImePadding as applyNestedScaffoldImePadding

/**
 * Resolves a Hilt-backed conversation [ViewModel] scoped by [keyPrefix] + [conversationId]
 * with [args] passed via [DEFAULT_ARGS_KEY].
 *
 * When [conversationId] is blank, passes a `null` ViewModel key and omits [DEFAULT_ARGS_KEY]
 * to preserve default fallback scoping.
 */
@Composable
internal inline fun <reified VM : ViewModel> rememberConversationViewModel(
    keyPrefix: String,
    conversationId: String,
    vararg args: Pair<String, Any?>,
): VM {
    val owner = checkNotNull(LocalViewModelStoreOwner.current)
    val context = LocalContext.current
    val factory =
        remember(owner) {
            HiltViewModelFactory(
                context = context,
                delegateFactory =
                    (owner as? HasDefaultViewModelProviderFactory)?.defaultViewModelProviderFactory
                        ?: SavedStateViewModelFactory(),
            )
        }
    val defaultExtras =
        (owner as? HasDefaultViewModelProviderFactory)?.defaultViewModelCreationExtras ?: CreationExtras.Empty
    val extras =
        remember(conversationId, *args) {
            MutableCreationExtras(defaultExtras).apply {
                if (conversationId.isNotBlank()) {
                    set(DEFAULT_ARGS_KEY, bundleOf(*args))
                }
            }
        }
    return viewModel(
        viewModelStoreOwner = owner,
        key = if (conversationId.isNotBlank()) "$keyPrefix$conversationId" else null,
        factory = factory,
        extras = extras,
    )
}

/**
 * Seeds initially loaded messages without triggering sound/haptic feedback, then plays
 * [FeedbackMoment.MESSAGE_RECEIVED] whenever a newly arrived alertable message has a
 * timestamp at or after the latest seen timestamp.
 */
@Composable
internal fun <T> IncomingMessageFeedbackEffect(
    conversationId: String,
    messages: List<T>,
    isLoading: Boolean,
    messageId: (T) -> String,
    messageTimestampMs: (T) -> Long,
    isIncomingAlertable: (T) -> Boolean,
    feedback: CatbirdFeedback = rememberCatbirdFeedback(),
    view: View = LocalView.current,
) {
    val currentMessageId by rememberUpdatedState(messageId)
    val currentMessageTimestampMs by rememberUpdatedState(messageTimestampMs)
    val currentIsIncomingAlertable by rememberUpdatedState(isIncomingAlertable)
    val currentFeedback by rememberUpdatedState(feedback)
    val currentView by rememberUpdatedState(view)

    val seenMessageIds = remember(conversationId) { mutableSetOf<String>() }
    var messagesSeeded by remember(conversationId) { mutableStateOf(false) }
    var latestSeenTimestampMs by remember(conversationId) { mutableLongStateOf(0L) }

    LaunchedEffect(conversationId, messages, isLoading) {
        if (!messagesSeeded) {
            if (!isLoading) {
                messages.forEach { seenMessageIds.add(currentMessageId(it)) }
                latestSeenTimestampMs = messages.maxOfOrNull { currentMessageTimestampMs(it) } ?: 0L
                messagesSeeded = true
            }
        } else {
            val newlyArrived = messages.filter { currentMessageId(it) !in seenMessageIds }
            newlyArrived.forEach { seenMessageIds.add(currentMessageId(it)) }
            val hasNewIncoming =
                newlyArrived.any { msg ->
                    currentIsIncomingAlertable(msg) && currentMessageTimestampMs(msg) >= latestSeenTimestampMs
                }
            val newestTimestamp = messages.maxOfOrNull { currentMessageTimestampMs(it) } ?: latestSeenTimestampMs
            if (newestTimestamp > latestSeenTimestampMs) {
                latestSeenTimestampMs = newestTimestamp
            }
            if (hasNewIncoming) {
                currentFeedback.play(FeedbackMoment.MESSAGE_RECEIVED, view = currentView)
            }
        }
    }
}

/**
 * Wires `ON_RESUME`, `ON_PAUSE`, and composition disposal to conversation lifecycle and draft
 * persistence callbacks.
 *
 * [getDraft] is read lazily inside the lifecycle observer and `onDispose` via
 * [rememberUpdatedState] so typing never triggers screen-root recompositions.
 */
@Composable
internal fun ConversationLifecycleDraftEffect(
    onResume: () -> Unit,
    onBackground: (String) -> Unit,
    getDraft: () -> String,
) {
    val currentOnResume by rememberUpdatedState(onResume)
    val currentOnBackground by rememberUpdatedState(onBackground)
    val currentGetDraft by rememberUpdatedState(getDraft)
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    currentOnResume()
                } else if (event == Lifecycle.Event.ON_PAUSE) {
                    currentOnBackground(currentGetDraft())
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            currentOnBackground(currentGetDraft())
        }
    }
}

/**
 * Triggers [onLoadOlder] when a `reverseLayout = true` [LazyListState] scrolls within
 * [prefetchDistance] items of the oldest item (`total - prefetchDistance`).
 */
@Composable
internal fun ReverseListPaginationEffect(
    listState: LazyListState,
    onLoadOlder: () -> Unit,
    prefetchDistance: Int = 5,
) {
    val currentOnLoadOlder by rememberUpdatedState(onLoadOlder)

    LaunchedEffect(listState, prefetchDistance) {
        snapshotFlow {
            val total = listState.layoutInfo.totalItemsCount
            val lastIndex =
                listState.layoutInfo.visibleItemsInfo
                    .lastOrNull()
                    ?.index ?: 0
            total > 0 && lastIndex >= total - prefetchDistance
        }.distinctUntilChanged()
            .collect { isNearOldest ->
                if (isNearOldest) {
                    currentOnLoadOlder()
                }
            }
    }
}

/**
 * Tracks a transiently highlighted message (e.g. after tapping a quoted reply parent) and scrolls
 * the conversation list to it before auto-clearing after a delay.
 */
@Stable
internal class MessageHighlightState(
    initialHighlightedMessageId: String? = null,
) {
    var highlightedMessageId by mutableStateOf(initialHighlightedMessageId)
        internal set

    internal var highlightToken by mutableLongStateOf(0L)
        private set

    fun highlight(messageId: String) {
        if (messageId.isNotEmpty()) {
            highlightedMessageId = messageId
            highlightToken++
        }
    }

    fun clear() {
        highlightedMessageId = null
    }

    fun <T> highlightAndScrollTo(
        targetId: String?,
        messages: List<T>,
        messageId: (T) -> String,
        listState: LazyListState,
        coroutineScope: CoroutineScope,
    ) {
        val resolvedId = targetId?.takeIf { it.isNotEmpty() } ?: return
        val targetIndex = messages.indexOfFirst { messageId(it) == resolvedId }
        if (targetIndex >= 0) {
            highlightedMessageId = resolvedId
            highlightToken++
            coroutineScope.launch {
                listState.animateScrollToItem(targetIndex)
            }
        }
    }
}

/**
 * Remembers a [MessageHighlightState] and automatically clears [MessageHighlightState.highlightedMessageId]
 * after [clearDelayMs] milliseconds, restarting the timer whenever a new highlight is triggered.
 */
@Composable
internal fun rememberMessageHighlightState(clearDelayMs: Long = 1500L): MessageHighlightState {
    val state = remember { MessageHighlightState() }
    LaunchedEffect(state.highlightedMessageId, state.highlightToken, clearDelayMs) {
        if (state.highlightedMessageId != null) {
            delay(clearDelayMs)
            state.clear()
        }
    }
    return state
}

/**
 * Measures bottom space already reserved below a nested scaffold (e.g. an outer tab bar plus
 * system navigation bar) and unions it into consumed insets before applying `imePadding`, so the
 * IME only adds its actual overlap above the screen without double-subtracting `navigationBars`.
 */
@Composable
internal fun Modifier.nestedScaffoldImePadding(): Modifier = this.applyNestedScaffoldImePadding()

/** Guards a conversation behind biometric auth, rendering [AppLockOverlay] until unlocked. */
@Composable
internal fun ConversationBiometricLockGate(
    conversationId: String,
    isMls: Boolean,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val biometricAuthManager = rememberBiometricAuthManager()
    val isChatUnlocked by (biometricAuthManager?.isChatUnlocked ?: remember { MutableStateFlow(false) })
        .collectAsStateWithLifecycle()
    val isConversationLocked =
        !isChatUnlocked && biometricAuthManager?.isConversationLocked(conversationId, isMls = isMls) == true
    var isAuthenticatingUnlock by remember { mutableStateOf(false) }

    val triggerChatUnlock: () -> Unit = {
        val activity = context.findFragmentActivity()
        if (activity != null && !isAuthenticatingUnlock) {
            isAuthenticatingUnlock = true
            coroutineScope.launch {
                try {
                    val result =
                        BiometricPromptHelper.authenticate(
                            activity = activity,
                            title = "Unlock chat",
                            subtitle = "Confirm biometric or device credential",
                        )
                    if (result is BiometricPromptHelper.AuthResult.Success) {
                        biometricAuthManager?.unlockChat()
                    }
                } finally {
                    isAuthenticatingUnlock = false
                }
            }
        }
    }

    LaunchedEffect(isConversationLocked, conversationId) {
        if (isConversationLocked) triggerChatUnlock()
    }

    if (isConversationLocked) {
        AppLockOverlay(onUnlockClick = triggerChatUnlock)
    } else {
        content()
    }
}

/**
 * Shared conversation [TopAppBar] with back button, group subtitle, and styled overflow menu.
 * [subtitle] replaces the member count, and [leadingActions] sit before the overflow button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationTopAppBar(
    conversationName: String,
    isGroup: Boolean,
    memberCount: Int,
    showBackButton: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    titleLeadingIcon: (@Composable () -> Unit)? = null,
    subtitle: (@Composable () -> Unit)? = null,
    leadingActions: (@Composable () -> Unit)? = null,
    overflowMenuContent: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit,
) {
    var showOverflow by rememberSaveable { mutableStateOf(false) }

    TopAppBar(
        modifier = modifier,
        windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
        title = {
            val titleColumn: @Composable () -> Unit = {
                Column(modifier = titleModifier) {
                    Text(
                        text = conversationName,
                        style = topBarInlineTitleStyle(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle != null) {
                        subtitle()
                    } else if (isGroup && memberCount > 0) {
                        Text(
                            text = stringResource(R.string.chat_members, memberCount),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (titleLeadingIcon != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    titleLeadingIcon()
                    titleColumn()
                }
            } else {
                titleColumn()
            }
        },
        navigationIcon = {
            if (showBackButton) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
        },
        actions = {
            leadingActions?.invoke()
            Box {
                IconButton(onClick = { showOverflow = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "More")
                }
                DropdownMenu(
                    expanded = showOverflow,
                    onDismissRequest = { showOverflow = false },
                    shape = RoundedCornerShape(18.dp),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    overflowMenuContent { showOverflow = false }
                }
            }
        },
    )
}

/** Shared mute/unmute overflow menu item for conversation top bars. */
@Composable
internal fun ConversationMuteMenuItem(
    isMuted: Boolean,
    onDismiss: () -> Unit,
    onToggleMute: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(stringResource(if (isMuted) R.string.lists_unmute else R.string.lists_mute)) },
        leadingIcon = {
            Icon(
                if (isMuted) Icons.Default.Notifications else Icons.Default.NotificationsOff,
                contentDescription = null,
            )
        },
        onClick = {
            onDismiss()
            onToggleMute()
        },
    )
}

/** Shared destructive leave group/conversation overflow menu item for conversation top bars. */
@Composable
internal fun ConversationLeaveMenuItem(
    isGroup: Boolean,
    onDismiss: () -> Unit,
    onLeaveClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Text(
                stringResource(if (isGroup) R.string.chat_leave_group else R.string.chat_leave_conversation),
                color = MaterialTheme.colorScheme.error,
            )
        },
        leadingIcon = {
            Icon(
                Icons.AutoMirrored.Filled.ExitToApp,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        onClick = {
            onDismiss()
            onLeaveClick()
        },
    )
}

/** Shared conversation body showing a loading spinner or a [BoxWithConstraints] with reversed messages. */
@Composable
internal fun <T> ConversationLoadingViewport(
    isLoading: Boolean,
    messages: List<T>,
    contentPadding: PaddingValues,
    content: @Composable BoxWithConstraintsScope.(reversedMessages: List<T>, maxBubbleWidth: Dp) -> Unit,
) {
    val viewportModifier = Modifier.fillMaxSize().padding(contentPadding).consumeWindowInsets(contentPadding)
    if (isLoading) {
        Box(modifier = viewportModifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    } else {
        BoxWithConstraints(modifier = viewportModifier) {
            val maxBubbleWidth = calculateChatBubbleMaxWidth(maxWidth)
            val reversedMessages = remember(messages) { messages.asReversed() }
            content(reversedMessages, maxBubbleWidth)
        }
    }
}
