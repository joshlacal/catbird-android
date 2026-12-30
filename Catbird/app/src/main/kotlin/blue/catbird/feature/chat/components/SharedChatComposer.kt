package blue.catbird.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.ui.components.MentionSuggestion
import blue.catbird.ui.components.MentionSuggestionsState
import blue.catbird.ui.components.MentionSuggestionsStrip
import blue.catbird.ui.components.applyMentionReplacement
import blue.catbird.ui.components.handleMentionKeyEvent
import kotlinx.coroutines.flow.StateFlow

/** Shared conversation composer shell owning draft [TextFieldValue] and mention popup state. */
@Composable
internal fun SharedChatComposer(
    conversationKey: String,
    initialDraft: () -> String,
    mentionStateFlow: StateFlow<MentionSuggestionsState>,
    onValueChange: (TextFieldValue) -> Unit,
    onMentionSelected: (MentionSuggestion, TextFieldValue) -> Unit,
    onDismissMentions: () -> Unit,
    onSend: (String) -> Unit,
    mentionTestTagPrefix: String,
    showLocalBadge: Boolean,
    showMentionLoading: Boolean,
    isInputDisabled: Boolean = false,
    draftRestored: String? = null,
    onDraftRestoredConsumed: () -> Unit = {},
    inputBar: @Composable (
        value: TextFieldValue,
        onValueChange: (TextFieldValue) -> Unit,
        onPreviewKeyEvent: (KeyEvent) -> Boolean,
        onBlur: () -> Unit,
        onSend: () -> Unit,
    ) -> Unit,
) {
    val mentionState by mentionStateFlow.collectAsStateWithLifecycle()
    var inputValue by rememberSaveable(conversationKey, stateSaver = TextFieldValue.Saver) {
        val draft = initialDraft()
        mutableStateOf(TextFieldValue(text = draft, selection = TextRange(draft.length)))
    }
    var selectedSuggestionIndex by remember(mentionState.suggestions) { mutableIntStateOf(0) }

    LaunchedEffect(draftRestored) {
        if (draftRestored != null) {
            val restored = initialDraft()
            inputValue = TextFieldValue(text = restored, selection = TextRange(restored.length))
            onDraftRestoredConsumed()
        }
    }
    LaunchedEffect(isInputDisabled) {
        if (isInputDisabled) onDismissMentions()
    }

    fun acceptSuggestion(suggestion: MentionSuggestion) {
        val token = mentionState.token ?: return
        val updated = applyMentionReplacement(inputValue, token, suggestion.handle)
        inputValue = updated
        onMentionSelected(suggestion, updated)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        if (!isInputDisabled && mentionState.isVisible) {
            MentionSuggestionsStrip(
                suggestions = mentionState.suggestions,
                isLoading = showMentionLoading && mentionState.isLoading,
                selectedIndex = selectedSuggestionIndex,
                showLocalBadge = showLocalBadge,
                onSelectMention = ::acceptSuggestion,
                testTagPrefix = mentionTestTagPrefix,
            )
        }

        inputBar(
            inputValue,
            { next ->
                inputValue = next
                onValueChange(next)
            },
            { event ->
                !isInputDisabled &&
                    handleMentionKeyEvent(
                        keyEvent = event,
                        mentionState = mentionState,
                        selectedIndex = selectedSuggestionIndex,
                        onSelectedIndexChange = { selectedSuggestionIndex = it },
                        onAccept = ::acceptSuggestion,
                        onDismiss = onDismissMentions,
                    )
            },
            onDismissMentions,
            {
                onSend(inputValue.text)
                inputValue = TextFieldValue("")
            },
        )
    }
}

/** Shared pill-shaped chat input bar with keyboard preview, blur dismissal, and circular send button. */
@Composable
internal fun SharedMessageInputBar(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onPreviewKeyEvent: (KeyEvent) -> Boolean = { false },
    onBlur: () -> Unit = {},
    onSend: () -> Unit,
    sendEnabled: Boolean,
    sendButtonTestTag: String,
    placeholder: @Composable () -> Unit,
    enabled: Boolean = true,
    containerShape: Shape = RectangleShape,
    contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
    focusedBorderColor: Color = Color.Transparent,
    disabledSendContentColor: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
    leadingContent: (@Composable () -> Unit)? = null,
    supportingContent: (@Composable ColumnScope.() -> Unit)? = null,
    trailingReplacement: (@Composable () -> Unit)? = null,
) {
    var hadFocus by remember { mutableStateOf(false) }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = containerShape)
                .padding(contentPadding),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leadingContent?.invoke()

        Column(modifier = Modifier.weight(1f)) {
            OutlinedTextField(
                value = if (enabled) value else TextFieldValue(""),
                onValueChange = onValueChange,
                placeholder = placeholder,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .onPreviewKeyEvent(onPreviewKeyEvent)
                        .onFocusChanged { focusState ->
                            if (hadFocus && !focusState.isFocused) onBlur()
                            hadFocus = focusState.isFocused
                        },
                shape = RoundedCornerShape(24.dp),
                colors =
                    OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f),
                        focusedBorderColor = focusedBorderColor,
                        unfocusedBorderColor = Color.Transparent,
                        disabledBorderColor = Color.Transparent,
                    ),
                singleLine = false,
                maxLines = 4,
                enabled = enabled,
            )
            supportingContent?.invoke(this)
        }

        if (trailingReplacement != null) {
            trailingReplacement()
        } else {
            FilledIconButton(
                onClick = onSend,
                enabled = sendEnabled,
                modifier = Modifier.size(48.dp).testTag(sendButtonTestTag),
                shape = CircleShape,
                colors =
                    IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        disabledContentColor = disabledSendContentColor,
                    ),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
            }
        }
    }
}

/** Applies horizontal `safeDrawing` insets and bottom `navigationBarsPadding` for chat bottom bars. */
@Composable
internal fun Modifier.conversationBottomBarInsets(): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).navigationBarsPadding()
