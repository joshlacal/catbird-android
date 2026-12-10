package blue.catbird.ui.components

import blue.catbird.domain.model.adjustDisplayCount
import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.theme.accentTextColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.BorderStroke
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeMute
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.graphics.Color
import blue.catbird.ui.icons.CatbirdIcons
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback
import blue.catbird.ui.adaptive.rememberResponsiveSingleImageMaxHeight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import blue.catbird.util.InAppBrowser
import blue.catbird.util.LinkWarningHelper
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import blue.catbird.domain.model.ExternalLink
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedImage
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedReason
import blue.catbird.domain.model.QuotePost
import blue.catbird.ui.lightbox.LightboxImage
import blue.catbird.ui.lightbox.LightboxPrefetcher
import blue.catbird.ui.lightbox.LightboxRequest
import blue.catbird.ui.lightbox.LocalLightboxController
import blue.catbird.ui.video.FeedVideoEmbed
import blue.catbird.ui.video.GifEmbedPlayer
import blue.catbird.ui.embed.ExternalEmbedPlayer
import blue.catbird.util.embed.EmbedPlayerParser
import blue.catbird.util.embed.parseAltFromGifDescription
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.data.settings.ExternalEmbedPref
import blue.catbird.services.media.MediaShareService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import blue.catbird.domain.model.ThreadContextPost
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.ui.richtext.LocalRichTextLinkHandler
import blue.catbird.ui.richtext.RichTextSpans
import blue.catbird.ui.richtext.buildRichText
import blue.catbird.domain.model.ThreadSliceKind
import coil3.compose.AsyncImage
import coil3.request.crossfade
import coil3.request.ImageRequest
import androidx.compose.ui.graphics.painter.ColorPainter
import java.time.Duration
import java.time.Instant

private val NoOpAction: () -> Unit = {}
private val NoOpItemAction: (Any?) -> Unit = {}

data class PostCardData(
    val authorName: String,
    val authorHandle: String,
    val authorAvatarUrl: String?,
    val authorDid: String,
    val text: String,
    val likeCount: Int = 0,
    val repostCount: Int = 0,
    val replyCount: Int = 0,
    val timeAgo: String = "",
    val postUri: String = "",
    val embed: FeedEmbed? = null,
    val cid: String = "",
    val likeUri: String? = null,
    val repostUri: String? = null,
    val isBookmarked: Boolean = false,
    val viewerReplyDisabled: Boolean = false,
    val viewerEmbeddingDisabled: Boolean = false,
    val formattedTimeAgo: String = formatRelativeTime(timeAgo),
    /** AT Protocol facets for [text]; empty → regex-detected tokens. */
    val facets: List<RichTextFacet> = emptyList(),
) {
    val uri: String get() = postUri
}

fun buildPostA11yDescription(post: PostCardData, timeAgo: String, isBookmarked: Boolean): String {
    return buildString {
        append("Post by ${post.authorName}, @${post.authorHandle}, $timeAgo. ")
        if (post.text.isNotBlank()) {
            append("${post.text}. ")
        }
        post.embed?.let { embed ->
            when (embed) {
                is FeedEmbed.Images -> {
                    val count = embed.images.size
                    val alts = embed.images.mapNotNull { it.alt.takeIf { a -> a.isNotBlank() } }
                    if (alts.isNotEmpty()) {
                        append("Contains $count ${if (count == 1) "image" else "images"}: ${alts.joinToString("; ")}. ")
                    } else {
                        append("Contains $count ${if (count == 1) "image" else "images"}. ")
                    }
                }
                is FeedEmbed.Video -> {
                    append("Contains video${embed.alt?.let { ": $it" } ?: ""}. ")
                }
                is FeedEmbed.External -> {
                    append("Link: ${embed.link.title}. ")
                }
                is FeedEmbed.Record -> {
                    append("Quoting post by ${embed.post.author.displayName ?: embed.post.author.handle}: ${embed.post.text}. ")
                }
                is FeedEmbed.RecordWithMedia -> {
                    append("Quoting post with media. ")
                }
                is FeedEmbed.Unknown -> {}
            }
        }
        append("${post.replyCount} ${if (post.replyCount == 1) "reply" else "replies"}, ")
        append("${post.repostCount} ${if (post.repostCount == 1) "repost" else "reposts"}, ")
        append("${post.likeCount} ${if (post.likeCount == 1) "like" else "likes"}. ")
        if (post.likeUri != null) append("Liked. ")
        if (post.repostUri != null) append("Reposted. ")
        if (isBookmarked) append("Bookmarked. ")
    }.trim()
}

private val FACET_HIGHLIGHT_REGEX = Regex(
    """(?<![\p{L}\p{M}\p{N}_@])(@[a-zA-Z0-9._-]+|#[\p{L}\p{M}\p{N}_]+|https?://\S+|\b[a-zA-Z0-9-]{2,}(?:\.[a-zA-Z0-9-]+)*\.[a-z]{2,12}(?:[/?#]\S*)?)"""
)

private val NON_DOMAIN_ABBREVIATIONS = setOf(
    "e.g", "i.e", "etc", "vs", "fig", "dr", "mr", "mrs", "ms", "jr", "sr", "st", "inc", "ltd"
)

private const val TRAILING_PUNCTUATION = ".,!?;:'\"’”)]}>"

enum class HighlightKind { URL, MENTION, HASHTAG }

/** A highlightable token in plain text: [start] inclusive, [end] exclusive. */
data class HighlightToken(val start: Int, val end: Int, val kind: HighlightKind, val text: String)

/**
 * Finds the URL, `@mention` and `#hashtag` tokens that [rememberHighlightedPostText] styles,
 * trimming trailing sentence punctuation. Shared by the clickable profile bio.
 */
