package blue.catbird.feature.composer

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Gif
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.MAX_GALLERY_IMAGES
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.services.posting.FacetDetector
import blue.catbird.theme.LocalCatbirdSemanticColors
import kotlinx.coroutines.flow.StateFlow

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
    onOpenCamera: (() -> Unit)? = null,
    onOpenBluemoji: (() -> Unit)? = null,
    charCountFlow: StateFlow<Int>? = null,
) {
    val isCompact = isLandscape
    val languageTitle = stringResource(R.string.post_language_title)
    val untagged = stringResource(R.string.post_language_none)
    val langLabel = threadState.languages.joinToString(" · ") { it.uppercase() }.ifEmpty { untagged }
    val isLimited = threadState.threadgate.any { it !is ThreadgateSetting.Everybody } || threadState.quotesDisabled

    if (isCompact) {
        // Landscape / Compact Height: Single-row horizontal scrollable strip in tonal surface
        Row(
            modifier =
                modifier
                    .fillMaxWidth()
                    .background(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                    ).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val hasMedia = activePost.hasMedia || activePost.cardOnlyLink
                val canAddPhotos =
                    !isPosting &&
                        !activePost.cardOnlyLink &&
                        activePost.bluemojiSticker == null &&
                        activePost.video == null &&
                        activePost.gif == null &&
                        activePost.images.size < MAX_GALLERY_IMAGES
                IconButton(
                    onClick = onOpenPhotos,
                    enabled = canAddPhotos,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        Icons.Default.Image,
                        contentDescription = "Add image",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }

                onOpenCamera?.let { openCamera ->
                    CameraButton(onClick = openCamera, enabled = canAddPhotos, compact = true)
                }

                IconButton(
                    onClick = onOpenVideo,
                    enabled = !hasMedia,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        Icons.Default.Videocam,
                        contentDescription = "Add video",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }

                IconButton(
                    onClick = onOpenGif,
                    enabled = !hasMedia,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        Icons.Default.Gif,
                        contentDescription = "Add GIF",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }

                onOpenBluemoji?.let { BluemojiButton(it, enabled = !isPosting) }

                if (activePost.hasMediaOrLink) {
                    IconButton(
                        onClick = onOpenLabels,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = "Content warnings",
                            tint =
                                if (activePost.labels.isNotEmpty()) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                IconButton(
                    onClick = onOpenLanguages,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        Icons.Default.Language,
                        contentDescription = "$languageTitle, $langLabel",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }

                IconButton(
                    onClick = onOpenInteractionSettings,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        if (isLimited) Icons.Default.Lock else Icons.Default.Public,
                        contentDescription = "Interaction settings",
                        tint = if (isLimited) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }

                VerticalDivider(modifier = Modifier.height(20.dp).padding(horizontal = 4.dp))

                suggestedLanguage?.let { suggestion ->
                    val langName =
                        java.util
                            .Locale(suggestion.languageCode)
                            .displayLanguage
                            .ifBlank { suggestion.languageCode }
                    AssistChip(
                        onClick = { onAcceptLanguage(suggestion.languageCode) },
                        label = { Text(stringResource(R.string.composer_write_in, langName), style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                    IconButton(
                        onClick = onDismissLanguage,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Dismiss")
                    }
                    VerticalDivider(modifier = Modifier.height(20.dp).padding(horizontal = 4.dp))
                }

                CharacterProgressBadgeHost(
                    charCountFlow = charCountFlow,
                    fallbackText = activePost.text,
                    compact = true,
                )

                if (!activePost.isEmpty) {
                    FilledTonalButton(
                        onClick = onAddPost,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add post", modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text(
                            stringResource(R.string.common_add),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            if (onPublish != null) {
                Button(
                    onClick = onPublish,
                    enabled = canPost && !isPosting,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(postButtonText, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    } else {
        // Portrait: Expressive Tonal Docked Toolbar
        Column(modifier = modifier.fillMaxWidth()) {
            suggestedLanguage?.let { suggestion ->
                LanguagePrompt(suggestion.languageCode, onAcceptLanguage, onDismissLanguage)
            }
            ComposerPostSettings(
                languages = threadState.languages,
                languageLabel = langLabel,
                limited = isLimited,
                onInteraction = onOpenInteractionSettings,
                onLanguages = onOpenLanguages,
            )

            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                        ),
            ) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val hasMedia = activePost.hasMedia || activePost.cardOnlyLink
                        val canAddPhotos =
                            !isPosting &&
                                !activePost.cardOnlyLink &&
                                activePost.bluemojiSticker == null &&
                                activePost.video == null &&
                                activePost.gif == null &&
                                activePost.images.size < MAX_GALLERY_IMAGES
                        IconButton(
                            onClick = onOpenPhotos,
                            modifier = Modifier.size(48.dp),
                            enabled = canAddPhotos,
                        ) {
                            Icon(
                                Icons.Default.Image,
                                contentDescription = "Add image",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }

                        onOpenCamera?.let { openCamera ->
                            CameraButton(onClick = openCamera, enabled = canAddPhotos, compact = false)
                        }

                        IconButton(
                            onClick = onOpenVideo,
                            modifier = Modifier.size(48.dp),
                            enabled = !hasMedia,
                        ) {
                            Icon(
                                Icons.Default.Videocam,
                                contentDescription = "Add video",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }

                        IconButton(
                            onClick = onOpenGif,
                            modifier = Modifier.size(48.dp),
                            enabled = !hasMedia,
                        ) {
                            Icon(
                                Icons.Default.Gif,
                                contentDescription = "Add GIF",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }

                        onOpenBluemoji?.let { BluemojiButton(it, enabled = !isPosting) }

                        if (activePost.hasMediaOrLink) {
                            IconButton(onClick = onOpenLabels, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    Icons.Default.Warning,
                                    contentDescription = "Content warnings",
                                    tint =
                                        if (activePost.labels.isNotEmpty()) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(end = 4.dp),
                    ) {
                        CharacterProgressBadgeHost(
                            charCountFlow = charCountFlow,
                            fallbackText = activePost.text,
                        )

                        val canAddPost = !activePost.isEmpty
                        if (canAddPost) {
                            FilledTonalButton(
                                onClick = onAddPost,
                                modifier = Modifier.heightIn(min = 48.dp),
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Add post", modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.common_add), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CharacterProgressBadgeHost(
    charCountFlow: StateFlow<Int>?,
    fallbackText: String,
    compact: Boolean = false,
) {
    val charCount =
        if (charCountFlow != null) {
            charCountFlow.collectAsStateWithLifecycle().value
        } else {
            FacetDetector.shortenedGraphemeLength(fallbackText)
        }
    CharacterProgressBadge(charCount = charCount, remaining = 300 - charCount, compact = compact)
}

@Composable
private fun CharacterProgressBadge(
    charCount: Int,
    remaining: Int,
    compact: Boolean = false,
) {
    val semanticColors = LocalCatbirdSemanticColors.current
    val progress = (charCount.toFloat() / 300f).coerceIn(0f, 1f)
    val ringColor =
        when {
            remaining < 0 -> MaterialTheme.colorScheme.error
            remaining <= 20 -> semanticColors.warning
            else -> MaterialTheme.colorScheme.primary
        }
    val textColor =
        when {
            remaining < 0 -> MaterialTheme.colorScheme.error
            remaining <= 20 -> semanticColors.warning
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
        modifier = Modifier.padding(horizontal = if (compact) 2.dp else 4.dp),
    ) {
        Text(
            text = "$remaining",
            style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
        )
        if (!compact) {
            Box(
                modifier = Modifier.size(22.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    progress = { 1f },
                    modifier = Modifier.size(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    strokeWidth = 2.5.dp,
                )
                CircularProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.size(22.dp),
                    color = ringColor,
                    strokeWidth = 2.5.dp,
                    strokeCap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
private fun CameraButton(
    onClick: () -> Unit,
    enabled: Boolean,
    compact: Boolean,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Icon(
            Icons.Default.PhotoCamera,
            contentDescription = stringResource(R.string.composer_take_photo),
            tint = MaterialTheme.colorScheme.primary,
            modifier = if (compact) Modifier.size(20.dp) else Modifier,
        )
    }
}

@Composable
private fun BluemojiButton(
    onClick: () -> Unit,
    enabled: Boolean,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Icon(
            Icons.Default.EmojiEmotions,
            contentDescription = "Add Bluemoji",
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun LanguagePrompt(
    code: String,
    onAccept: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val language =
        java.util.Locale
            .forLanguageTag(code)
            .displayLanguage
            .ifBlank { code }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalButton(
            onClick = { onAccept(code) },
            modifier = Modifier.weight(1f, fill = false).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text(stringResource(R.string.post_language_use, language))
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.post_language_dismiss))
        }
    }
}

@Composable
private fun ComposerPostSettings(
    languages: List<String>,
    languageLabel: String,
    limited: Boolean,
    onInteraction: () -> Unit,
    onLanguages: () -> Unit,
) {
    val interaction = stringResource(if (limited) R.string.post_reply_restricted else R.string.post_reply_everyone)
    val shortInteraction = stringResource(if (limited) R.string.post_reply_restricted_short else R.string.post_reply_everyone_short)
    val languageNames =
        languages
            .joinToString {
                java.util.Locale
                    .forLanguageTag(it)
                    .displayName
                    .ifBlank { it }
            }.ifEmpty { languageLabel }
    val labelStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
    val measure = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)) {
        // Reserve both icons, their padding and the gutter before choosing the visible labels.
        val available = constraints.maxWidth - with(LocalDensity.current) { (2 * (24 + 15 + 6) + 8).dp.roundToPx() }

        fun width(text: String) = measure.measure(text, style = labelStyle, softWrap = false).size.width
        val fullLanguageWidth = width(languageLabel)
        val fullInteraction = width(interaction) + fullLanguageWidth <= available
        val shortLanguage =
            when {
                languages.isEmpty() -> stringResource(R.string.post_language_none_short)
                languages.size > 1 -> stringResource(R.string.post_language_more, languages.first().uppercase(), languages.size - 1)
                else -> languageLabel
            }
        val displayedLanguage =
            if (fullInteraction ||
                width(shortInteraction) + fullLanguageWidth <= available
            ) {
                languageLabel
            } else {
                shortLanguage
            }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PostSetting(
                label = if (fullInteraction) interaction else shortInteraction,
                title = stringResource(R.string.post_interaction_title),
                state = interaction,
                icon = if (limited) Icons.Default.Lock else Icons.AutoMirrored.Filled.Reply,
                highlighted = limited,
                onClick = onInteraction,
            )
            PostSetting(
                label = displayedLanguage,
                title = stringResource(R.string.post_language_title),
                state = languageNames,
                icon = Icons.Default.Language,
                onClick = onLanguages,
            )
        }
    }
}

@Composable
private fun PostSetting(
    label: String,
    title: String,
    state: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (highlighted) colors.primaryContainer else colors.surfaceContainerLow,
        contentColor = if (highlighted) colors.onPrimaryContainer else colors.onSurfaceVariant,
        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { stateDescription = state },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = title, modifier = Modifier.size(15.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}
