package blue.catbird.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.settings.ExternalEmbedPref
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.model.ExternalLink
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedImage
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedReason
import blue.catbird.domain.model.LiveStatus
import blue.catbird.domain.model.QuotePost
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.domain.model.VerificationState
import blue.catbird.domain.model.adjustDisplayCount
import blue.catbird.feature.profile.live.LiveStatusDialog
import blue.catbird.services.media.MediaShareService
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.theme.PostSpacing
import blue.catbird.theme.accentTextColor
import blue.catbird.ui.adaptive.rememberResponsiveSingleImageMaxHeight
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback
import blue.catbird.ui.embed.ExternalEmbedPlayer
import blue.catbird.ui.icons.CatbirdIcons
import blue.catbird.ui.lightbox.LightboxImage
import blue.catbird.ui.lightbox.LightboxPrefetcher
import blue.catbird.ui.lightbox.LightboxRequest
import blue.catbird.ui.lightbox.LocalLightboxController
import blue.catbird.ui.lightbox.lightboxSharedBounds
import blue.catbird.ui.lightbox.lightboxSharedElementKey
import blue.catbird.ui.moderation.ModeratedPostContent
import blue.catbird.ui.richtext.HashtagUtils
import blue.catbird.ui.richtext.LocalRichTextAuthorHandle
import blue.catbird.ui.richtext.LocalRichTextLinkHandler
import blue.catbird.ui.richtext.RichLinkTarget
import blue.catbird.ui.richtext.RichTextSpans
import blue.catbird.ui.richtext.buildRichText
import blue.catbird.ui.video.FeedVideoEmbed
import blue.catbird.ui.video.GifEmbedPlayer
import blue.catbird.util.InAppBrowser
import blue.catbird.util.LinkWarningHelper
import blue.catbird.util.embed.EmbedPlayerParser
import blue.catbird.util.embed.parseAltFromGifDescription
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.launch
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
    val createdAt: String? = null,
    val moderationListUi: ModerationUi? = null,
    val moderationMediaUi: ModerationUi? = null,
    val verification: VerificationState? = null,
    val authorLiveStatus: LiveStatus? = null,
    /**
     * Whether both the original post and its author are known to be publicly visible
     * (no active `!no-unauthenticated` label). `null` indicates unknown visibility, which
     * suppresses external actions such as opening Google Translate.
     */
    val isPubliclyVisible: Boolean? = null,
) {
    val uri: String get() = postUri
}

