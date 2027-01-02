package blue.catbird.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.GifBox
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.feature.chat.ChatBubbleText
import blue.catbird.feature.chat.voice.VoiceMessageBubble
import blue.catbird.feature.chat.voice.VoicePlaybackState
import blue.catbird.mls.MLSAudioEmbedData
import blue.catbird.mls.MLSGifEmbedData
import blue.catbird.mls.MLSGroupInvitationEmbedData
import blue.catbird.mls.MLSLinkEmbedData
import blue.catbird.mls.MLSPostEmbedData
import blue.catbird.mls.MLSPostImageEmbedData
import blue.catbird.mls.ParsedMlsMessage
import blue.catbird.mls.unsupportedAttachmentLabel
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.LinkWarningDialog
import blue.catbird.ui.richtext.LocalRichTextLinkHandler
import blue.catbird.ui.richtext.RichLinkTarget
import blue.catbird.util.InAppBrowser
import blue.catbird.util.LinkWarningHelper
import coil3.compose.AsyncImage

private const val MAX_POST_THUMBNAILS = 4
private const val SHORT_DID_SUFFIX_LEN = 12
private const val MIN_GIF_ASPECT_RATIO = 0.75f
private const val MAX_GIF_ASPECT_RATIO = 2.0f
private const val DEFAULT_GIF_ASPECT_RATIO = 1.33f

/**
 * Renders structured cross-client MLS attachments (`post`, `link`, `gif`, `audio`,
 * `groupInvitation`, and graceful `UnsupportedAttachment` fallbacks) as accessible
 * Material 3 cards with `>= 48dp` interactive targets and Reduce Motion compliance.
 */
@Composable
internal fun MlsRichMessageContent(
    messageId: String,
    parsed: ParsedMlsMessage,
    bubbleTextColor: Color,
    isOwn: Boolean,
    voicePlaybackState: VoicePlaybackState = VoicePlaybackState(),
    onToggleVoicePlayback: (String, MLSAudioEmbedData) -> Unit = { _, _ -> },
    onSeekVoicePlayback: (String, MLSAudioEmbedData, Float) -> Unit = { _, _, _ -> },
    onPostClick: ((String) -> Unit)? = null,
    onAuthorClick: ((String) -> Unit)? = null,
    onConversationInviteClick: ((String) -> Unit)? = null,
    onExternalUrlClick: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val richLinkHandler = LocalRichTextLinkHandler.current
    var pendingWarningUrl by remember { mutableStateOf<String?>(null) }

    val handleHttpUrlTap: (String) -> Unit = { rawUrl ->
        val cleaned = rawUrl.trim()
        if (MlsRichEmbedFormatter.isSafeHttpUrl(cleaned)) {
            when {
                onExternalUrlClick != null -> onExternalUrlClick(cleaned)
                richLinkHandler != null ->
                    richLinkHandler.onLinkClick(RichLinkTarget.Url(url = cleaned, label = cleaned))
                LinkWarningHelper.linkRequiresWarning(cleaned, cleaned) ->
                    pendingWarningUrl = cleaned
                else -> InAppBrowser.openUrl(context, cleaned)
            }
        }
    }

    when (parsed) {
        is ParsedMlsMessage.AudioMessage ->
            MlsAudioAttachmentContent(
                messageId = messageId,
                embed = parsed.embed,
                caption = parsed.caption,
                bubbleTextColor = bubbleTextColor,
                isOwn = isOwn,
                voicePlaybackState = voicePlaybackState,
                onToggleVoicePlayback = onToggleVoicePlayback,
                onSeekVoicePlayback = onSeekVoicePlayback,
            )

        is ParsedMlsMessage.PostMessage ->
            MlsPostAttachmentCard(
                embed = parsed.embed,
                caption = parsed.caption,
                bubbleTextColor = bubbleTextColor,
                isOwn = isOwn,
                onPostClick = onPostClick,
                onAuthorClick = onAuthorClick,
            )

        is ParsedMlsMessage.LinkMessage ->
            MlsLinkAttachmentCard(
                embed = parsed.embed,
                caption = parsed.caption,
                bubbleTextColor = bubbleTextColor,
                isOwn = isOwn,
                onUrlClick = handleHttpUrlTap,
            )

        is ParsedMlsMessage.GifMessage ->
            MlsGifAttachmentCard(
                embed = parsed.embed,
                caption = parsed.caption,
                bubbleTextColor = bubbleTextColor,
                isOwn = isOwn,
                onUrlClick = handleHttpUrlTap,
            )

        is ParsedMlsMessage.GroupInvitationMessage ->
            MlsGroupInvitationAttachmentCard(
                embed = parsed.embed,
                caption = parsed.caption,
                bubbleTextColor = bubbleTextColor,
                isOwn = isOwn,
                onInviteClick = onConversationInviteClick,
            )

        is ParsedMlsMessage.UnsupportedAttachment ->
            MlsUnsupportedAttachmentCard(
                embedType = parsed.embedType,
                caption = parsed.caption,
                bubbleTextColor = bubbleTextColor,
                isOwn = isOwn,
            )

        is ParsedMlsMessage.PlainText,
        is ParsedMlsMessage.ImageMessage,
        -> Unit
    }

    pendingWarningUrl?.let { warnUrl ->
        LinkWarningDialog(
            targetUrl = warnUrl,
            onConfirm = {
                pendingWarningUrl = null
                InAppBrowser.openUrl(context, warnUrl)
            },
            onDismiss = { pendingWarningUrl = null },
        )
    }
}