fun findHighlightTokens(text: String): List<HighlightToken> {
    val tokens = mutableListOf<HighlightToken>()
    for (match in FACET_HIGHLIGHT_REGEX.findAll(text)) {
        val start = match.range.first
        var end = match.range.last + 1

        // Strip trailing sentence punctuation while preserving balanced parentheses in URLs
        while (end > start && text[end - 1] in TRAILING_PUNCTUATION) {
            if (text[end - 1] == ')') {
                val sub = text.substring(start, end)
                if (sub.count { it == '(' } >= sub.count { it == ')' }) break
            }
            end--
        }

        if (end <= start + 1) continue
        val token = text.substring(start, end)

        val kind = when {
            token.startsWith("#") -> {
                val tagBody = token.substring(1)
                // Hashtags must contain at least one non-digit character
                if (tagBody.isEmpty() || tagBody.all { it.isDigit() }) continue
                HighlightKind.HASHTAG
            }
            token.startsWith("@") -> {
                val handleBody = token.substring(1)
                if (handleBody.isEmpty() || handleBody.all { it == '.' || it == '_' || it == '-' }) continue
                HighlightKind.MENTION
            }
            !token.startsWith("http://") && !token.startsWith("https://") -> {
                val lower = token.lowercase()
                if (lower in NON_DOMAIN_ABBREVIATIONS) continue
                if (token.all { it.isDigit() || it == '.' }) continue
                HighlightKind.URL
            }
            else -> HighlightKind.URL
        }
        tokens.add(HighlightToken(start, end, kind, token))
    }
    return tokens
}

/**
 * Highlights links, mentions and hashtags in [text] (from [facets] when the record has any,
 * else the regex scanner) and makes them tappable through [LocalRichTextLinkHandler] unless
 * [interactive] is false. [highlightStyle] overrides the default
 * accent-colored span, e.g. bubble-ink + underline on sent chat bubbles where the accent
 * color would sit on an accent gradient.
 */
@Composable
fun rememberHighlightedPostText(
    text: String,
    highlightStyle: SpanStyle? = null,
    facets: List<RichTextFacet> = emptyList(),
    interactive: Boolean = true,
): AnnotatedString {
    val accentColor = accentTextColor()
    val handler = if (interactive) LocalRichTextLinkHandler.current else null
    val spans = remember(text, facets) { RichTextSpans.build(text, facets) }
    return remember(text, spans, accentColor, highlightStyle, handler) {
        buildRichText(
            text = text,
            spans = spans,
            style = highlightStyle ?: SpanStyle(color = accentColor, fontWeight = FontWeight.Medium),
            onClick = handler?.let { h -> { target -> h.onLinkClick(target) } },
        )
    }
}

internal fun buildHighlightedPostText(
    text: String,
    style: SpanStyle,
): AnnotatedString =
    buildAnnotatedString {
        append(buildRichText(text, RichTextSpans.fromRegex(text), style, onClick = null))
    }

