package blue.catbird.feature.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.data.repository.badgeState
import blue.catbird.data.repository.canBeMessaged
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.ResolvedLiveStatus
import blue.catbird.feature.profile.live.LiveStatusDialog
import blue.catbird.feature.profile.verification.VerificationsDialog
import blue.catbird.services.moderation.ModerationContext
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.services.notifications.AutomatedFunnelLabelPolicy
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.ui.components.BlockConfirmDialog
import blue.catbird.ui.components.KnownFollowersRow
import blue.catbird.ui.components.LiveAvatar
import blue.catbird.ui.components.LocalHideVerificationBadges
import blue.catbird.ui.components.VerificationBadge
import blue.catbird.ui.insets.CatbirdWindowInsets
import blue.catbird.ui.lightbox.LightboxImage
import blue.catbird.ui.lightbox.LightboxPrefetcher
import blue.catbird.ui.lightbox.LightboxRequest
import blue.catbird.ui.lightbox.LocalLightboxController
import blue.catbird.ui.lightbox.lightboxSharedBounds
import blue.catbird.ui.lightbox.lightboxSharedElementKey
import blue.catbird.ui.moderation.LabelsAppliedPill
import blue.catbird.ui.moderation.PostAlerts
import coil3.compose.AsyncImage

/** Default cover art for profiles that have not chosen a banner. */
@Composable
private fun DefaultProfileBanner(modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier.clipToBounds().drawWithCache {
            val width = size.width
            val height = size.height
            val ridge =
                Path().apply {
                    moveTo(0f, height * 0.65f)
                    cubicTo(width * 0.22f, height * 0.12f, width * 0.45f, height * 1.25f, width * 0.72f, height * 0.52f)
                    quadraticTo(width * 0.87f, height * 0.12f, width, height * 0.31f)
                    lineTo(width, height)
                    lineTo(0f, height)
                    close()
                }
            val foreground =
                Path().apply {
                    moveTo(0f, height * 0.84f)
                    cubicTo(width * 0.24f, height * 0.27f, width * 0.46f, height * 1.37f, width * 0.81f, height * 0.73f)
                    quadraticTo(width * 0.93f, height * 0.52f, width, height * 0.54f)
                    lineTo(width, height)
                    lineTo(0f, height)
                    close()
                }
            onDrawBehind {
                drawRect(scheme.primaryContainer)
                drawCircle(scheme.secondaryContainer, height * 0.36f, Offset(width * 0.72f, height * 0.38f))
                drawPath(ridge, scheme.tertiary)
                drawPath(foreground, scheme.primary)
            }
        },
    )
}

