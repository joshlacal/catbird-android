package blue.catbird.feature.composer

import android.content.res.Configuration
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Gif
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.services.posting.FacetDetector

@Composable
fun ComposerFooter(
    activePost: ComposerPostDraft,
    threadState: ComposerThreadState,
    requireAltText: Boolean,
    suggestedLanguage: LanguageSuggester.Suggestion?,
    onAddPost: () -> Unit,
    onOpenPhotos: () -> Unit,
    onOpenVideo: () -> Unit,
    onOpenGif: () -> Unit,
    onOpenInteractionSettings: () -> Unit,
    onOpenLanguages: () -> Unit,
    onOpenLabels: () -> Unit,
    onAcceptLanguage: (String) -> Unit,
    onDismissLanguage: () -> Unit,
    modifier: Modifier = Modifier,
    isLandscape: Boolean = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE,
    isImeOpen: Boolean = WindowInsets.ime.getBottom(LocalDensity.current) > 0,
    onPublish: (() -> Unit)? = null,
    canPost: Boolean = false,
    isPosting: Boolean = false,
    postButtonText: String = "Post",
) {
    val isCompact = isLandscape || isImeOpen
    if (isCompact) {
        // Landscape / Compact Height: Single-row horizontal scrollable strip
        Column(modifier = modifier.fillMaxWidth()) {
            HorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // Media & Action Buttons
                val hasMedia = activePost.hasMedia
                IconButton(
                    onClick = onOpenPhotos,
                    enabled = activePost.video == null && activePost.gif == null && activePost.images.size < 10,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Icons.Default.Image, contentDescription = "Add image", modifier = Modifier.size(20.dp))
                }

                IconButton(
                    onClick = onOpenVideo,
                    enabled = activePost.images.isEmpty() && activePost.video == null && activePost.gif == null,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Icons.Default.Videocam, contentDescription = "Add video", modifier = Modifier.size(20.dp))
                }

                IconButton(
                    onClick = onOpenGif,
                    enabled = !hasMedia,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Icons.Default.Gif, contentDescription = "Add GIF", modifier = Modifier.size(20.dp))
                }

                if (activePost.hasMediaOrLink) {
                    IconButton(
                        onClick = onOpenLabels,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = "Content warnings",
                            tint = if (activePost.labels.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                IconButton(
                    onClick = onOpenLanguages,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Icons.Default.Language, contentDescription = "Languages", modifier = Modifier.size(20.dp))
                }

                IconButton(
                    onClick = onOpenInteractionSettings,
                    modifier = Modifier.size(36.dp),
                ) {
                    val isLimited = threadState.threadgate.any { it !is ThreadgateSetting.Everybody } || threadState.quotesDisabled
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = "Interaction settings",
                        tint = if (isLimited) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }

                VerticalDivider(modifier = Modifier.height(20.dp).padding(horizontal = 4.dp))

                // Inline compact language suggestion if present
                suggestedLanguage?.let { suggestion ->
                    val langName = java.util.Locale(suggestion.languageCode).displayLanguage.ifBlank { suggestion.languageCode }
                    AssistChip(
                        onClick = { onAcceptLanguage(suggestion.languageCode) },
                        label = { Text("Write in $langName?", style = MaterialTheme.typography.labelSmall) },
                        trailingIcon = {
                            IconButton(onClick = onDismissLanguage, modifier = Modifier.size(16.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Dismiss", modifier = Modifier.size(12.dp))
                            }
                        },
                    )
                    VerticalDivider(modifier = Modifier.height(20.dp).padding(horizontal = 4.dp))
                }

                // Character Count
                val charCount = FacetDetector.shortenedGraphemeLength(activePost.text)
                val remaining = 300 - charCount
                Text(
                    text = "$remaining",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (remaining < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )

                // Add Post to Thread Button
                if (!activePost.isEmpty) {
                    FilledTonalButton(
                        onClick = onAddPost,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add post", modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("Add", style = MaterialTheme.typography.labelSmall)
                    }
                }

                // Optional compact Post / Send action
                if (onPublish != null) {
                    Button(
                        onClick = onPublish,
                        enabled = canPost && !isPosting,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text(postButtonText, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    } else {
        // Portrait: Standard Full-Sized Action Layout
        Column(modifier = modifier.fillMaxWidth()) {
            suggestedLanguage?.let { suggestion ->
                val langName = java.util.Locale(suggestion.languageCode).displayLanguage.ifBlank { suggestion.languageCode }
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Are you writing in $langName?",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Row {
                            TextButton(onClick = { onAcceptLanguage(suggestion.languageCode) }) {
                                Text("Yes")
                            }
                            TextButton(onClick = onDismissLanguage) {
                                Text("Dismiss")
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val hasMedia = activePost.hasMedia
                    IconButton(
                        onClick = onOpenPhotos,
                        enabled = activePost.video == null && activePost.gif == null && activePost.images.size < 10,
                    ) {
                        Icon(Icons.Default.Image, contentDescription = "Add image")
                    }

                    IconButton(
                        onClick = onOpenVideo,
                        enabled = activePost.images.isEmpty() && activePost.video == null && activePost.gif == null,
                    ) {
                        Icon(Icons.Default.Videocam, contentDescription = "Add video")
                    }

                    IconButton(
                        onClick = onOpenGif,
                        enabled = !hasMedia,
                    ) {
                        Icon(Icons.Default.Gif, contentDescription = "Add GIF")
                    }

                    if (activePost.hasMediaOrLink) {
                        IconButton(onClick = onOpenLabels) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = "Content warnings",
                                tint = if (activePost.labels.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    IconButton(onClick = onOpenLanguages) {
                        Icon(Icons.Default.Language, contentDescription = "Languages")
                    }

                    IconButton(onClick = onOpenInteractionSettings) {
                        val isLimited = threadState.threadgate.any { it !is ThreadgateSetting.Everybody } || threadState.quotesDisabled
                        Icon(
                            Icons.Default.Lock,
                            contentDescription = "Interaction settings",
                            tint = if (isLimited) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val charCount = FacetDetector.shortenedGraphemeLength(activePost.text)
                    val remaining = 300 - charCount
                    Text(
                        text = "$remaining",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (remaining < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    val canAddPost = !activePost.isEmpty
                    if (canAddPost) {
                        FilledTonalButton(
                            onClick = onAddPost,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Add post", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Add")
                        }
                    }
                }
            }
        }
    }
}