@Composable
fun PostCard(
    post: PostCardData,
    onPostClick: () -> Unit = NoOpAction,
    onAuthorClick: () -> Unit = NoOpAction,
    onReplyClick: () -> Unit = NoOpAction,
    onRepostClick: () -> Unit = NoOpAction,
    onQuoteClick: () -> Unit = NoOpAction,
    onLikeClick: () -> Unit = NoOpAction,
    onBookmarkClick: (() -> Unit)? = null,
    onShowMoreClick: (() -> Unit)? = null,
    onShowLessClick: (() -> Unit)? = null,
    onReportClick: (() -> Unit)? = null,
    onMuteAuthorClick: (() -> Unit)? = null,
    onBlockAuthorClick: (() -> Unit)? = null,
    onShareClick: (() -> Unit)? = null,
    onOverflowClick: (() -> Unit)? = null,
    isBookmarked: Boolean = post.isBookmarked,
    // Navigate to a quoted post's thread when its embedded quote card is tapped.
    onQuotePostClick: (String) -> Unit = NoOpItemAction,
    modifier: Modifier = Modifier,
    // When this card is the leaf of a thread slice, draw a short connector line
    // above the avatar so it visually joins the parent context row above it.
    threadConnectorAbove: Boolean = false,
    // Suppress the trailing divider when embedded in a slice container that draws
    // its own separator.
    showDivider: Boolean = true,
) {
    var showOverflowMenu by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val shareScope = rememberCoroutineScope()
    val postActionController = LocalPostActionController.current
    val effectiveOverflowClick: (() -> Unit)? = onOverflowClick ?: if (postActionController != null && post.postUri.isNotBlank()) {
        {
            postActionController.openMenu(
                PostMenuRequest(
                    target = post.toPostMenuTarget(),
                    onShowMore = onShowMoreClick,
                    onShowLess = onShowLessClick,
                )
            )
        }
    } else null
    val effectiveShareClick: (() -> Unit)? = onShareClick ?: if (postActionController != null && post.postUri.isNotBlank()) {
        { postActionController.openShare(post.toPostMenuTarget()) }
    } else null
    val hapticController = rememberHapticFeedbackController()
    val feedback = rememberCatbirdFeedback()
    val view = LocalView.current
    val timeAgo = post.formattedTimeAgo
    val a11yDescription = remember(post, timeAgo, isBookmarked) {
        buildPostA11yDescription(post, timeAgo, isBookmarked)
    }
    val cardInteractionSource = remember { MutableInteractionSource() }
    val isCardPressed by cardInteractionSource.collectIsPressedAsState()
    val cardScale by animateFloatAsState(
        targetValue = if (isCardPressed) 0.99f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 800f),
        label = "post_card_press_scale",
    )

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("post_card")
                .semantics(mergeDescendants = true) {
                    contentDescription = a11yDescription
                    customActions = listOfNotNull(
                        CustomAccessibilityAction(
                            label = if (!post.viewerReplyDisabled) "Reply to ${post.authorName}" else "Reply disabled",
                            action = {
                                if (!post.viewerReplyDisabled) {
                                    hapticController.performTap()
                                    onReplyClick()
                                    true
                                } else false
                            }
                        ),
                        CustomAccessibilityAction(
                            label = if (post.likeUri != null) "Unlike post" else "Like post",
                            action = {
                                feedback.play(
                                    if (post.likeUri != null) FeedbackMoment.UNLIKE else FeedbackMoment.LIKE,
                                    view = view,
                                    hapticHelper = hapticController,
                                )
                                onLikeClick()
                                true
                            }
                        ),
                        CustomAccessibilityAction(
                            label = if (post.repostUri != null) "Undo repost" else "Repost",
                            action = {
                                feedback.play(
                                    if (post.repostUri != null) FeedbackMoment.UNREPOST else FeedbackMoment.REPOST,
                                    view = view,
                                    hapticHelper = hapticController,
                                )
                                onRepostClick()
                                true
                            }
                        ),
                        if (!post.viewerEmbeddingDisabled) {
                            CustomAccessibilityAction(
                                label = "Quote post",
                                action = {
                                    hapticController.performTap()
                                    onQuoteClick()
                                    true
                                }
                            )
                        } else null,
                        onBookmarkClick?.let { bookmarkAction ->
                            CustomAccessibilityAction(
                                label = if (isBookmarked) "Remove bookmark" else "Bookmark post",
                                action = {
                                    hapticController.performTap()
                                    bookmarkAction()
                                    true
                                }
                            )
                        },
                        effectiveShareClick?.let { shareAction ->
                            CustomAccessibilityAction(
                                label = "Share post",
                                action = {
                                    hapticController.performTap()
                                    shareAction()
                                    true
                                }
                            )
                        },
                        CustomAccessibilityAction(
                            label = "View profile of ${post.authorName}",
                            action = {
                                onAuthorClick()
                                true
                            }
                        ),
                        CustomAccessibilityAction(
                            label = "More post options",
                            action = {
                                if (effectiveOverflowClick != null) {
                                    effectiveOverflowClick()
                                } else {
                                    showOverflowMenu = true
                                }
                                true
                            }
                        ),
                    )
                }
                .graphicsLayer {
                    scaleX = cardScale
                    scaleY = cardScale
                }
                .clickable(
                    interactionSource = cardInteractionSource,
                    indication = null,
                    onClick = onPostClick,
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val connectorColor = MaterialTheme.colorScheme.outlineVariant
            Box(contentAlignment = Alignment.TopCenter) {
                if (threadConnectorAbove) {
                    // Span the Row's 12dp top padding so the line meets the parent row.
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .offset(y = (-12).dp)
                            .width(2.dp)
                            .height(12.dp)
                            .background(connectorColor),
                    )
                }
                AvatarImage(
                    avatarUrl = post.authorAvatarUrl,
                    displayName = post.authorName,
                    size = 42.dp,
                    onClick = onAuthorClick,
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                // M3 Expressive two-tier author header with top-right overflow button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = post.authorName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (timeAgo.isNotBlank()) {
                                Text(
                                    text = " · $timeAgo",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                        Text(
                            text = "@${post.authorHandle}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Box {
                        IconButton(
                            onClick = {
                                if (effectiveOverflowClick != null) {
                                    effectiveOverflowClick.invoke()
                                } else {
                                    showOverflowMenu = true
                                }
                            },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.MoreVert,
                                contentDescription = "More options",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (showOverflowMenu) {
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false },
                                shape = RoundedCornerShape(18.dp),
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                onShowMoreClick?.let { showMore ->
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.ThumbUp,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        text = { Text("Show more like this") },
                                        onClick = {
                                            showOverflowMenu = false
                                            showMore()
                                        },
                                    )
                                }
                                onShowLessClick?.let { showLess ->
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.ThumbDown,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        text = { Text("Show less like this") },
                                        onClick = {
                                            showOverflowMenu = false
                                            showLess()
                                        },
                                    )
                                }
                                onBookmarkClick?.let { bookmarkAction ->
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (isBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        text = { Text(if (isBookmarked) "Remove bookmark" else "Bookmark") },
                                        onClick = {
                                            showOverflowMenu = false
                                            bookmarkAction()
                                        },
                                    )
                                }
                                if (post.text.isNotBlank()) {
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.ContentCopy,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        text = { Text("Copy post text") },
                                        onClick = {
                                            showOverflowMenu = false
                                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            clipboard?.setPrimaryClip(ClipData.newPlainText("Post Text", post.text))
                                            Toast.makeText(context, "Copied post text", Toast.LENGTH_SHORT).show()
                                        },
                                    )
                                }
                                onMuteAuthorClick?.let { muteAction ->
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Outlined.VolumeMute,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        text = { Text("Mute author") },
                                        onClick = {
                                            showOverflowMenu = false
                                            muteAction()
                                        },
                                    )
                                }
                                onBlockAuthorClick?.let { blockAction ->
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.Block,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        text = { Text("Block author") },
                                        onClick = {
                                            showOverflowMenu = false
                                            blockAction()
                                        },
                                    )
                                }
                                onReportClick?.let { reportAction ->
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.Flag,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        text = {
                                            Text(
                                                text = "Report post",
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            reportAction()
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // Post body with facet highlighting (@mentions, #hashtags, links)
                if (post.text.isNotBlank()) {
                    Text(
                        text = rememberHighlightedPostText(post.text, facets = post.facets),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    if (postActionController != null && post.postUri.isNotBlank()) {
                        val translationService = postActionController.translationService
                        val translationFlow = remember(translationService, post.postUri) {
                            translationService.observeState(post.postUri)
                        }
                        val translationState by translationFlow.collectAsStateWithLifecycle(
                            initialValue = translationService.currentState(post.postUri),
                        )
                        InlinePostTranslation(
                            state = translationState,
                            onHide = { translationService.clear(post.postUri) },
                            onRetry = { postActionController.translate(post.toPostMenuTarget()) },
                        )
                    }
                }

                // Media + quote embeds
                PostEmbed(
                    embed = post.embed,
                    postUri = post.postUri,
                    onQuotePostClick = onQuotePostClick,
                    modifier = Modifier.padding(top = 10.dp),
                )
                // M3 Expressive social action row (5 clean slots)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ActionButton(
                        icon = CatbirdIcons.messageSquare,
                        count = post.replyCount,
                        contentDescription = "Reply",
                        enabled = !post.viewerReplyDisabled,
                        onClick = {
                            hapticController.performTap()
                            onReplyClick()
                        },
                    )
                    val semanticColors = LocalCatbirdSemanticColors.current
                    val isReposted = post.repostUri != null
                    val repostColor = if (isReposted) semanticColors.repost else MaterialTheme.colorScheme.onSurfaceVariant
                    var showRepostMenu by remember { mutableStateOf(false) }
                    Box {
                        ActionButton(
                            icon = CatbirdIcons.repeat2,
                            count = post.repostCount,
                            contentDescription = "Repost",
                            tint = repostColor,
                            activeContainerColor = semanticColors.repost.copy(alpha = 0.14f),
                            isActive = isReposted,
                            onClick = {
                                hapticController.performTap()
                                showRepostMenu = true
                            },
                        )
                        if (showRepostMenu) {
                            DropdownMenu(
                                expanded = showRepostMenu,
                                onDismissRequest = { showRepostMenu = false },
                                shape = RoundedCornerShape(18.dp),
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = CatbirdIcons.repeat2,
                                            contentDescription = null,
                                            tint = repostColor,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    text = { Text(if (isReposted) "Undo repost" else "Repost") },
                                    onClick = {
                                        showRepostMenu = false
                                        feedback.play(
                                            if (isReposted) FeedbackMoment.UNREPOST else FeedbackMoment.REPOST,
                                            view = view,
                                            hapticHelper = hapticController,
                                        )
                                        onRepostClick()
                                    },
                                )
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Outlined.FormatQuote,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    text = { Text("Quote") },
                                    enabled = !post.viewerEmbeddingDisabled,
                                    onClick = {
                                        showRepostMenu = false
                                        hapticController.performTap()
                                        onQuoteClick()
                                    },
                                )
                            }
                        }
                    }
                    val isLiked = post.likeUri != null
                    val (likeIcon, likeColor) = if (isLiked) {
                        Icons.Filled.Favorite to semanticColors.like
                    } else {
                        CatbirdIcons.heart to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    ActionButton(
                        icon = likeIcon,
                        count = post.likeCount,
                        contentDescription = "Like",
                        tint = likeColor,
                        activeContainerColor = semanticColors.like.copy(alpha = 0.14f),
                        isActive = isLiked,
                        onClick = {
                            feedback.play(
                                if (isLiked) FeedbackMoment.UNLIKE else FeedbackMoment.LIKE,
                                view = view,
                                hapticHelper = hapticController,
                            )
                            onLikeClick()
                        },
                    )
                    val bookmarkIcon = if (isBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder
                    val bookmarkColor = if (isBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    ActionButton(
                        icon = bookmarkIcon,
                        count = 0,
                        contentDescription = if (isBookmarked) "Remove bookmark" else "Bookmark",
                        tint = bookmarkColor,
                        activeContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        isActive = isBookmarked,
                        onClick = {
                            hapticController.performTap()
                            onBookmarkClick?.invoke()
                        },
                    )
                    ActionButton(
                        icon = Icons.Outlined.Share,
                        count = 0,
                        contentDescription = "Share",
                        onClick = {
                            hapticController.performTap()
                            if (effectiveShareClick != null) {
                                effectiveShareClick()
                            } else if (post.postUri.isNotBlank()) {
                                val rkey = post.postUri.substringAfterLast('/')
                                val handleOrDid = post.authorHandle.ifBlank { post.authorDid }
                                val url = "https://bsky.app/profile/$handleOrDid/post/$rkey"
                                shareScope.launch {
                                    PostCardServicesCache.shareService(context).shareUrl(url)
                                }
                            }
                        },
                    )
                }
            }
        }

        if (showDivider) {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                thickness = 0.5.dp,
            )
        }
    }
}