@Composable
private fun MlsAudioAttachmentContent(
    messageId: String,
    embed: MLSAudioEmbedData,
    caption: String,
    bubbleTextColor: Color,
    isOwn: Boolean,
    voicePlaybackState: VoicePlaybackState,
    onToggleVoicePlayback: (String, MLSAudioEmbedData) -> Unit,
    onSeekVoicePlayback: (String, MLSAudioEmbedData, Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (caption.isNotBlank()) {
            ChatBubbleText(text = caption, ink = bubbleTextColor, isSentBubble = isOwn)
        }
        VoiceMessageBubble(
            embed = embed,
            playbackState = voicePlaybackState,
            isActiveMessage = voicePlaybackState.activeMessageId == messageId,
            isError = voicePlaybackState.errorMessageId == messageId,
            contentColor = bubbleTextColor,
            onTogglePlayPause = { onToggleVoicePlayback(messageId, embed) },
            onSeek = { progress -> onSeekVoicePlayback(messageId, embed, progress) },
        )
        val transcript = embed.transcript?.trim()?.takeIf { it.isNotEmpty() }
        if (transcript != null) {
            Text(
                text = transcript,
                style = MaterialTheme.typography.bodySmall,
                color = bubbleTextColor.copy(alpha = 0.9f),
                modifier = Modifier.testTag("mls_embed_audio_transcript"),
            )
        }
    }
}

