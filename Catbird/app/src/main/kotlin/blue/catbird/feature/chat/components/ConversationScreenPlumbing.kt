package blue.catbird.feature.chat.components

import android.view.View
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.os.bundleOf
import androidx.hilt.lifecycle.viewmodel.HiltViewModelFactory
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.SavedStateViewModelFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import blue.catbird.ui.delight.CatbirdFeedback
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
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