fun FeedPost.toPostCardData(): PostCardData {
    return PostCardData(
        authorName = author.displayName ?: author.handle,
        authorHandle = author.handle,
        authorAvatarUrl = author.avatarUrl,
        authorDid = author.did,
        text = text,
        likeCount = likeCount,
        repostCount = repostCount.adjustDisplayCount(quoteCount),
        replyCount = replyCount,
        timeAgo = indexedAt,
        postUri = uri,
        embed = embed,
        cid = cid,
        likeUri = likeUri,
        repostUri = repostUri,
        isBookmarked = isBookmarked,
        viewerReplyDisabled = false,
        viewerEmbeddingDisabled = false,
        facets = facets,
    )
}

@Composable
fun PostCard(
    post: FeedPost,
    precomputedCardData: PostCardData? = null,
    onClick: (() -> Unit)? = null,
    onAuthorClick: () -> Unit = NoOpAction,
    onLike: (() -> Unit)? = null,
    onRepost: (() -> Unit)? = null,
    onBookmark: (() -> Unit)? = null,
    onReply: (() -> Unit)? = null,
    onQuote: (() -> Unit)? = null,
    onPostClick: (() -> Unit)? = null,
    onLikeClick: (() -> Unit)? = null,
    onRepostClick: (() -> Unit)? = null,
    onQuoteClick: (() -> Unit)? = null,
    onReplyClick: (() -> Unit)? = null,
    onShowMore: (() -> Unit)? = null,
    onShowLess: (() -> Unit)? = null,
    onReport: (() -> Unit)? = null,
    onMuteAuthor: (() -> Unit)? = null,
    onBlockAuthor: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    onOverflow: (() -> Unit)? = null,
    onQuotePostClick: (String) -> Unit = NoOpItemAction,
    modifier: Modifier = Modifier,
    threadConnectorAbove: Boolean = false,
    showDivider: Boolean = true,
) {
    val cardData = precomputedCardData ?: remember(post) { post.toPostCardData() }
    val postActionController = LocalPostActionController.current
    val resolvedOverflow = onOverflow ?: if (postActionController != null && post.uri.isNotBlank()) {
        {
            postActionController.openMenu(
                post = post,
                onShowMore = onShowMore,
                onShowLess = onShowLess,
            )
        }
    } else null
    val resolvedShare = onShare ?: if (postActionController != null && post.uri.isNotBlank()) {
        { postActionController.openShare(post) }
    } else null
    PostCard(
        post = cardData,
        onPostClick = onPostClick ?: onClick ?: NoOpAction,
        onAuthorClick = onAuthorClick,
        onReplyClick = onReplyClick ?: onReply ?: NoOpAction,
        onRepostClick = onRepostClick ?: onRepost ?: NoOpAction,
        onQuoteClick = onQuoteClick ?: onQuote ?: NoOpAction,
        onLikeClick = onLikeClick ?: onLike ?: NoOpAction,
        onBookmarkClick = onBookmark,
        onShowMoreClick = onShowMore,
        onShowLessClick = onShowLess,
        onReportClick = onReport,
        onMuteAuthorClick = onMuteAuthor,
        onBlockAuthorClick = onBlockAuthor,
        onShareClick = resolvedShare,
        onOverflowClick = resolvedOverflow,
        isBookmarked = post.isBookmarked,
        onQuotePostClick = onQuotePostClick,
        modifier = modifier,
        threadConnectorAbove = threadConnectorAbove,
        showDivider = showDivider,
    )
}

