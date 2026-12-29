package blue.catbird.feature.notifications

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationType
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.theme.LocalUiPreferences
import blue.catbird.ui.components.AuthorNameWithBadge
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.FollowActionButton
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.rememberHighlightedPostText
import blue.catbird.ui.components.toPostCardData
import java.time.Duration
import java.time.Instant

internal fun NotificationItem.targetPostUri(): String? =
    when (type) {
        NotificationType.REPLY,
        NotificationType.MENTION,
        NotificationType.QUOTE,
        -> subjectPost?.uri
        NotificationType.POST_LIKE,
        NotificationType.REPOST,
        NotificationType.LIKE_VIA_REPOST,
        NotificationType.REPOST_VIA_REPOST,
        -> subjectUri ?: subjectPost?.uri ?: primary.reasonSubject
        else -> null
    }

@Composable
fun NotificationFeedRow(
    item: NotificationItem,
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onFeedClick: (String) -> Unit,
    onActivityClick: (List<String>) -> Unit,
    onReplyClick: (String) -> Unit = onPostClick,
    onQuoteClick: (String) -> Unit = onPostClick,
    onRepostToggle: (FeedPost) -> Unit = {},
    onLikeToggle: (FeedPost) -> Unit = {},
    onBookmarkToggle: (FeedPost) -> Unit = {},
    onFollowToggle: (NotificationAuthor) -> Unit = {},
    isSelected: Boolean = false,
    modifier: Modifier = Modifier,
) {
    when (item.type) {
        NotificationType.REPLY,
        NotificationType.MENTION,
        NotificationType.QUOTE,
        -> {
            val post = item.subjectPost
            if (post != null) {
                val cardData = remember(post) { post.toPostCardData() }
                val isUnread = item.isUnread
                val rowBackground =
                    when {
                        isSelected -> MaterialTheme.colorScheme.secondaryContainer
                        isUnread -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.18f)
                        else -> Color.Transparent
                    }
                val selectionModifier =
                    if (isSelected) {
                        Modifier
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(rowBackground)
                            .semantics { selected = true }
                    } else {
                        Modifier.background(rowBackground)
                    }
                val (icon, iconTint, badgeContainerColor) = getNotificationBadgeStyle(item.type)

                Column(
                    modifier =
                        modifier
                            .fillMaxWidth()
                            .then(selectionModifier)
                            .semantics {
                                if (isUnread) {
                                    stateDescription = "Unread"
                                }
                            },
                ) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(28.dp)
                                    .background(badgeContainerColor, RoundedCornerShape(8.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = iconTint,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Text(
                            text = buildHeadlineText(item),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (isUnread) {
                            Box(
                                modifier =
                                    Modifier
                                        .size(8.dp)
                                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                                        .testTag("notification_unread_dot"),
                            )
                        }
                        Text(
                            text = formatRelativeTime(item.primary.indexedAt),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    PostCard(
                        post = post,
                        precomputedCardData = cardData,
                        onPostClick = { onPostClick(post.uri) },
                        onAuthorClick = { onAuthorClick(post.author.did) },
                        onReplyClick = { onReplyClick(post.uri) },
                        onRepostClick = { onRepostToggle(post) },
                        onQuoteClick = { onQuoteClick(post.uri) },
                        onQuotePostClick = onPostClick,
                        onLikeClick = { onLikeToggle(post) },
                        onBookmark = { onBookmarkToggle(post) },
                        showDivider = false,
                    )
                }
            }
        }

        NotificationType.POST_LIKE,
        NotificationType.FEEDGEN_LIKE,
        NotificationType.REPOST,
        NotificationType.FOLLOW,
        NotificationType.STARTERPACK_JOINED,
        NotificationType.VERIFIED,
        NotificationType.UNVERIFIED,
        NotificationType.LIKE_VIA_REPOST,
        NotificationType.REPOST_VIA_REPOST,
        NotificationType.SUBSCRIBED_POST,
        -> {
            AggregatedNotificationRow(
                item = item,
                isSelected = isSelected,
                onClick = {
                    when (item.type) {
                        NotificationType.POST_LIKE,
                        NotificationType.REPOST,
                        NotificationType.LIKE_VIA_REPOST,
                        NotificationType.REPOST_VIA_REPOST,
                        -> {
                            item.targetPostUri()?.let { onPostClick(it) }
                        }
                        NotificationType.FEEDGEN_LIKE -> {
                            item.subjectUri?.let { onFeedClick(it) }
                        }
                        NotificationType.FOLLOW,
                        NotificationType.STARTERPACK_JOINED,
                        NotificationType.VERIFIED,
                        NotificationType.UNVERIFIED,
                        -> {
                            onAuthorClick(item.primary.author.did)
                        }
                        NotificationType.SUBSCRIBED_POST -> {
                            val uris = (listOf(item.primary.uri) + item.additional.map { it.uri }).take(25)
                            onActivityClick(uris)
                        }
                        else -> {}
                    }
                },
                onAuthorClick = onAuthorClick,
                onFollowToggle = onFollowToggle,
                modifier = modifier,
            )
        }

        NotificationType.UNKNOWN -> {}
    }
}

@Composable
private fun AggregatedNotificationRow(
    item: NotificationItem,
    onClick: () -> Unit,
    onAuthorClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    onFollowToggle: (NotificationAuthor) -> Unit = {},
    isSelected: Boolean = false,
) {
    var isExpanded by rememberSaveable(item.key) { mutableStateOf(false) }

    val isUnread = item.isUnread
    val rowBackground =
        when {
            isSelected -> MaterialTheme.colorScheme.secondaryContainer
            isUnread -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.18f)
            else -> Color.Transparent
        }

    val (icon, iconTint, badgeContainerColor) = getNotificationBadgeStyle(item.type)

    val containerModifier =
        if (isSelected) {
            modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(rowBackground)
                .semantics {
                    selected = true
                    if (isUnread) {
                        stateDescription = "Unread"
                    }
                }.clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 12.dp)
        } else {
            modifier
                .fillMaxWidth()
                .background(rowBackground)
                .semantics {
                    if (isUnread) {
                        stateDescription = "Unread"
                    }
                }.clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        }

    Column(
        modifier = containerModifier,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            // Expressive tonal squircle icon badge
            Box(
                modifier =
                    Modifier
                        .size(36.dp)
                        .background(badgeContainerColor, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp),
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Body column
            Column(modifier = Modifier.weight(1f)) {
                val authors = item.authors
                val group = authors.size > 1
                val authorLabel =
                    if (group) {
                        pluralStringResource(
                            if (isExpanded) R.plurals.notification_people_hide else R.plurals.notification_people_show,
                            authors.size,
                            authors.size,
                        )
                    } else {
                        val author = item.primary.author
                        stringResource(R.string.notification_people_profile, author.nameOrHandle)
                    }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier =
                            Modifier
                                .weight(1f)
                                .clickable(role = Role.Button) {
                                    if (group) isExpanded = !isExpanded else onAuthorClick(item.primary.author.did)
                                }.semantics { contentDescription = authorLabel }
                                .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.clearAndSetSemantics {},
                            horizontalArrangement = Arrangement.spacedBy((-6).dp),
                        ) {
                            authors.take(3).forEach { author ->
                                NotificationAvatar(
                                    author = author,
                                    size = 32.dp,
                                    modifier = Modifier.border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape),
                                )
                            }
                        }
                        if (authors.size > 3) {
                            Text(
                                text = "+${authors.size - 3}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                        }
                        if (group) {
                            Icon(
                                imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    if (isUnread) {
                        Box(
                            modifier =
                                Modifier
                                    .padding(end = 6.dp)
                                    .size(8.dp)
                                    .background(MaterialTheme.colorScheme.primary, CircleShape)
                                    .testTag("notification_unread_dot"),
                        )
                    }

                    Text(
                        text = formatRelativeTime(item.primary.indexedAt),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Expanded author list
                AnimatedVisibility(
                    visible = group && isExpanded,
                    enter =
                        if (LocalAccessibilityPreferences.current.reduceMotion) {
                            EnterTransition.None
                        } else {
                            expandVertically(
                                animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                            )
                        },
                    exit =
                        if (LocalAccessibilityPreferences.current.reduceMotion) {
                            ExitTransition.None
                        } else {
                            shrinkVertically(
                                animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                            )
                        },
                ) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp, bottom = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val showPersonFollowAction = item.type == NotificationType.FOLLOW
                        authors.forEach { author ->
                            NotificationPerson(
                                author = author,
                                onAuthorClick = onAuthorClick,
                                showFollowButton = showPersonFollowAction,
                                onFollowToggle = { onFollowToggle(author) },
                            )
                        }
                        HorizontalDivider()
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Headline text (with inline follow-back button for single non-follow-back follows)
                val headline = buildHeadlineText(item)
                val headlineColor =
                    if (isSelected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                val headlineFontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                val showSingleFollowAction =
                    item.type == NotificationType.FOLLOW && authors.size == 1 && !item.isFollowBack
                if (showSingleFollowAction) {
                    val primaryAuthor = item.primary.author
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val stackAction = maxWidth < 260.dp * LocalDensity.current.fontScale
                        if (stackAction) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = headline,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = headlineFontWeight,
                                    color = headlineColor,
                                )
                                Row(modifier = Modifier.align(Alignment.End)) {
                                    FollowActionButton(
                                        isFollowing = primaryAuthor.isFollowedByViewer,
                                        isFollowedBy = true,
                                        onToggleFollow = { onFollowToggle(primaryAuthor) },
                                    )
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = headline,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = headlineFontWeight,
                                    color = headlineColor,
                                    modifier = Modifier.weight(1f),
                                )
                                FollowActionButton(
                                    isFollowing = primaryAuthor.isFollowedByViewer,
                                    isFollowedBy = true,
                                    onToggleFollow = { onFollowToggle(primaryAuthor) },
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = headlineFontWeight,
                        color = headlineColor,
                    )
                }

                // Subject post preview if present (text or media/embed fallback)
                item.subjectPost?.let { post ->
                    val previewSnippet =
                        post.text.takeIf { it.isNotBlank() }
                            ?: when (val embed = post.embed) {
                                is FeedEmbed.Images -> {
                                    val count = embed.images.size
                                    val label = if (count == 1) "Photo" else "$count photos"
                                    val firstAlt =
                                        embed.images
                                            .firstOrNull()
                                            ?.alt
                                            ?.takeIf { it.isNotBlank() }
                                    if (firstAlt != null) "📷 $label · $firstAlt" else "📷 $label"
                                }
                                is FeedEmbed.Video -> {
                                    val alt = embed.alt?.takeIf { it.isNotBlank() }
                                    if (alt != null) "🎬 Video · $alt" else "🎬 Video"
                                }
                                is FeedEmbed.External -> {
                                    "🔗 ${embed.link.title.ifBlank { embed.link.uri }}"
                                }
                                is FeedEmbed.Record -> {
                                    val quoteText = embed.post.text.takeIf { it.isNotBlank() }
                                    if (quoteText != null) {
                                        "💬 @${embed.post.author.handle}: $quoteText"
                                    } else {
                                        "💬 Quoted @${embed.post.author.handle}"
                                    }
                                }
                                is FeedEmbed.RecordWithMedia -> {
                                    "📷 Quoted @${embed.post.author.handle}"
                                }
                                else -> null
                            }
                    if (!previewSnippet.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = rememberHighlightedPostText(previewSnippet),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

private val NotificationAuthor.nameOrHandle: String
    get() = displayName?.trim()?.takeIf { it.isNotEmpty() } ?: handle

@Composable
private fun NotificationAvatar(
    author: NotificationAuthor,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    // The monogram sets its own font size. A body line height can push it outside the circle at 200%.
    CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(lineHeight = TextUnit.Unspecified)) {
        AvatarImage(avatarUrl = author.avatarUrl, displayName = author.nameOrHandle, modifier = modifier, size = size)
    }
}

@Composable
private fun NotificationPerson(
    author: NotificationAuthor,
    onAuthorClick: (String) -> Unit,
    showFollowButton: Boolean = false,
    onFollowToggle: () -> Unit = {},
) {
    if (!showFollowButton) {
        NotificationPersonIdentity(
            author = author,
            onAuthorClick = onAuthorClick,
            modifier = Modifier.fillMaxWidth(),
        )
        return
    }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val stackAction = maxWidth < 260.dp * LocalDensity.current.fontScale
        if (stackAction) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NotificationPersonIdentity(
                    author = author,
                    onAuthorClick = onAuthorClick,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(modifier = Modifier.align(Alignment.End)) {
                    FollowActionButton(
                        isFollowing = author.isFollowedByViewer,
                        isFollowedBy = true,
                        onToggleFollow = onFollowToggle,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NotificationPersonIdentity(
                    author = author,
                    onAuthorClick = onAuthorClick,
                    modifier = Modifier.weight(1f),
                )
                FollowActionButton(
                    isFollowing = author.isFollowedByViewer,
                    isFollowedBy = true,
                    onToggleFollow = onFollowToggle,
                )
            }
        }
    }
}

@Composable
private fun NotificationPersonIdentity(
    author: NotificationAuthor,
    onAuthorClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val name = author.nameOrHandle
    val handle = "@${author.handle}"
    Row(
        modifier =
            modifier
                .clickable(role = Role.Button) { onAuthorClick(author.did) }
                .heightIn(min = 48.dp)
                .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // AvatarImage supplies its own description even when passed null. Let the profile text speak once.
        Box(Modifier.clearAndSetSemantics {}) {
            NotificationAvatar(author = author, size = 24.dp)
        }
        Column(modifier = Modifier.weight(1f)) {
            val hasDistinctName = !name.removePrefix("@").equals(author.handle, ignoreCase = true)
            if (hasDistinctName) {
                AuthorNameWithBadge(
                    displayName = name,
                    verification = author.verification,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    badgeSize = 15.dp,
                )
                Text(
                    text = handle,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                    textAlign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                AuthorNameWithBadge(
                    displayName = handle,
                    verification = author.verification,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                    color = MaterialTheme.colorScheme.onSurface,
                    badgeSize = 15.dp,
                )
            }
        }
    }
}

@Composable
private fun getNotificationBadgeStyle(type: NotificationType): Triple<ImageVector, Color, Color> {
    val isHighContrast =
        LocalUiPreferences.current.increaseContrast ||
            LocalAccessibilityPreferences.current.systemContrast > 0f
    val (ink, container) = getNotificationBadgeColors(type, isHighContrast)
    return Triple(getNotificationBadgeIcon(type), ink, container)
}

private fun getNotificationBadgeIcon(type: NotificationType): ImageVector =
    when (type) {
        NotificationType.POST_LIKE,
        NotificationType.LIKE_VIA_REPOST,
        -> Icons.Filled.Favorite
        NotificationType.FEEDGEN_LIKE -> Icons.Filled.AutoAwesome
        NotificationType.REPOST,
        NotificationType.REPOST_VIA_REPOST,
        -> Icons.Filled.Repeat
        NotificationType.FOLLOW -> Icons.Filled.PersonAdd
        NotificationType.MENTION -> Icons.Filled.AlternateEmail
        NotificationType.REPLY,
        NotificationType.UNKNOWN,
        -> Icons.Filled.ChatBubbleOutline
        NotificationType.QUOTE -> Icons.Filled.FormatQuote
        NotificationType.STARTERPACK_JOINED -> Icons.Filled.Category
        NotificationType.VERIFIED -> Icons.Filled.CheckCircle
        NotificationType.UNVERIFIED -> Icons.Filled.RemoveCircleOutline
        NotificationType.SUBSCRIBED_POST -> Icons.Filled.NotificationsActive
    }

@Composable
private fun getNotificationBadgeColors(
    type: NotificationType,
    isHighContrast: Boolean,
): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    val semanticColors = LocalCatbirdSemanticColors.current

    fun semanticPair(tint: Color): Pair<Color, Color> =
        tint to if (isHighContrast) scheme.surfaceContainerHighest else tint.copy(alpha = 0.14f)

    return when (type) {
        NotificationType.POST_LIKE,
        NotificationType.LIKE_VIA_REPOST,
        -> semanticPair(semanticColors.like)
        NotificationType.FEEDGEN_LIKE,
        NotificationType.STARTERPACK_JOINED,
        -> semanticPair(semanticColors.feedBadge)
        NotificationType.REPOST,
        NotificationType.REPOST_VIA_REPOST,
        -> semanticPair(semanticColors.repost)
        NotificationType.UNVERIFIED,
        NotificationType.UNKNOWN,
        -> scheme.onSurfaceVariant to scheme.surfaceContainerHigh
        else -> scheme.onPrimaryContainer to scheme.primaryContainer
    }
}

private fun buildHeadlineText(item: NotificationItem) =
    buildAnnotatedString {
        val authors = item.authors
        val firstAuthor = authors.firstOrNull()
        val firstName = firstAuthor?.nameOrHandle ?: "Someone"

        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
            append(firstName)
        }

        if (authors.size > 1) {
            val extra = authors.size - 1
            append(" and $extra other${if (extra > 1) "s" else ""}")
        }

        when (item.type) {
            NotificationType.POST_LIKE -> append(" liked your post")
            NotificationType.FEEDGEN_LIKE -> append(" liked your custom feed")
            NotificationType.REPOST -> append(" reposted your post")
            NotificationType.LIKE_VIA_REPOST -> append(" liked your repost")
            NotificationType.REPOST_VIA_REPOST -> append(" reposted your repost")
            NotificationType.FOLLOW -> {
                if (item.isFollowBack) {
                    append(" followed you back")
                } else if (item.subjectStarterPackName != null) {
                    append(" followed you via starter pack ${item.subjectStarterPackName}")
                } else {
                    append(" followed you")
                }
            }
            NotificationType.STARTERPACK_JOINED -> {
                val packName = item.subjectStarterPackName
                if (packName != null) {
                    append(" signed up with your starter pack $packName")
                } else {
                    append(" signed up with your starter pack")
                }
            }
            NotificationType.VERIFIED -> append(" verified you")
            NotificationType.UNVERIFIED -> append(" removed verification")
            NotificationType.SUBSCRIBED_POST -> append(" posted new updates")
            NotificationType.REPLY -> append(" replied to your post")
            NotificationType.MENTION -> append(" mentioned you")
            NotificationType.QUOTE -> append(" quoted your post")
            NotificationType.UNKNOWN -> append(" interacted with you")
        }
    }

private fun formatRelativeTime(dateStr: String): String {
    return try {
        val instant = Instant.parse(dateStr)
        val now = Instant.now()
        val duration = Duration.between(instant, now)
        when {
            duration.toMinutes() < 1 -> "now"
            duration.toMinutes() < 60 -> "${duration.toMinutes()}m"
            duration.toHours() < 24 -> "${duration.toHours()}h"
            duration.toDays() < 7 -> "${duration.toDays()}d"
            else -> "${duration.toDays() / 7}w"
        }
    } catch (_: Exception) {
        ""
    }
}