internal fun canShowProfileMessageButton(
    hasSession: Boolean,
    isBlocked: Boolean,
    isBlockedByThem: Boolean,
    chatAllowIncoming: String?,
    isFollowedBy: Boolean,
): Boolean = hasSession && !isBlocked && !isBlockedByThem && canBeMessaged(chatAllowIncoming, isFollowedBy)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileHeader(
    profile: ProfileDetailed,
    isMe: Boolean,
    hasSession: Boolean,
    moderation: ModerationDecision,
    resolvedLiveStatus: ResolvedLiveStatus,
    suggestedFollows: List<ProfileView>,
    showSuggestedFollows: Boolean,
    hideBadgesPref: Boolean = false,
    showAutomatedFunnelCallout: Boolean = false,
    labelerLikedByViewer: Boolean = false,
    labelerLikeCount: Int = 0,
    isLabelerSubscribed: Boolean = false,
    isStartingChat: Boolean = false,
    canSubscribeToActivity: Boolean = false,
    onFollow: () -> Unit,
    onUnfollow: () -> Unit,
    onUnblock: () -> Unit,
    onEditProfile: () -> Unit,
    onInviteFriends: () -> Unit,
    onMessage: () -> Unit,
    onActivitySubscription: () -> Unit = {},
    onFollowersClick: () -> Unit,
    onFollowingClick: () -> Unit,
    onKnownFollowersClick: () -> Unit,
    onToggleLabelerSubscribe: () -> Unit = {},
    onToggleLabelerLike: () -> Unit = {},
    onShowModerationDetails: () -> Unit,
    onDismissSuggestedFollows: () -> Unit,
    onSuggestedProfileClick: (String) -> Unit,
    onSuggestedProfileToggleFollow: (ProfileView) -> Unit,
    onWatchLiveStream: (String) -> Unit = {},
    onReportLiveStream: () -> Unit = {},
    onMentionClick: (String) -> Unit = {},
    onHashtagClick: (String) -> Unit = {},
    onBack: () -> Unit,
    menu: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showLiveDialog by remember { mutableStateOf(false) }
    var showVerificationDialog by remember { mutableStateOf(false) }
    var showUnblockConfirmDialog by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val lightbox = LocalLightboxController.current
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
    val displayLabel = profile.displayName?.ifBlank { null } ?: profile.handle
    val avatarDescription = stringResource(R.string.profile_avatar_description, displayLabel)
    val bannerDescription = stringResource(R.string.profile_banner_description, displayLabel)
    val avatarSourceKey = "profile-avatar:${profile.did}"
    val bannerSourceKey = "profile-banner:${profile.did}"

    val avatarUi = moderation.ui(ModerationContext.AVATAR)
    val bannerUi = moderation.ui(ModerationContext.BANNER)
    val profileUi = moderation.ui(ModerationContext.PROFILE_VIEW)

    val isBlocked = profile.viewer.blocking != null
    val isBlockedByThem = profile.viewer.blockedBy
    val isBlockingByList = profile.viewer.blockingByList
    val isFollowing = profile.viewer.following != null
    val isFollowedBy = profile.viewer.followedBy != null
    val isLabeler = profile.associated.isLabeler

    val effectiveHideBadges = hideBadgesPref || LocalHideVerificationBadges.current
    val badgeState =
        remember(profile.verification, effectiveHideBadges) {
            badgeState(profile.verification, hideBadges = effectiveHideBadges)
        }

    if (showLiveDialog && resolvedLiveStatus.status != null) {
        LiveStatusDialog(
            profile = profile,
            status = resolvedLiveStatus.status,
            moderation = moderation,
            onWatch = {
                showLiveDialog = false
                onWatchLiveStream(it)
            },
            onOpenProfile = { showLiveDialog = false },
            onReport = {
                showLiveDialog = false
                onReportLiveStream()
            },
            onDismiss = { showLiveDialog = false },
        )
    }

    if (showVerificationDialog) {
        VerificationsDialog(
            profile = profile,
            badgeState = badgeState,
            onDismiss = { showVerificationDialog = false },
            onVerifierClick = { did ->
                showVerificationDialog = false
                onSuggestedProfileClick(did)
            },
        )
    }

    if (showUnblockConfirmDialog) {
        BlockConfirmDialog(
            isBlocked = true,
            onConfirm = {
                showUnblockConfirmDialog = false
                onUnblock()
            },
            onDismiss = { showUnblockConfirmDialog = false },
        )
    }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface),
    ) {
        val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val bannerHeight = 150.dp + statusBarTop
        val headerContainerHeight = 190.dp + statusBarTop

        // Banner + Avatar container
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(headerContainerHeight),
        ) {
            // Banner (3:1 aspect approx, 150dp)
            val bannerUrl = profile.bannerUrl
            val canOpenBanner = !(bannerUi.blur && bannerUi.noOverride) && bannerUrl != null
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(bannerHeight)
                        .then(
                            if (bannerUrl != null) {
                                Modifier.lightboxSharedBounds(
                                    key = lightboxSharedElementKey(bannerSourceKey, bannerUrl, 0),
                                    reduceMotion = reduceMotion,
                                )
                            } else {
                                Modifier
                            },
                        ).clickable(
                            enabled = canOpenBanner,
                            role = Role.Button,
                            onClick = {
                                if (bannerUrl != null) {
                                    LightboxPrefetcher.prefetch(context, listOf(bannerUrl))
                                    lightbox.open(
                                        LightboxRequest(
                                            images =
                                                listOf(
                                                    LightboxImage(
                                                        fullsizeUri = bannerUrl,
                                                        thumbUri = bannerUrl,
                                                        alt = bannerDescription,
                                                    ),
                                                ),
                                            initialIndex = 0,
                                            sourceKey = bannerSourceKey,
                                        ),
                                    )
                                }
                            },
                        ),
            ) {
                if (bannerUrl != null) {
                    AsyncImage(
                        model = bannerUrl,
                        contentDescription = bannerDescription,
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .then(if (bannerUi.blur) Modifier.blur(24.dp) else Modifier),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    DefaultProfileBanner(Modifier.fillMaxSize())
                }

                // Floating back button
                IconButton(
                    onClick = onBack,
                    modifier =
                        Modifier
                            .align(Alignment.TopStart)
                            .windowInsetsPadding(CatbirdWindowInsets.topOverlayInsets())
                            .padding(8.dp)
                            .background(Color.Black.copy(alpha = 0.5f), CircleShape),
                    colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                    )
                }

                // Overflow menu button in top right over banner
                Box(
                    modifier =
                        Modifier
                            .align(Alignment.TopEnd)
                            .windowInsetsPadding(CatbirdWindowInsets.topOverlayInsets())
                            .padding(8.dp)
                            .background(Color.Black.copy(alpha = 0.55f), CircleShape),
                ) {
                    CompositionLocalProvider(LocalContentColor provides Color.White) {
                        menu()
                    }
                }
            }

            // Avatar overlapping banner bottom-left
            val avatarUrl = profile.avatarUrl
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 16.dp),
            ) {
                LiveAvatar(
                    avatarUrl = avatarUrl,
                    sizeDp = 80.dp,
                    isLive = resolvedLiveStatus.isActive,
                    displayName = displayLabel,
                    isLabeler = isLabeler,
                    showSurfaceCutoutBorder = true,
                    modifier =
                        Modifier
                            .semantics {
                                contentDescription = avatarDescription
                                role = Role.Button
                            }.then(
                                if (avatarUrl != null) {
                                    Modifier.lightboxSharedBounds(
                                        key = lightboxSharedElementKey(avatarSourceKey, avatarUrl, 0),
                                        reduceMotion = reduceMotion,
                                    )
                                } else {
                                    Modifier
                                },
                            ).then(if (avatarUi.blur) Modifier.blur(24.dp) else Modifier),
                    onClick = {
                        if (resolvedLiveStatus.isActive) {
                            showLiveDialog = true
                        } else if (!(avatarUi.blur && avatarUi.noOverride) && avatarUrl != null) {
                            LightboxPrefetcher.prefetch(context, listOf(avatarUrl))
                            lightbox.open(
                                LightboxRequest(
                                    images =
                                        listOf(
                                            LightboxImage(
                                                fullsizeUri = avatarUrl,
                                                thumbUri = avatarUrl,
                                                alt = avatarDescription,
                                            ),
                                        ),
                                    initialIndex = 0,
                                    sourceKey = avatarSourceKey,
                                ),
                            )
                        }
                    },
                )
            }
        }

        // Content beneath banner
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    isMe -> {
                        FilledTonalButton(
                            onClick = onEditProfile,
                            shape = CircleShape,
                            colors =
                                ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                ),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                stringResource(R.string.profile_edit_profile),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }

                        IconButton(
                            onClick = onInviteFriends,
                            modifier =
                                Modifier
                                    .size(48.dp)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Invite friends",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    isBlocked -> {
                        if (!isBlockingByList) {
                            Button(
                                onClick = { showUnblockConfirmDialog = true },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                shape = CircleShape,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.lists_unblock))
                            }
                        }
                    }

                    isBlockedByThem -> {
                        // No buttons rendered
                    }

                    isLabeler -> {
                        // Subscribe button
                        if (isLabelerSubscribed) {
                            FilledTonalButton(
                                onClick = onToggleLabelerSubscribe,
                                shape = CircleShape,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.profile_subscribed), style = MaterialTheme.typography.labelLarge)
                            }
                        } else {
                            Button(
                                onClick = onToggleLabelerSubscribe,
                                shape = CircleShape,
                                modifier = Modifier.heightIn(min = 48.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            ) {
                                Text(stringResource(R.string.lists_subscribe), style = MaterialTheme.typography.labelLarge)
                            }
                        }

                        // Like labeler heart button
                        OutlinedButton(
                            onClick = onToggleLabelerLike,
                            shape = CircleShape,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(
                                imageVector = if (labelerLikedByViewer) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = if (labelerLikedByViewer) "Unlike labeler" else "Like labeler",
                                tint =
                                    if (labelerLikedByViewer) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                modifier = Modifier.size(18.dp),
                            )
                            if (labelerLikeCount > 0) {
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "$labelerLikeCount",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }

                    else -> {
                        // Activity notifications bell button if allowed
                        if (canSubscribeToActivity) {
                            val isActivitySubscribed = profile.viewer.activitySubscription?.isActive == true
                            val bellContainerColor =
                                if (isActivitySubscribed) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                }
                            val bellIconTint =
                                if (isActivitySubscribed) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            IconButton(
                                onClick = onActivitySubscription,
                                modifier =
                                    Modifier
                                        .size(48.dp)
                                        .background(bellContainerColor, CircleShape),
                            ) {
                                Icon(
                                    imageVector =
                                        if (isActivitySubscribed) {
                                            Icons.Default.NotificationsActive
                                        } else {
                                            Icons.Default.Notifications
                                        },
                                    contentDescription =
                                        if (isActivitySubscribed) {
                                            stringResource(R.string.profile_edit_activity_notifications)
                                        } else {
                                            stringResource(R.string.profile_get_activity_notifications)
                                        },
                                    modifier = Modifier.size(18.dp),
                                    tint = bellIconTint,
                                )
                            }
                        }

                        // Message button if allowed
                        if (
                            canShowProfileMessageButton(
                                hasSession = hasSession,
                                isBlocked = isBlocked,
                                isBlockedByThem = isBlockedByThem,
                                chatAllowIncoming = profile.associated.chatAllowIncoming,
                                isFollowedBy = isFollowedBy,
                            )
                        ) {
                            IconButton(
                                onClick = onMessage,
                                enabled = !isStartingChat,
                                modifier =
                                    Modifier
                                        .size(48.dp)
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
                            ) {
                                if (isStartingChat) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Email,
                                        contentDescription = "Message",
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        // Follow / Unfollow button
                        if (isFollowing) {
                            FilledTonalButton(
                                onClick = onUnfollow,
                                shape = CircleShape,
                                colors =
                                    ButtonDefaults.filledTonalButtonColors(
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    ),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.common_following), style = MaterialTheme.typography.labelLarge)
                            }
                        } else {
                            Button(
                                onClick = onFollow,
                                shape = CircleShape,
                                modifier = Modifier.heightIn(min = 48.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            ) {
                                Text(
                                    text =
                                        if (isFollowedBy) {
                                            stringResource(
                                                R.string.profile_follow_back,
                                            )
                                        } else {
                                            stringResource(R.string.profile_follow)
                                        },
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Display Name + Badges
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = profile.displayName ?: profile.handle,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )

                if (badgeState.showBadge || profile.verification?.verifications?.isNotEmpty() == true) {
                    Spacer(modifier = Modifier.width(6.dp))
                    VerificationBadge(
                        state = badgeState,
                        onClick = { showVerificationDialog = true },
                    )
                }
            }

            // Handle row: Follows you chip + handle
            FlowRow(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                if (isFollowedBy && !isBlocked && !isBlockedByThem) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = stringResource(R.string.profile_follows_you),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }

                if (profile.handle == "handle.invalid") {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(12.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.profile_invalid_handle),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                } else {
                    Text(
                        text = "@${profile.handle}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Metrics row (hide for blocked/blocking or blurred profile)
            val hideDetails = profileUi.blur || isBlocked || isBlockedByThem
            if (!hideDetails) {
                Spacer(modifier = Modifier.height(12.dp))

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        onClick = onFollowersClick,
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = formatCount(profile.followersCount),
                                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.profile_followers),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Surface(
                        onClick = onFollowingClick,
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = formatCount(profile.followsCount),
                                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.profile_following),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Row(
                        modifier =
                            Modifier
                                .align(Alignment.CenterVertically)
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 4.dp, vertical = 6.dp)
                                .semantics(mergeDescendants = true) {}
                                .testTag("profile_posts_count"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = formatCount(profile.postsCount),
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.profile_posts),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Neutral bio context callout for accounts with an active automated-funnel label
                if (showAutomatedFunnelCallout) {
                    Spacer(modifier = Modifier.height(10.dp))
                    AutomatedFunnelProfileCallout()
                }

                // Bio with facet highlighting
                if (!profile.description.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    ProfileBioText(
                        text = profile.description,
                        onMentionClick = onMentionClick,
                        onHashtagClick = onHashtagClick,
                        maxLines = 15,
                        authorHandle = profile.handle,
                    )
                }

                // Known followers
                val knownFollowers = profile.knownFollowersPreview
                if (knownFollowers != null && knownFollowers.followers.isNotEmpty() && !isMe) {
                    Spacer(modifier = Modifier.height(10.dp))
                    KnownFollowersRow(
                        followers = knownFollowers.followers,
                        totalCount = knownFollowers.count,
                        onClick = onKnownFollowersClick,
                    )
                }
            }

            // Moderation alerts
            if (isMe && profile.labels.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                LabelsAppliedPill(
                    count = profile.labels.size,
                    standalone = true,
                    onClick = onShowModerationDetails,
                )
            } else if (!isMe && (profileUi.alert || profileUi.inform)) {
                Spacer(modifier = Modifier.height(10.dp))
                PostAlerts(
                    causes = moderation.allCauses,
                    onShowDetails = { onShowModerationDetails() },
                )
            }

            // Suggested follows accordion
            SuggestedFollowsRow(
                visible = showSuggestedFollows,
                profiles = suggestedFollows,
                onProfileClick = onSuggestedProfileClick,
                onToggleFollow = onSuggestedProfileToggleFollow,
                onDismiss = onDismissSuggestedFollows,
            )
        }
    }
}

@Composable
internal fun AutomatedFunnelProfileCallout(modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier =
            modifier
                .fillMaxWidth()
                .testTag("automated_funnel_profile_callout")
                .semantics(mergeDescendants = true) {},
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier =
                    Modifier
                        .padding(top = 2.dp)
                        .size(16.dp),
            )
            Text(
                text = AutomatedFunnelLabelPolicy.PROFILE_BIO_CALLOUT_COPY,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun formatCount(count: Int): String =
    when {
        count >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", count / 1_000_000.0)
        count >= 10_000 -> String.format(java.util.Locale.US, "%.1fK", count / 1_000.0)
        count >= 1_000 -> String.format(java.util.Locale.US, "%,d", count)
        else -> count.toString()
    }