/**
 * Thread-context container (QA-3). Renders the iOS-style reply slice: parent (and
 * optionally root) context rows stacked above the leaf [PostCard], joined by a
 * vertical connector line through the avatars. For truncated threads it inserts a
 * "⋯ View full thread" row between the root and the parent.
 *
 * Pass the domain [post] (for slice metadata) alongside the flattened [cardData]
 * that the leaf card renders.
 */
@Composable
fun ThreadSliceCard(
    post: FeedPost,
    cardData: PostCardData,
    onPostClick: () -> Unit = NoOpAction,
    onAuthorClick: () -> Unit = NoOpAction,
    onReplyClick: () -> Unit = NoOpAction,
    onRepostClick: () -> Unit = NoOpAction,
    onQuoteClick: () -> Unit = NoOpAction,
    onLikeClick: () -> Unit = NoOpAction,
    onBookmarkClick: (() -> Unit)? = null,
    onReportClick: (() -> Unit)? = null,
    onMuteAuthorClick: (() -> Unit)? = null,
    onBlockAuthorClick: (() -> Unit)? = null,
    isBookmarked: Boolean = post.isBookmarked,
    onContextPostClick: (String) -> Unit = NoOpItemAction,
    onViewFullThread: (String) -> Unit = NoOpItemAction,
    onQuotePostClick: (String) -> Unit = NoOpItemAction,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        (post.reason as? FeedReason.Repost)?.let { RepostHeader(it) }

        when (post.sliceKind) {
            ThreadSliceKind.SINGLE -> Unit

            ThreadSliceKind.PARENT_REPLY -> {
                post.parentPost?.let { parent ->
                    ThreadContextRow(
                        context = parent,
                        lineAbove = false,
                        lineBelow = true,
                        // No onAuthorClick override: the outer onAuthorClick is the
                        // LEAF post's author, so routing the parent's avatar there
                        // opened the wrong profile. Default (= onClick) opens the
                        // context post, matching the ROOT_PARENT_REPLY branches.
                        onClick = { onContextPostClick(parent.uri) },
                    )
                }
            }

            ThreadSliceKind.ROOT_PARENT_REPLY -> {
                post.rootPost?.let { root ->
                    ThreadContextRow(
                        context = root,
                        lineAbove = false,
                        lineBelow = true,
                        onClick = { onContextPostClick(root.uri) },
                    )
                }
                post.parentPost?.let { parent ->
                    ThreadContextRow(
                        context = parent,
                        lineAbove = true,
                        lineBelow = true,
                        onClick = { onContextPostClick(parent.uri) },
                    )
                }
            }

            ThreadSliceKind.ROOT_TRUNCATED_PARENT_REPLY -> {
                post.rootPost?.let { root ->
                    ThreadContextRow(
                        context = root,
                        lineAbove = false,
                        lineBelow = true,
                        onClick = { onContextPostClick(root.uri) },
                    )
                }
                val fullThreadUri = post.rootPost?.uri ?: post.parentPost?.uri
                ViewFullThreadRow(onClick = { fullThreadUri?.let(onViewFullThread) })
                post.parentPost?.let { parent ->
                    ThreadContextRow(
                        context = parent,
                        lineAbove = true,
                        lineBelow = true,
                        onClick = { onContextPostClick(parent.uri) },
                    )
                }
            }
        }

        PostCard(
            post = cardData,
            onPostClick = onPostClick,
            onAuthorClick = onAuthorClick,
            onReplyClick = onReplyClick,
            onRepostClick = onRepostClick,
            onQuoteClick = onQuoteClick,
            onLikeClick = onLikeClick,
            onBookmarkClick = onBookmarkClick,
            onReportClick = onReportClick,
            onMuteAuthorClick = onMuteAuthorClick,
            onBlockAuthorClick = onBlockAuthorClick,
            isBookmarked = isBookmarked,
            onQuotePostClick = onQuotePostClick,
            threadConnectorAbove = post.sliceKind != ThreadSliceKind.SINGLE,
        )
    }
}