@Composable
internal fun MlsPostAttachmentCard(
    embed: MLSPostEmbedData,
    caption: String,
    bubbleTextColor: Color,
    isOwn: Boolean,
    onPostClick: ((String) -> Unit)? = null,
    onAuthorClick: ((String) -> Unit)? = null,
) {
    val model = MlsRichEmbedFormatter.buildPostPresentation(embed, onPostClick, onAuthorClick)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (caption.isNotBlank()) {
            ChatBubbleText(text = caption, ink = bubbleTextColor, isSentBubble = isOwn)
        }
        MlsAttachmentSurface(
            testTag = "mls_embed_post_card",
            contentDesc = "Shared post by ${model.authorPrimary}: ${model.bodySummary}",
            onClick = model.onClick,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!embed.authorAvatar.isNullOrBlank()) {
                        AvatarImage(
                            avatarUrl = embed.authorAvatar,
                            displayName = model.authorPrimary,
                            size = 24.dp,
                        )
                    } else {
                        AttachmentLeadingBadge(icon = Icons.Default.Forum)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = model.authorPrimary,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (model.authorSecondary != null) {
                            Text(
                                text = model.authorSecondary,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (model.onClick != null) {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Text(
                    text = model.bodySummary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )

                if (model.showTapHint) {
                    Text(
                        text = "Tap to view post",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                if (embed.images.isNotEmpty()) {
                    MlsPostThumbnailStrip(images = embed.images)
                }

                if (model.metricsLine != null) {
                    Text(
                        text = model.metricsLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun MlsPostThumbnailStrip(images: List<MLSPostImageEmbedData>) {
    val visible = images.take(MAX_POST_THUMBNAILS)
    val tileHeight = if (visible.size == 1) 128.dp else 80.dp
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("mls_embed_post_media_strip"),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        visible.forEach { image ->
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .height(tileHeight)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            ) {
                AsyncImage(
                    model = image.thumb,
                    contentDescription = image.alt ?: "Post image attachment",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
internal fun MlsLinkAttachmentCard(
    embed: MLSLinkEmbedData,
    caption: String,
    bubbleTextColor: Color,
    isOwn: Boolean,
    onUrlClick: ((String) -> Unit)? = null,
) {
    val titleText = embed.title ?: embed.displayDomain
    val subtitleText = embed.description ?: embed.url
    val canTap = MlsRichEmbedFormatter.isSafeHttpUrl(embed.url) && onUrlClick != null

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (caption.isNotBlank()) {
            ChatBubbleText(text = caption, ink = bubbleTextColor, isSentBubble = isOwn)
        }
        MlsAttachmentSurface(
            testTag = "mls_embed_link_card",
            contentDesc = "Shared link: $titleText, ${embed.displayDomain}",
            onClick = if (canTap) ({ onUrlClick?.invoke(embed.url) }) else null,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!embed.thumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = embed.thumbnailUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(120.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AttachmentLeadingBadge(icon = Icons.Default.Link)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = embed.displayDomain,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = titleText,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = subtitleText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (canTap) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun MlsGifAttachmentCard(
    embed: MLSGifEmbedData,
    caption: String,
    bubbleTextColor: Color,
    isOwn: Boolean,
    onUrlClick: ((String) -> Unit)? = null,
) {
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
    val model = MlsRichEmbedFormatter.buildGifPresentation(embed, reduceMotion, onUrlClick)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (caption.isNotBlank()) {
            ChatBubbleText(text = caption, ink = bubbleTextColor, isSentBubble = isOwn)
        }
        MlsAttachmentSurface(
            testTag = "mls_embed_gif_card",
            contentDesc = "GIF: ${model.titleText}. ${model.helperText}",
            onClick = model.onClick,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!embed.thumbnailUrl.isNullOrBlank()) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(model.aspectRatio)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    ) {
                        AsyncImage(
                            model = embed.thumbnailUrl,
                            contentDescription = model.titleText,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier =
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(6.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.inverseSurface)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "GIF",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AttachmentLeadingBadge(icon = Icons.Default.GifBox)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = model.titleText,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = model.helperText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (model.onClick != null) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun MlsGroupInvitationAttachmentCard(
    embed: MLSGroupInvitationEmbedData,
    caption: String,
    bubbleTextColor: Color,
    isOwn: Boolean,
    onInviteClick: ((String) -> Unit)? = null,
) {
    val inviterLabel = MlsRichEmbedFormatter.formatShortDid(embed.invitedByDid)
    val canOpen = embed.conversationId.isNotBlank() && onInviteClick != null
    val subtitleText =
        if (canOpen) {
            "From $inviterLabel · Tap to review invitation"
        } else {
            "From $inviterLabel · Review in Chat Requests"
        }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (caption.isNotBlank()) {
            ChatBubbleText(text = caption, ink = bubbleTextColor, isSentBubble = isOwn)
        }
        MlsAttachmentSurface(
            testTag = "mls_embed_group_invite_card",
            contentDesc = "Group invitation from $inviterLabel",
            onClick = if (canOpen) ({ onInviteClick?.invoke(embed.conversationId) }) else null,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AttachmentLeadingBadge(icon = Icons.Default.Groups)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Group invitation",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (canOpen) {
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun MlsUnsupportedAttachmentCard(
    embedType: String,
    caption: String,
    bubbleTextColor: Color,
    isOwn: Boolean,
) {
    val label = unsupportedAttachmentLabel(embedType)
    val summary = label.substringBefore('\n')
    val detail = label.substringAfter('\n', missingDelimiterValue = "")

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (caption.isNotBlank()) {
            ChatBubbleText(text = caption, ink = bubbleTextColor, isSentBubble = isOwn)
        }
        MlsAttachmentSurface(
            testTag = "mls_embed_unsupported_card",
            contentDesc = label.replace('\n', '.'),
            onClick = null,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AttachmentLeadingBadge(icon = Icons.Default.Info)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (detail.isNotBlank()) {
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MlsAttachmentSurface(
    testTag: String,
    contentDesc: String,
    onClick: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val interactiveModifier =
        if (onClick != null) {
            Modifier
                .minimumInteractiveComponentSize()
                .heightIn(min = 48.dp)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = contentDesc
                }.clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        } else {
            Modifier
                .heightIn(min = 48.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription = contentDesc
                }.clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        }

    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag(testTag)
                .then(interactiveModifier),
        contentAlignment = Alignment.CenterStart,
    ) {
        content()
    }
}

@Composable
private fun AttachmentLeadingBadge(icon: ImageVector) {
    Box(
        modifier =
            Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(18.dp),
        )
    }
}

private data class PostCardPresentation(
    val authorPrimary: String,
    val authorSecondary: String?,
    val bodySummary: String,
    val showTapHint: Boolean,
    val metricsLine: String?,
    val onClick: (() -> Unit)?,
)

private data class GifCardPresentation(
    val titleText: String,
    val helperText: String,
    val aspectRatio: Float,
    val onClick: (() -> Unit)?,
)

private object MlsRichEmbedFormatter {
    fun buildPostPresentation(
        embed: MLSPostEmbedData,
        onPostClick: ((String) -> Unit)?,
        onAuthorClick: ((String) -> Unit)?,
    ): PostCardPresentation {
        val authorPrimary =
            embed.authorDisplayName
                ?: embed.authorHandle?.let { "@$it" }
                ?: formatShortDid(embed.authorDid)
        val authorSecondary =
            embed.authorHandle
                ?.let { "@$it" }
                ?.takeIf { !it.equals(authorPrimary, ignoreCase = true) }
        val cleanText = embed.text?.trim()?.takeIf { it.isNotEmpty() }
        val clickAction: (() -> Unit)? =
            when {
                embed.uri.isNotBlank() && onPostClick != null -> ({ onPostClick(embed.uri) })
                embed.authorDid.isNotBlank() && onAuthorClick != null -> ({ onAuthorClick(embed.authorDid) })
                else -> null
            }
        return PostCardPresentation(
            authorPrimary = authorPrimary,
            authorSecondary = authorSecondary,
            bodySummary = cleanText ?: "Shared a post",
            showTapHint = cleanText == null && clickAction != null,
            metricsLine = formatPostMetrics(embed.likeCount, embed.repostCount, embed.replyCount),
            onClick = clickAction,
        )
    }

    fun buildGifPresentation(
        embed: MLSGifEmbedData,
        reduceMotion: Boolean,
        onUrlClick: ((String) -> Unit)?,
    ): GifCardPresentation {
        val targetUrl = embed.primaryUrl
        val canTap = targetUrl != null && isSafeHttpUrl(targetUrl) && onUrlClick != null
        val helperText =
            when {
                reduceMotion && canTap -> "Motion reduced · Tap to open GIF"
                reduceMotion -> "Motion reduced · Static GIF preview"
                canTap -> "Tap to open GIF"
                else -> "GIF attachment"
            }
        val aspectRatio =
            if (embed.width != null && embed.height != null && embed.height > 0) {
                (embed.width.toFloat() / embed.height.toFloat())
                    .coerceIn(MIN_GIF_ASPECT_RATIO, MAX_GIF_ASPECT_RATIO)
            } else {
                DEFAULT_GIF_ASPECT_RATIO
            }
        return GifCardPresentation(
            titleText = embed.title ?: "Sent a GIF",
            helperText = helperText,
            aspectRatio = aspectRatio,
            onClick = if (canTap && targetUrl != null) ({ onUrlClick?.invoke(targetUrl) }) else null,
        )
    }

    fun formatShortDid(did: String): String {
        val trimmed = did.trim()
        return if (trimmed.length <= SHORT_DID_SUFFIX_LEN) {
            trimmed
        } else {
            "did:…${trimmed.takeLast(SHORT_DID_SUFFIX_LEN)}"
        }
    }

    private fun formatPostMetrics(
        likeCount: Int?,
        repostCount: Int?,
        replyCount: Int?,
    ): String? {
        val parts =
            buildList {
                replyCount?.takeIf { it > 0 }?.let { add("$it ${if (it == 1) "reply" else "replies"}") }
                repostCount?.takeIf { it > 0 }?.let { add("$it ${if (it == 1) "repost" else "reposts"}") }
                likeCount?.takeIf { it > 0 }?.let { add("$it ${if (it == 1) "like" else "likes"}") }
            }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    fun isSafeHttpUrl(url: String): Boolean {
        return url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
    }
}