fun buildPostA11yDescription(
    post: PostCardData,
    timeAgo: String,
    isBookmarked: Boolean,
): String {
    return buildString {
        append("Post by ${post.authorName}, @${post.authorHandle}, $timeAgo. ")
        // The moderated sticker owns its verified description or fallback, including after reveal.
        val caption = post.embed.authoredCaption(post.text, post.facets)
        if (caption.isNotBlank()) {
            append("$caption. ")
        }
        post.embed?.takeUnless { post.moderationMediaUi?.let { it.blur || it.filter } == true }?.let { embed ->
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
                is FeedEmbed.LinkedRecord -> append("${embed.label}: ${embed.title}. ")
                is FeedEmbed.RecordWithMedia -> {
                    append("Quoting post with media. ")
                }
                is FeedEmbed.Sticker -> Unit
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

private val FACET_HIGHLIGHT_REGEX =
    Regex(
        """(?<![\p{L}\p{M}\p{N}_@])(@[a-zA-Z0-9._-]+|#[\p{L}\p{M}\p{N}_]+|https?://\S+|\b[a-zA-Z0-9-]{2,}(?:\.[a-zA-Z0-9-]+)*\.[a-z]{2,12}(?:[/?#]\S*)?)""",
    )

private val NON_DOMAIN_ABBREVIATIONS =
    setOf(
        "e.g",
        "i.e",
        "etc",
        "vs",
        "fig",
        "dr",
        "mr",
        "mrs",
        "ms",
        "jr",
        "sr",
        "st",
        "inc",
        "ltd",
    )

private const val TRAILING_PUNCTUATION = ".,!?;:'\"’”)]}>"

enum class HighlightKind { URL, MENTION, HASHTAG }

/** A highlightable token in plain text: [start] inclusive, [end] exclusive. */
data class HighlightToken(
    val start: Int,
    val end: Int,
    val kind: HighlightKind,
    val text: String,
)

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

        val kind =
            when {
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
    val authorHandle = HashtagUtils.normalizeAuthorHandle(LocalRichTextAuthorHandle.current)
    val spans = remember(text, facets) { RichTextSpans.build(text, facets) }
    return remember(text, spans, accentColor, highlightStyle, handler, authorHandle) {
        buildRichText(
            text = text,
            spans = spans,
            style = highlightStyle ?: SpanStyle(color = accentColor, fontWeight = FontWeight.Medium),
            onClick =
                handler?.let { h ->
                    { target ->
                        val enriched =
                            if (target is RichLinkTarget.Hashtag && target.authorHandle == null && authorHandle != null) {
                                target.copy(authorHandle = authorHandle)
                            } else {
                                target
                            }
                        h.onLinkClick(enriched)
                    }
                },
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
    hasContext: Boolean = false,
    stateDescription: String? = null,
) {
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showLiveDialog by remember(post.postUri, post.authorDid, post.authorLiveStatus) { mutableStateOf(false) }
    val resolvedLiveStatus =
        rememberAvatarLiveStatus(
            actorDid = post.authorDid,
            status = post.authorLiveStatus,
            filtered = post.moderationListUi?.filter == true,
        )
    val context = LocalContext.current
    val shareScope = rememberCoroutineScope()
    val postActionController = LocalPostActionController.current
    val effectiveOverflowClick: (() -> Unit)? =
        onOverflowClick ?: if (postActionController != null && post.postUri.isNotBlank()) {
            {
                postActionController.openMenu(
                    PostMenuRequest(
                        target = post.toPostMenuTarget(),
                        onShowMore = onShowMoreClick,
                        onShowLess = onShowLessClick,
                    ),
                )
            }
        } else {
            null
        }
    val effectiveShareClick: (() -> Unit)? =
        onShareClick ?: if (postActionController != null && post.postUri.isNotBlank()) {
            { postActionController.openShare(post.toPostMenuTarget()) }
        } else {
            null
        }
    val hapticController = rememberHapticFeedbackController()
    val feedback = rememberCatbirdFeedback()
    val view = LocalView.current
    val timeAgo = post.formattedTimeAgo
    val a11yDescription =
        remember(post, timeAgo, isBookmarked) {
            buildPostA11yDescription(post, timeAgo, isBookmarked)
        }
    val bookmarkIcon = if (isBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder
    val cardInteractionSource = remember { MutableInteractionSource() }
    val isCardPressed by cardInteractionSource.collectIsPressedAsState()
    val cardScale by animateFloatAsState(
        targetValue = if (isCardPressed) 0.99f else 1f,
        animationSpec = CatbirdMotion.spatialFast(),
        label = "post_card_press_scale",
    )

    val topInset = if (hasContext) PostSpacing.ContextGap else PostSpacing.Top
    if (showLiveDialog && resolvedLiveStatus.isActive && resolvedLiveStatus.status != null) {
        LiveStatusDialog(
            displayName = post.authorName,
            handle = post.authorHandle,
            avatarUrl = post.authorAvatarUrl,
            status = resolvedLiveStatus.status,
            onWatch = { streamUri ->
                showLiveDialog = false
                InAppBrowser.openUrl(context, streamUri, PostCardServicesCache.settings(context).useInAppBrowser)
            },
            onOpenProfile = {
                showLiveDialog = false
                onAuthorClick()
            },
            onDismiss = { showLiveDialog = false },
        )
    }
    ModeratedPostColumn(post, modifier) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .testTag("post_card")
                    .semantics(mergeDescendants = true) {
                        contentDescription = a11yDescription
                        if (stateDescription != null) {
                            this.stateDescription = stateDescription
                        }
                        customActions =
                            listOfNotNull(
                                if (!post.viewerReplyDisabled) {
                                    CustomAccessibilityAction(
                                        label = "Reply to ${post.authorName}",
                                        action = {
                                            hapticController.performTap()
                                            onReplyClick()
                                            true
                                        },
                                    )
                                } else {
                                    null
                                },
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
                                    },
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
                                    },
                                ),
                                if (!post.viewerEmbeddingDisabled) {
                                    CustomAccessibilityAction(
                                        label = "Quote post",
                                        action = {
                                            hapticController.performTap()
                                            onQuoteClick()
                                            true
                                        },
                                    )
                                } else {
                                    null
                                },
                                onBookmarkClick?.let { bookmarkAction ->
                                    CustomAccessibilityAction(
                                        label = if (isBookmarked) "Remove bookmark" else "Bookmark post",
                                        action = {
                                            hapticController.performTap()
                                            bookmarkAction()
                                            true
                                        },
                                    )
                                },
                                effectiveShareClick?.let { shareAction ->
                                    CustomAccessibilityAction(
                                        label = "Share post",
                                        action = {
                                            hapticController.performTap()
                                            shareAction()
                                            true
                                        },
                                    )
                                },
                                CustomAccessibilityAction(
                                    label = "View profile of ${post.authorName}",
                                    action = {
                                        onAuthorClick()
                                        true
                                    },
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
                                    },
                                ),
                            )
                    }.graphicsLayer {
                        scaleX = cardScale
                        scaleY = cardScale
                    }.clickable(
                        interactionSource = cardInteractionSource,
                        indication = null,
                        onClick = onPostClick,
                    ).padding(
                        start = PostSpacing.Margin,
                        end = PostSpacing.Margin,
                        top = topInset,
                        bottom = PostSpacing.Bottom,
                    ),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(PostSpacing.AvatarGap),
            ) {
                val connectorColor = MaterialTheme.colorScheme.outlineVariant
                Box(contentAlignment = Alignment.TopCenter) {
                    if (threadConnectorAbove) {
                        // Continue the connector through the post inset to the visible avatar.
                        Box(
                            modifier =
                                Modifier
                                    .align(Alignment.TopCenter)
                                    .offset(y = -topInset)
                                    .width(PostSpacing.ConnectorWidth)
                                    .height(topInset + PostSpacing.AvatarInset)
                                    .background(connectorColor),
                        )
                    }
                    LiveAvatar(
                        avatarUrl = post.authorAvatarUrl,
                        sizeDp = PostSpacing.Avatar,
                        isLive = resolvedLiveStatus.isActive,
                        displayName = post.authorName,
                        onClick = {
                            if (resolvedLiveStatus.isActive) {
                                showLiveDialog = true
                            } else {
                                onAuthorClick()
                            }
                        },
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    // M3 Expressive two-tier author header with top-right overflow button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val largeText = LocalDensity.current.fontScale > 1.3f
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                itemVerticalAlignment = Alignment.CenterVertically,
                            ) {
                                AuthorNameWithBadge(
                                    displayName = post.authorName,
                                    verification = post.verification,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = if (largeText) 3 else 1,
                                    badgeSize = 16.dp,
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
                                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (largeText) 2 else 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Box {
                            IconButton(
                                modifier = Modifier.size(48.dp),
                                onClick = {
                                    if (effectiveOverflowClick != null) {
                                        effectiveOverflowClick.invoke()
                                    } else {
                                        showOverflowMenu = true
                                    }
                                },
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
                                            text = { Text(stringResource(R.string.feed_show_more_like_this)) },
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
                                            text = { Text(stringResource(R.string.feed_show_less_like_this)) },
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
                                                    imageVector = bookmarkIcon,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            },
                                            text = {
                                                Text(
                                                    if (isBookmarked) {
                                                        stringResource(
                                                            R.string.feed_remove_bookmark,
                                                        )
                                                    } else {
                                                        stringResource(R.string.feed_bookmark)
                                                    },
                                                )
                                            },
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
                                            text = { Text(stringResource(R.string.feed_copy_post_text)) },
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
                                            text = { Text(stringResource(R.string.feed_mute_author)) },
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
                                            text = { Text(stringResource(R.string.feed_block_author)) },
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
                                                    text = stringResource(R.string.feed_report_post),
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
                }
            }

            Column(modifier = Modifier.postBodyInset(MaterialTheme.typography.bodyLarge.fontSize)) {
                // Post body with facet highlighting (@mentions, #hashtags, links)
                val caption = post.embed.authoredCaption(post.text, post.facets)
                if (caption.isNotBlank()) {
                    CompositionLocalProvider(
                        LocalRichTextAuthorHandle provides HashtagUtils.normalizeAuthorHandle(post.authorHandle),
                    ) {
                        BluemojiPostText(
                            text = caption,
                            facets = post.facets,
                            postUri = post.postUri,
                            mediaUi = post.moderationMediaUi,
                            style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    if (postActionController != null && post.postUri.isNotBlank()) {
                        val translationService = postActionController.translationService
                        val translationFlow =
                            remember(translationService, post.postUri) {
                                translationService.observeState(post.postUri)
                            }
                        val translationState by translationFlow.collectAsStateWithLifecycle(
                            initialValue = translationService.currentState(post.postUri),
                        )
                        val externalUrlOpener = LocalExternalUrlOpener.current
                        val translatableText =
                            resolveGoogleTranslateSourceText(
                                primaryText = post.text,
                                fallbackCaption = caption,
                                isPubliclyVisible = post.isPubliclyVisible,
                            )
                        InlinePostTranslation(
                            state = translationState,
                            onHide = { translationService.clear(post.postUri) },
                            onRetry = { postActionController.translate(post.toPostMenuTarget()) },
                            onOpenGoogleTranslate =
                                translatableText?.let { sourceText ->
                                    {
                                        val url = translationService.googleTranslateUrl(sourceText)
                                        if (externalUrlOpener != null) {
                                            externalUrlOpener(url)
                                        } else {
                                            InAppBrowser.openUrl(
                                                context,
                                                url,
                                                PostCardServicesCache.settings(context).useInAppBrowser,
                                            )
                                        }
                                    }
                                },
                        )
                    }
                }

                // Media + quote embeds
                if (post.embed != null) {
                    ModeratedPostContent(post.postUri, post.moderationMediaUi?.takeUnless { it == post.moderationListUi }) {
                        PostEmbed(
                            embed = post.embed,
                            postUri = post.postUri,
                            caption = caption,
                            createdAt = post.createdAt,
                            onQuotePostClick = onQuotePostClick,
                            modifier = Modifier.padding(top = embedTopGap(post.embed, caption)),
                        )
                    }
                }
            }

            // Actions always use the entire width between post margins.
            PostActionRow(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = PostSpacing.ActionsGap),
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
                                text = {
                                    Text(
                                        if (isReposted) stringResource(R.string.feed_undo_repost) else stringResource(R.string.feed_repost),
                                    )
                                },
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
                                text = { Text(stringResource(R.string.feed_quote)) },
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
                val (likeIcon, likeColor) =
                    if (isLiked) {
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
                val bookmarkColor = if (isBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                ActionButton(
                    icon = bookmarkIcon,
                    count = 0,
                    contentDescription = if (isBookmarked) "Remove bookmark" else "Bookmark",
                    tint = bookmarkColor,
                    activeContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    isActive = isBookmarked,
                    enabled = onBookmarkClick != null,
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

        if (showDivider) {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                thickness = PostSpacing.Divider,
            )
        }
    }
}

// Compose extends inline link targets beyond short lines. Leave room before the
// tappable quote, including a pixel-rounding allowance. Large text already has room.
@Composable
private fun embedTopGap(
    embed: FeedEmbed,
    caption: String,
): Dp {
    if (embed !is FeedEmbed.Record || caption.isBlank() || LocalRichTextLinkHandler.current == null) return 12.dp
    val lineHeight = MaterialTheme.typography.bodyLarge.lineHeight
    val line = with(LocalDensity.current) { lineHeight.toDp() }
    return maxOf(12.dp, 9.dp + (48.dp - line) / 2)
}

// Keep the body aligned with the author unless that leaves less than 14 em to read.
// Measure the actual card, including split panes, without subcomposing every feed item.
private fun Modifier.postBodyInset(fontSize: TextUnit): Modifier =
    layout { measurable, constraints ->
        val gutter = (PostSpacing.AvatarTarget + PostSpacing.AvatarGap).roundToPx()
        val start = if (constraints.maxWidth - gutter < 14 * fontSize.toPx()) 0 else gutter
        val body = measurable.measure(constraints.offset(horizontal = -start))
        layout(body.width + start, body.height) { body.placeRelative(start, 0) }
    }

@Composable
private fun ModeratedPostColumn(
    post: PostCardData,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    Column(modifier) {
        ModeratedPostContent(post.postUri, post.moderationListUi, content)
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
        viewerReplyDisabled = viewerReplyDisabled,
        viewerEmbeddingDisabled = viewerEmbeddingDisabled,
        createdAt = createdAt,
        moderationListUi = moderationListUi,
        moderationMediaUi = moderationMediaUi,
        facets = facets,
        verification = author.verification,
        authorLiveStatus = author.status,
        isPubliclyVisible = isPubliclyVisibleForExternalTranslation(),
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
    hasContext: Boolean = false,
    stateDescription: String? = null,
) {
    val cardData = precomputedCardData ?: remember(post) { post.toPostCardData() }
    val postActionController = LocalPostActionController.current
    val resolvedOverflow =
        onOverflow ?: if (postActionController != null && post.uri.isNotBlank()) {
            {
                postActionController.openMenu(
                    post = post,
                    onShowMore = onShowMore,
                    onShowLess = onShowLess,
                )
            }
        } else {
            null
        }
    val resolvedShare =
        onShare ?: if (postActionController != null && post.uri.isNotBlank()) {
            { postActionController.openShare(post) }
        } else {
            null
        }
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
        hasContext = hasContext,
        stateDescription = stateDescription,
    )
}

/** "Reposted by …" header shown above a reposted feed row. Opens the reposter's profile. */
@Composable
internal fun RepostHeader(
    repost: FeedReason.Repost,
    onClick: () -> Unit,
) {
    // The label sits at the bottom of its touch target so it stays one context gap above the author.
    Box(
        modifier =
            Modifier
                .padding(start = PostSpacing.ContextStart, end = PostSpacing.Margin)
                .clickable(role = Role.Button, onClickLabel = "View profile", onClick = onClick)
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        contentAlignment = Alignment.BottomStart,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(PostSpacing.ContextGap),
        ) {
            Icon(
                imageVector = CatbirdIcons.repeat2,
                contentDescription = null,
                modifier = Modifier.size(PostSpacing.ContextIcon),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val largeText = LocalDensity.current.fontScale > 1.3f
            Text(
                text = stringResource(R.string.feed_reposted_by, repost.by.displayName ?: repost.by.handle),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (largeText) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

// FlowRow accounts for spacing when breaking lines. Distribute the remaining
// width between targets, preserving a minimum gutter even at large text sizes.
private object PostActionArrangement : Arrangement.Horizontal by Arrangement.SpaceBetween {
    override val spacing = 8.dp
}

@Composable
internal fun PostActionRow(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = PostActionArrangement,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) { content() }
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
        targetValue = if (isPressed) 0.9f else 1f,
        animationSpec = CatbirdMotion.spatialFast(),
        label = "action_button_press_scale",
    )

    val animatedTint by animateColorAsState(
        targetValue = if (enabled) tint else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        animationSpec = CatbirdMotion.effectsFast(),
        label = "action_button_tint",
    )
    val targetBgColor =
        when {
            isActive && activeContainerColor != Color.Transparent -> activeContainerColor
            isPressed -> MaterialTheme.colorScheme.surfaceContainerHigh
            else -> Color.Transparent
        }
    val animatedBgColor by animateColorAsState(
        targetValue = targetBgColor,
        animationSpec = CatbirdMotion.effectsFast(),
        label = "action_button_bg",
    )

    Box(
        modifier =
            Modifier
                .semantics(mergeDescendants = true) { this.contentDescription = fullDescription }
                .clickable(
                    role = Role.Button,
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled,
                    onClick = onClick,
                ).minimumInteractiveComponentSize(),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier =
                Modifier
                    .graphicsLayer {
                        scaleX = pressScale
                        scaleY = scaleX
                    }.background(animatedBgColor, if (isPressed || isActive) MaterialTheme.shapes.small else CircleShape)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = animatedTint)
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
}

@Composable
fun PostEmbed(
    embed: FeedEmbed?,
    modifier: Modifier = Modifier,
    postUri: String = "",
    onQuotePostClick: (String) -> Unit = NoOpItemAction,
    createdAt: String? = null,
    caption: String = "",
) {
    when (embed) {
        is FeedEmbed.Sticker ->
            BluemojiSticker(
                embed,
                postUri,
                // Keep the fallback text reachable independently of the post's content description.
                modifier.semantics(mergeDescendants = true) {},
                caption = caption,
            )
        is FeedEmbed.Images -> {
            if (embed.images.isNotEmpty()) {
                ImageEmbed(images = embed.images, postUri = postUri, modifier = modifier)
            }
        }
        is FeedEmbed.LinkedRecord -> {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                embed.media?.let { media ->
                    PostEmbed(media, postUri = postUri, createdAt = createdAt, onQuotePostClick = onQuotePostClick)
                }
                LinkedRecordCard(embed)
            }
        }
        is FeedEmbed.External -> ExternalEmbed(link = embed.link, modifier = modifier)
        is FeedEmbed.Video -> VideoEmbed(video = embed, postUri = postUri, createdAt = createdAt, modifier = modifier)
        is FeedEmbed.Record ->
            QuoteEmbedCard(
                quote = embed.post,
                onClick = { onQuotePostClick(embed.post.uri) },
                modifier = modifier,
            )
        // record-with-media: media on top, then the nested quote card below it.
        is FeedEmbed.RecordWithMedia -> {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PostEmbed(embed = embed.media, postUri = postUri, onQuotePostClick = onQuotePostClick, createdAt = createdAt)
                QuoteEmbedCard(
                    quote = embed.post,
                    onClick = { onQuotePostClick(embed.post.uri) },
                )
            }
        }
        else -> Unit
    }
}

@Composable
private fun LinkedRecordCard(record: FeedEmbed.LinkedRecord) {
    val handler = LocalRichTextLinkHandler.current
    OutlinedCard(
        onClick = { handler?.onLinkClick(RichLinkTarget.Url(record.url, record.url)) },
        enabled = handler != null,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(record.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (record.title.isNotBlank()) Text(record.title, style = MaterialTheme.typography.titleSmall)
            if (record.url.startsWith("https://appmosphe.re/")) {
                Text(
                    stringResource(R.string.feed_open_on_appmosphe_re),
                    style = MaterialTheme.typography.labelLarge,
                    color = accentTextColor(),
                )
            }
        }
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
    val placeholder =
        when {
            quote.isNotFound -> "Post not found"
            quote.isBlocked -> "Blocked post"
            quote.isDetached -> "Removed by author"
            else -> null
        }
    if (placeholder != null) {
        OutlinedCard(
            shape = RoundedCornerShape(20.dp),
            colors =
                CardDefaults.outlinedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = modifier.fillMaxWidth(),
        ) {
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
        return
    }

    OutlinedCard(
        shape = RoundedCornerShape(20.dp),
        colors =
            CardDefaults.outlinedCardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            val largeText = LocalDensity.current.fontScale > 1.3f
            QuoteEmbedAuthorRow(quote = quote, largeText = largeText)
            val media = quote.embed
            val caption = media.authoredCaption(quote.text, quote.facets)
            if (caption.isNotBlank()) {
                CompositionLocalProvider(
                    LocalRichTextAuthorHandle provides HashtagUtils.normalizeAuthorHandle(quote.author.handle),
                ) {
                    BluemojiPostText(
                        text = caption,
                        facets = quote.facets,
                        postUri = quote.uri,
                        style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
            if (media is FeedEmbed.Sticker) {
                BluemojiSticker(media, quote.uri, Modifier.padding(top = 8.dp), compact = true, caption = caption)
            } else {
                QuoteMediaThumbnails(embed = media, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun QuoteEmbedAuthorRow(
    quote: QuotePost,
    largeText: Boolean,
) {
    val resolvedLiveStatus =
        rememberAvatarLiveStatus(
            actorDid = quote.author.did,
            status = quote.author.status,
            filtered = false,
        )
    Row(verticalAlignment = if (largeText) Alignment.Top else Alignment.CenterVertically) {
        LiveAvatar(
            avatarUrl = quote.author.avatarUrl,
            sizeDp = 20.dp,
            isLive = resolvedLiveStatus.isActive,
            displayName = quote.author.displayName ?: quote.author.handle,
            showLiveBadge = false,
        )
        FlowRow(
            modifier = Modifier.weight(1f).padding(start = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            val distinctName = quote.author.displayName?.takeIf { it.isNotBlank() && it != quote.author.handle }
            if (distinctName != null) {
                AuthorNameWithBadge(
                    displayName = distinctName,
                    verification = quote.author.verification,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (largeText) 3 else 2,
                    badgeSize = 14.dp,
                )
                Text(
                    text = "@${quote.author.handle}",
                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (largeText) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                AuthorNameWithBadge(
                    displayName = "@${quote.author.handle}",
                    verification = quote.author.verification,
                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (largeText) 2 else 1,
                    badgeSize = 14.dp,
                )
            }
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
                    val request =
                        remember(img.thumb) {
                            ImageRequest
                                .Builder(ctx)
                                .data(img.thumb)
                                .crossfade(true)
                                .build()
                        }
                    AsyncImage(
                        model = request,
                        contentDescription = img.alt.ifBlank { null },
                        placeholder =
                            remember(placeholderColor) {
                                ColorPainter(placeholderColor)
                            },
                        error =
                            remember(placeholderColor) {
                                ColorPainter(placeholderColor)
                            },
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier
                                .size(64.dp)
                                .clip(shape)
                                .background(placeholderColor, shape),
                    )
                }
            }
        }
        is FeedEmbed.Video -> {
            Box(
                modifier =
                    modifier
                        .size(96.dp)
                        .clip(shape)
                        .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                if (!embed.thumbnail.isNullOrBlank()) {
                    val request =
                        remember(embed.thumbnail) {
                            ImageRequest
                                .Builder(ctx)
                                .data(embed.thumbnail)
                                .crossfade(true)
                                .build()
                        }
                    AsyncImage(
                        model = request,
                        contentDescription = embed.alt?.ifBlank { null },
                        placeholder =
                            remember(placeholderColor) {
                                ColorPainter(placeholderColor)
                            },
                        error =
                            remember(placeholderColor) {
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
    postUri: String = "",
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    val ctx = LocalContext.current
    val lightbox = LocalLightboxController.current
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
    val placeholderColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val sourceKey =
        remember(postUri, images) {
            "post:${postUri.ifBlank { images.first().fullsize }}"
        }

    val lightboxImages =
        remember(images) {
            images.map { img ->
                LightboxImage(
                    fullsizeUri = img.fullsize,
                    thumbUri = img.thumb,
                    alt = img.alt.ifBlank { null },
                    aspectRatio = img.aspectRatio,
                )
            }
        }

    if (images.size > 4) {
        GalleryImageStrip(images = images, lightboxImages = lightboxImages, sourceKey = sourceKey, modifier = modifier)
        return
    }
    when (images.size) {
        1 -> {
            val img = images[0]
            val ratio = img.aspectRatio?.takeIf { (w, h) -> w > 0 && h > 0 }?.let { (w, h) -> w.toFloat() / h } ?: (16f / 9f)
            val request =
                remember(img.thumb) {
                    ImageRequest
                        .Builder(ctx)
                        .data(img.thumb)
                        .crossfade(true)
                        .build()
                }
            val maxImageHeight = rememberResponsiveSingleImageMaxHeight()
            val sharedKey = lightboxSharedElementKey(sourceKey, img.fullsize, 0)
            Box(
                modifier =
                    modifier
                        .fillMaxWidth()
                        .heightIn(max = maxImageHeight),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier =
                        Modifier
                            .aspectRatio(ratio.coerceIn(2f / 3f, 3f / 2f), matchHeightConstraintsFirst = true)
                            .lightboxSharedBounds(key = sharedKey, reduceMotion = reduceMotion)
                            .clip(shape)
                            .background(placeholderColor, shape)
                            .clickable(role = Role.Button) {
                                LightboxPrefetcher.prefetch(ctx, images.map { it.fullsize })
                                lightbox.open(LightboxRequest(lightboxImages, 0, sourceKey = sourceKey))
                            },
                ) {
                    AsyncImage(
                        model = request,
                        contentDescription = img.alt.ifBlank { stringResource(R.string.gallery_image_position, 1, 1) },
                        placeholder =
                            remember(placeholderColor) {
                                ColorPainter(placeholderColor)
                            },
                        error =
                            remember(placeholderColor) {
                                ColorPainter(placeholderColor)
                            },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (img.alt.isNotBlank()) {
                        AltBadge(
                            text = img.alt,
                            modifier =
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(6.dp),
                        )
                    }
                }
            }
        }
        else -> {
            // Keep gallery indices stable when Compose skips an unchanged row.
            val rows = images.chunked(2)
            Column(
                modifier = modifier,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for ((rowIndex, row) in rows.withIndex()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((columnIndex, img) in row.withIndex()) {
                            val currentIndex = rowIndex * 2 + columnIndex
                            val sharedKey = lightboxSharedElementKey(sourceKey, img.fullsize, currentIndex)
                            val request =
                                remember(img.thumb) {
                                    ImageRequest
                                        .Builder(ctx)
                                        .data(img.thumb)
                                        .crossfade(true)
                                        .build()
                                }
                            Box(
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .aspectRatio(1f)
                                        .lightboxSharedBounds(key = sharedKey, reduceMotion = reduceMotion)
                                        .clip(shape)
                                        .background(placeholderColor, shape)
                                        .clickable(role = Role.Button) {
                                            LightboxPrefetcher.prefetch(ctx, images.map { it.fullsize })
                                            lightbox.open(LightboxRequest(lightboxImages, currentIndex, sourceKey = sourceKey))
                                        },
                            ) {
                                AsyncImage(
                                    model = request,
                                    contentDescription =
                                        img.alt.ifBlank {
                                            stringResource(R.string.gallery_image_position, currentIndex + 1, images.size)
                                        },
                                    placeholder =
                                        remember(placeholderColor) {
                                            ColorPainter(placeholderColor)
                                        },
                                    error =
                                        remember(placeholderColor) {
                                            ColorPainter(placeholderColor)
                                        },
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                if (img.alt.isNotBlank()) {
                                    AltBadge(
                                        text = img.alt,
                                        modifier =
                                            Modifier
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
    val domain =
        remember(link.uri) {
            try {
                java.net
                    .URI(link.uri)
                    .host
                    ?.removePrefix("www.") ?: ""
            } catch (_: Exception) {
                ""
            }
        }
    val pref = if (params != null) settings.getExternalEmbedPref(params.source.key) else ExternalEmbedPref.HIDE
    val placeholderColor = MaterialTheme.colorScheme.surfaceContainerHigh

    OutlinedCard(
        shape = RoundedCornerShape(20.dp),
        colors =
            CardDefaults.outlinedCardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier =
            modifier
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
                    placeholder =
                        remember(placeholderColor) {
                            ColorPainter(placeholderColor)
                        },
                    error =
                        remember(placeholderColor) {
                            ColorPainter(placeholderColor)
                        },
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(1.91f)
                            .background(placeholderColor),
                )
            }

            if (params?.hideDetails != true) {
                Column(modifier = Modifier.padding(16.dp)) {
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
    createdAt: String?,
    modifier: Modifier = Modifier,
) {
    FeedVideoEmbed(
        video = video,
        postUri = postUri,
        createdAt = createdAt,
        modifier = modifier.fillMaxWidth(),
    )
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

private fun formatCount(count: Int): String =
    when {
        count < 1000 -> count.toString()
        count < 10_000 -> String.format(java.util.Locale.US, "%.1fK", count / 1000.0).replace(".0K", "K")
        count < 1_000_000 -> "${count / 1000}K"
        else -> String.format(java.util.Locale.US, "%.1fM", count / 1_000_000.0).replace(".0M", "M")
    }