/** "Reposted by …" header shown above a reposted feed row. */
@Composable
internal fun RepostHeader(repost: FeedReason.Repost) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = CatbirdIcons.repeat2,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = "Reposted by ${repost.by.displayName ?: repost.by.handle}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A compact thread-context row (parent or root of the leaf reply). A 40dp leading
 * gutter matches the leaf avatar column, drawing a 2dp connector line through the
 * avatar center; [lineAbove]/[lineBelow] gate which halves are painted so
 * consecutive rows form one continuous line.
 */
@Composable
private fun ThreadContextRow(
    context: ThreadContextPost,
    lineAbove: Boolean,
    lineBelow: Boolean,
    onClick: () -> Unit,
    onAuthorClick: () -> Unit = onClick,
) {
    val connectorColor = MaterialTheme.colorScheme.outlineVariant
    val avatarSize = 32.dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Leading gutter: connector line (behind) + avatar (on top, hides the seam).
        Box(
            modifier = Modifier
                .width(40.dp)
                .fillMaxHeight(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier.fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Top segment ends exactly at the avatar center (8dp top pad + 16dp radius).
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .height(24.dp)
                        .background(if (lineAbove) connectorColor else Color.Transparent),
                )
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .weight(1f)
                        .background(if (lineBelow) connectorColor else Color.Transparent),
                )
            }
            AvatarImage(
                avatarUrl = context.author.avatarUrl,
                displayName = context.author.displayName ?: context.author.handle,
                size = avatarSize,
                modifier = Modifier.padding(top = 8.dp),
                onClick = onAuthorClick,
            )
        }

        Column(modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = context.author.displayName ?: context.author.handle,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    text = " @${context.author.handle}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (context.text.isNotBlank()) {
                Text(
                    text = rememberHighlightedPostText(context.text, facets = context.facets),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** "⋯ View full thread" row shown between a root and a parent with elided posts. */
@Composable
private fun ViewFullThreadRow(onClick: () -> Unit) {
    val connectorColor = MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .minimumInteractiveComponentSize()
            .semantics { role = Role.Button }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .width(40.dp)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center,
        ) {
            // Continuous line through the row.
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .fillMaxHeight()
                    .background(connectorColor),
            )
        }
        Text(
            text = "View full thread",
            style = MaterialTheme.typography.labelMedium,
            color = accentTextColor(),
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(vertical = 8.dp),
        )
    }
}

@Composable
internal fun ActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    count: Int,
    contentDescription: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    activeContainerColor: Color = Color.Transparent,
    enabled: Boolean = true,
    isActive: Boolean = false,
    onClick: () -> Unit = NoOpAction,
) {
    val fullDescription = if (count > 0) "$contentDescription, ${formatCount(count)}" else contentDescription
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.88f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 800f),
        label = "action_button_press_scale",
    )

    val emphasisScale = remember { Animatable(1f) }
    var previousActive by remember { mutableStateOf(isActive) }
    LaunchedEffect(isActive) {
        if (isActive && !previousActive) {
            emphasisScale.snapTo(0.75f)
            emphasisScale.animateTo(
                targetValue = 1f,
                animationSpec = CatbirdMotion.emphasis(),
            )
        }
        previousActive = isActive
    }

    val animatedTint by animateColorAsState(
        targetValue = tint,
        label = "action_button_tint",
    )
    val targetBgColor = when {
        isActive && activeContainerColor != Color.Transparent -> activeContainerColor
        isPressed -> MaterialTheme.colorScheme.surfaceContainerHigh
        count > 0 -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.24f)
    }
    val animatedBgColor by animateColorAsState(
        targetValue = targetBgColor,
        label = "action_button_bg",
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .background(animatedBgColor, CircleShape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                this.contentDescription = fullDescription
            }
            .graphicsLayer {
                val s = pressScale * emphasisScale.value
                scaleX = s
                scaleY = s
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = animatedTint,
        )
        if (count > 0) {
            Text(
                text = formatCount(count),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                color = animatedTint,
            )
        }
    }
}

@Composable
fun PostEmbed(
    embed: FeedEmbed?,
    modifier: Modifier = Modifier,
    postUri: String = "",
    onQuotePostClick: (String) -> Unit = NoOpItemAction,
) {
    when (embed) {
        is FeedEmbed.Images -> {
            if (embed.images.isNotEmpty()) {
                ImageEmbed(images = embed.images, modifier = modifier)
            }
        }
        is FeedEmbed.External -> ExternalEmbed(link = embed.link, modifier = modifier)
        is FeedEmbed.Video -> VideoEmbed(video = embed, postUri = postUri, modifier = modifier)
        is FeedEmbed.Record -> QuoteEmbedCard(
            quote = embed.post,
            onClick = { onQuotePostClick(embed.post.uri) },
            modifier = modifier,
        )
        // record-with-media: media on top, then the nested quote card below it.
        is FeedEmbed.RecordWithMedia -> {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PostEmbed(embed = embed.media, postUri = postUri, onQuotePostClick = onQuotePostClick)
                QuoteEmbedCard(
                    quote = embed.post,
                    onClick = { onQuotePostClick(embed.post.uri) },
                )
            }
        }
        else -> Unit
    }
}
/**
 * Quote-post card (QA-4): a nested expressive tonal card showing the quoted post's author,
 * text (up to 6 lines), and a compact media thumbnail row when the quoted post
 * itself carries media. Blocked / not-found / detached quotes render a muted
 * placeholder instead. Tapping a viewable quote opens its thread.
 */
