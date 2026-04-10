package blue.catbird.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.theme.ReceivedBubbleShape
import blue.catbird.theme.SentBubble
import blue.catbird.theme.SentBubbleShape

private val SenderColors = listOf(
    0xFF6366F1, // Indigo
    0xFF14B8A6, // Teal
    0xFFF97316, // Orange
    0xFFEC4899, // Pink
    0xFF8B5CF6, // Violet
    0xFF06B6D4, // Cyan
    0xFFEAB308, // Yellow
    0xFFEF4444, // Red
).map { androidx.compose.ui.graphics.Color(it) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationDetailScreen(
    onBack: () -> Unit,
    onGroupDetailClick: (String) -> Unit = {},
    viewModel: ConversationDetailViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val listState = rememberLazyListState()
    var inputText by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column(
                            modifier = if (uiState.isGroup) {
                                Modifier.clickable {
                                    onGroupDetailClick(uiState.conversationId)
                                }
                            } else Modifier,
                        ) {
                            Text(
                                text = uiState.conversationName,
                                style = MaterialTheme.typography.titleLarge,
                            )
                            if (uiState.isGroup && uiState.memberCount > 0) {
                                Text(
                                    text = "${uiState.memberCount} members",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                )
                // E2E encryption badge
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    )
                    Text(
                        text = " End-to-end encrypted",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    )
                }
            }
        },
        bottomBar = {
            MessageInputBar(
                text = inputText,
                onTextChange = { inputText = it },
                onSend = {
                    viewModel.sendMessage(inputText)
                    inputText = ""
                },
                isSending = uiState.isSending,
            )
        },
        modifier = Modifier.imePadding(),
    ) { padding ->
        if (uiState.isLoading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            val maxBubbleWidth = (LocalConfiguration.current.screenWidthDp * 0.80f).dp
            val messages = uiState.messages.reversed()

            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 12.dp),
            ) {
                items(messages, key = { it.id }) { message ->
                    val index = messages.indexOf(message)
                    val prevMessage = messages.getOrNull(index + 1) // +1 because reversed
                    val nextMessage = messages.getOrNull(index - 1)

                    val isSameSenderAsPrev = prevMessage != null &&
                        prevMessage.senderDid == message.senderDid &&
                        !prevMessage.isSystem && !message.isSystem

                    val isSameSenderAsNext = nextMessage != null &&
                        nextMessage.senderDid == message.senderDid &&
                        !nextMessage.isSystem && !message.isSystem

                    // Show timestamp between message groups (when sender changes or >5min gap)
                    val showTimestamp = prevMessage == null ||
                        prevMessage.senderDid != message.senderDid ||
                        (message.timestamp - prevMessage.timestamp) > 300_000

                    if (showTimestamp && !message.isSystem) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = formatMessageTimestamp(message.timestamp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Spacer(Modifier.height(4.dp))
                    }

                    if (message.isSystem) {
                        SystemMessage(message)
                    } else {
                        MessageBubble(
                            message = message,
                            maxWidth = maxBubbleWidth,
                            isGroup = uiState.isGroup,
                            showSenderName = uiState.isGroup && !message.isOwn && !isSameSenderAsPrev,
                            tightSpacing = isSameSenderAsPrev,
                        )
                    }

                    Spacer(Modifier.height(if (isSameSenderAsNext && !message.isSystem) 2.dp else 6.dp))
                }
            }
        }

        uiState.error?.let { error ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.BottomCenter) {
                Text(
                    error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .padding(8.dp)
                        .background(
                            MaterialTheme.colorScheme.errorContainer,
                            RoundedCornerShape(8.dp),
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun SystemMessage(message: ChatMessageItem) {
    Text(
        text = message.text,
        style = MaterialTheme.typography.labelMedium.copy(fontStyle = FontStyle.Italic),
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

@Composable
private fun MessageBubble(
    message: ChatMessageItem,
    maxWidth: androidx.compose.ui.unit.Dp,
    isGroup: Boolean,
    showSenderName: Boolean,
    tightSpacing: Boolean,
) {
    val isOwn = message.isOwn
    val senderColor = remember(message.senderDid) {
        SenderColors[message.senderDid.hashCode().let { (it % SenderColors.size + SenderColors.size) % SenderColors.size }]
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isOwn) Alignment.End else Alignment.Start,
    ) {
        if (showSenderName) {
            Text(
                text = message.senderName ?: message.senderDid.takeLast(12),
                style = MaterialTheme.typography.labelMedium,
                color = senderColor,
                modifier = Modifier.padding(
                    start = if (!isOwn) 12.dp else 0.dp,
                    end = if (isOwn) 12.dp else 0.dp,
                    bottom = 2.dp,
                ),
            )
        }

        Box(
            modifier = Modifier
                .widthIn(max = maxWidth)
                .clip(if (isOwn) SentBubbleShape else ReceivedBubbleShape)
                .background(
                    if (isOwn) SentBubble
                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyLarge,
                color = if (isOwn) androidx.compose.ui.graphics.Color.White
                else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun MessageInputBar(
    text: String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    isSending: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(onClick = { /* TODO: attachment picker */ }) {
            Icon(
                Icons.Default.AttachFile,
                contentDescription = "Attach",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            placeholder = { Text("Message") },
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(24.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
            ),
            singleLine = false,
            maxLines = 4,
        )

        if (isSending) {
            Box(
                modifier = Modifier.size(48.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            }
        } else {
            FilledIconButton(
                onClick = onSend,
                enabled = text.isNotBlank(),
                modifier = Modifier.size(48.dp),
                shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    disabledContainerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                    disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                ),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
            }
        }
    }
}

private fun formatMessageTimestamp(epochMs: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - epochMs
    val sdf = when {
        diff < 86_400_000 -> java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
        diff < 604_800_000 -> java.text.SimpleDateFormat("EEE h:mm a", java.util.Locale.getDefault())
        else -> java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault())
    }
    return sdf.format(java.util.Date(epochMs))
}