@Composable
private fun QuoteEmbedCard(
    quote: QuotePost,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val placeholder = when {
        quote.isNotFound -> "Post not found"
        quote.isBlocked -> "Blocked post"
        quote.isDetached -> "Removed by author"
        else -> null
    }
    if (placeholder != null) {
        OutlinedCard(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.outlinedCardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = modifier.fillMaxWidth(),
        ) {
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(14.dp),
            )
        }
        return
    }

    OutlinedCard(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AvatarImage(
                    avatarUrl = quote.author.avatarUrl,
                    displayName = quote.author.displayName ?: quote.author.handle,
                    size = 20.dp,
                )
                Text(
                    text = quote.author.displayName ?: quote.author.handle,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp).weight(1f, fill = false),
                )
                Text(
                    text = " @${quote.author.handle}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (quote.text.isNotBlank()) {
                Text(
                    text = rememberHighlightedPostText(quote.text),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            QuoteMediaThumbnails(
                embed = quote.embed,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/**
 * Compact media preview shown inside a [QuoteEmbedCard]: a row of small rounded
 * thumbnails for image embeds, or a single thumbnail with a play badge for video.
 * Other embed kinds (external, nested quotes) are omitted to keep the card small.
 */
@Composable
private fun QuoteMediaThumbnails(
    embed: FeedEmbed?,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    val ctx = LocalContext.current
    val placeholderColor = MaterialTheme.colorScheme.surfaceContainerHigh
    when (embed) {
        is FeedEmbed.Images -> {
            if (embed.images.isEmpty()) return
            Row(
                modifier = modifier,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (img in embed.images.take(4)) {
                    val request = remember(img.thumb) {
                        ImageRequest.Builder(ctx)
                            .data(img.thumb)
                            .crossfade(true)
                            .build()
                    }
                    AsyncImage(
                        model = request,
                        contentDescription = img.alt.ifBlank { null },
                        placeholder = remember(placeholderColor) {
                            ColorPainter(placeholderColor)
                        },
                        error = remember(placeholderColor) {
                            ColorPainter(placeholderColor)
                        },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(64.dp)
                            .clip(shape)
                            .background(placeholderColor, shape),
                    )
                }
            }
        }
        is FeedEmbed.Video -> {
            Box(
                modifier = modifier
                    .size(96.dp)
                    .clip(shape)
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                if (!embed.thumbnail.isNullOrBlank()) {
                    val request = remember(embed.thumbnail) {
                        ImageRequest.Builder(ctx)
                            .data(embed.thumbnail)
                            .crossfade(true)
                            .build()
                    }
                    AsyncImage(
                        model = request,
                        contentDescription = embed.alt?.ifBlank { null },
                        placeholder = remember(placeholderColor) {
                            ColorPainter(placeholderColor)
                        },
                        error = remember(placeholderColor) {
                            ColorPainter(placeholderColor)
                        },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = "Play video",
                    tint = Color.White,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
        else -> Unit
    }
}

@Composable
private fun ImageEmbed(
    images: List<FeedImage>,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    val ctx = LocalContext.current
    val lightbox = LocalLightboxController.current
    val placeholderColor = MaterialTheme.colorScheme.surfaceContainerHigh

    val lightboxImages = remember(images) {
        images.map { img ->
            LightboxImage(
                fullsizeUri = img.fullsize,
                thumbUri = img.thumb,
                alt = img.alt.ifBlank { null },
                aspectRatio = img.aspectRatio,
            )
        }
    }

    when (images.size) {
        1 -> {
            val img = images[0]
            val ratio = img.aspectRatio?.let { (w, h) -> w.toFloat() / h.toFloat() } ?: (16f / 9f)
            val request = remember(img.thumb) {
                ImageRequest.Builder(ctx)
                    .data(img.thumb)
                    .crossfade(true)
                    .build()
            }
            val maxImageHeight = rememberResponsiveSingleImageMaxHeight()
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .heightIn(max = maxImageHeight),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .aspectRatio(ratio.coerceIn(0.5f, 3f), matchHeightConstraintsFirst = true)
                        .clip(shape)
                        .background(placeholderColor, shape)
                        .clickable {
                            LightboxPrefetcher.prefetch(ctx, images.map { it.fullsize })
                            lightbox.open(LightboxRequest(lightboxImages, 0))
                        },
                ) {
                    AsyncImage(
                        model = request,
                        contentDescription = img.alt.ifBlank { null },
                        placeholder = remember(placeholderColor) {
                            ColorPainter(placeholderColor)
                        },
                        error = remember(placeholderColor) {
                            ColorPainter(placeholderColor)
                        },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (img.alt.isNotBlank()) {
                        AltBadge(
                            text = img.alt,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(6.dp),
                        )
                    }
                }
            }
        }
        else -> {
            // 2-4 images in a 2-column grid
            val rows = images.chunked(2)
            Column(
                modifier = modifier,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                var globalIndex = 0
                for (row in rows) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (img in row) {
                            val currentIndex = globalIndex++
                            val request = remember(img.thumb) {
                                ImageRequest.Builder(ctx)
                                    .data(img.thumb)
                                    .crossfade(true)
                                    .build()
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clip(shape)
                                    .background(placeholderColor, shape)
                                    .clickable {
                                        LightboxPrefetcher.prefetch(ctx, images.map { it.fullsize })
                                        lightbox.open(LightboxRequest(lightboxImages, currentIndex))
                                    },
                            ) {
                                AsyncImage(
                                    model = request,
                                    contentDescription = img.alt.ifBlank { null },
                                    placeholder = remember(placeholderColor) {
                                        ColorPainter(placeholderColor)
                                    },
                                    error = remember(placeholderColor) {
                                        ColorPainter(placeholderColor)
                                    },
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                if (img.alt.isNotBlank()) {
                                    AltBadge(
                                        text = img.alt,
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(6.dp),
                                    )
                                }
                            }
                        }
                        // Fill remaining space if odd count
                        if (row.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

private object PostCardServicesCache {
    @Volatile
    private var settings: SettingsRepository? = null

    @Volatile
    private var shareService: MediaShareService? = null

    fun settings(context: android.content.Context): SettingsRepository =
        settings ?: synchronized(this) {
            settings ?: SettingsRepository(context.applicationContext).also { settings = it }
        }

    fun shareService(context: android.content.Context): MediaShareService =
        shareService ?: synchronized(this) {
            shareService ?: MediaShareService(context.applicationContext).also { shareService = it }
        }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ExternalEmbed(
    link: ExternalLink,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val settings = remember(context) { PostCardServicesCache.settings(context) }
    val shareService = remember(context) { PostCardServicesCache.shareService(context) }
    val coroutineScope = rememberCoroutineScope()
    var showWarningDialog by remember { mutableStateOf(false) }

    if (showWarningDialog) {
        LinkWarningDialog(
            targetUrl = link.uri,
            onConfirm = {
                showWarningDialog = false
                InAppBrowser.openUrl(context, link.uri, settings.useInAppBrowser)
            },
            onDismiss = { showWarningDialog = false },
        )
    }

    val params = remember(link.uri) { EmbedPlayerParser.parse(link.uri) }

    // 1. Tenor / Klipy GIF fast path
    if (params?.isGif == true && params.source in EmbedPlayerParser.consentExemptSources) {
        val parsedAlt = parseAltFromGifDescription(link.description)
        GifEmbedPlayer(
            params = params,
            thumb = link.thumb,
            altText = parsedAlt.alt.takeIf { parsedAlt.isPreferred },
            a11yLabel = parsedAlt.alt.ifBlank { "GIF" },
            modifier = modifier,
        )
        return
    }

    // 2. Consent-checked player or fallback link card
    val domain = remember(link.uri) {
        try { java.net.URI(link.uri).host?.removePrefix("www.") ?: "" } catch (_: Exception) { "" }
    }
    val pref = if (params != null) settings.getExternalEmbedPref(params.source.key) else ExternalEmbedPref.HIDE
    val placeholderColor = MaterialTheme.colorScheme.surfaceContainerHigh

    OutlinedCard(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .combinedClickable(
                onClick = {
                    if (LinkWarningHelper.linkRequiresWarning(link.uri, link.title)) {
                        showWarningDialog = true
                    } else {
                        InAppBrowser.openUrl(context, link.uri, settings.useInAppBrowser)
                    }
                },
                onLongClick = {
                    coroutineScope.launch {
                        shareService.shareUrl(link.uri)
                    }
                },
            ),
    ) {
        Column {
            if (params != null && pref != ExternalEmbedPref.HIDE && !params.isGif) {
                ExternalEmbedPlayer(
                    params = params,
                    thumb = link.thumb,
                    settings = settings,
                )
            } else if (!link.thumb.isNullOrBlank()) {
                AsyncImage(
                    model = link.thumb,
                    contentDescription = null,
                    placeholder = remember(placeholderColor) {
                        ColorPainter(placeholderColor)
                    },
                    error = remember(placeholderColor) {
                        ColorPainter(placeholderColor)
                    },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.91f)
                        .background(placeholderColor),
                )
            }

            if (params?.hideDetails != true) {
                Column(modifier = Modifier.padding(14.dp)) {
                    if (domain.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = CatbirdIcons.globe,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = accentTextColor(),
                            )
                            Text(
                                text = domain,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = accentTextColor(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (link.title.isNotBlank()) {
                        Text(
                            text = link.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    if (link.description.isNotBlank()) {
                        Text(
                            text = link.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoEmbed(
    video: FeedEmbed.Video,
    postUri: String,
    modifier: Modifier = Modifier,
) {
    FeedVideoEmbed(
        video = video,
        postUri = postUri,
        modifier = modifier.fillMaxWidth(),
    )
}

/** Extracts a display domain (host without leading www.) from a URL. */
private fun extractDomain(uri: String): String = try {
    java.net.URI(uri).host?.removePrefix("www.") ?: ""
} catch (_: Exception) {
    ""
}

internal fun formatRelativeTime(isoTimestamp: String): String {
    if (isoTimestamp.isBlank()) return ""
    if (isoTimestamp.length < 10 || isoTimestamp[4] != '-') return isoTimestamp
    return try {
        val instant = Instant.parse(isoTimestamp)
        val duration = Duration.between(instant, Instant.now())
        val seconds = duration.seconds.coerceAtLeast(0)
        when {
            seconds < 60 -> "${seconds}s"
            seconds < 3600 -> "${seconds / 60}m"
            seconds < 86400 -> "${seconds / 3600}h"
            seconds < 604800 -> "${seconds / 86400}d"
            else -> "${seconds / 604800}w"
        }
    } catch (_: Exception) {
        isoTimestamp
    }
}

private fun formatCount(count: Int): String = when {
    count < 1000 -> count.toString()
    count < 10_000 -> String.format(java.util.Locale.US, "%.1fK", count / 1000.0).replace(".0K", "K")
    count < 1_000_000 -> "${count / 1000}K"
    else -> String.format(java.util.Locale.US, "%.1fM", count / 1_000_000.0).replace(".0M", "M")
}
