package blue.catbird.ui.previews

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ResolvedLiveStatus
import blue.catbird.feature.chat.components.ChatMessageBubbleShell
import blue.catbird.feature.profile.ProfileHeader
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.theme.DarkThemeMode

private val sampleProfile =
    ProfileDetailed(
        did = "did:plc:catbirdpreview00000000",
        handle = "catbird.blue",
        displayName = "Catbird",
        description = "Native Bluesky & encrypted MLS chat client across Android, Apple, desktop, and web.",
        avatarUrl = null,
        bannerUrl = null,
        followersCount = 12450,
        followsCount = 186,
        postsCount = 842,
    )

@Composable
private fun ChatBubblesPreviewContent() {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ChatMessageBubbleShell(
            isOwn = false,
            maxWidth = 260.dp,
            bubbleBackgroundColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            timestampMs = 1_735_300_000_000L,
            onLongClick = {},
            showSenderName = true,
            senderName = "Alice",
        ) {
            Text(
                text = stringResource(R.string.misc_did_you_test_predictive_back_in),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        ChatMessageBubbleShell(
            isOwn = true,
            maxWidth = 260.dp,
            bubbleBackgroundColor = MaterialTheme.colorScheme.primaryContainer,
            timestampMs = 1_735_300_060_000L,
            onLongClick = {},
            hasReplyRef = true,
            replyParentName = "Alice",
            replyParentPreview = "Did you test predictive back in the lightbox yet?",
            deliveryStatus = MessageDeliveryStatus.DELIVERED,
        ) {
            Text(
                text = stringResource(R.string.misc_yep_smooth_scale_and_scrim_fade),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }

        ChatMessageBubbleShell(
            isOwn = true,
            maxWidth = 260.dp,
            bubbleBackgroundColor = MaterialTheme.colorScheme.errorContainer,
            timestampMs = 1_735_300_120_000L,
            onLongClick = {},
            deliveryStatus = MessageDeliveryStatus.FAILED_RETRYABLE,
            onRetrySend = {},
        ) {
            Text(
                text = stringResource(R.string.misc_sending_offline_retry_state),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

@Composable
private fun ProfileHeaderPreviewContent() {
    ProfileHeader(
        profile = sampleProfile,
        isMe = false,
        hasSession = true,
        moderation = ModerationDecision(causes = emptyList(), isMe = false),
        resolvedLiveStatus = ResolvedLiveStatus.NOT_LIVE,
        suggestedFollows = emptyList(),
        showSuggestedFollows = false,
        onFollow = {},
        onUnfollow = {},
        onUnblock = {},
        onEditProfile = {},
        onInviteFriends = {},
        onMessage = {},
        onFollowersClick = {},
        onFollowingClick = {},
        onKnownFollowersClick = {},
        onShowModerationDetails = {},
        onDismissSuggestedFollows = {},
        onSuggestedProfileClick = {},
        onSuggestedProfileToggleFollow = {},
        onBack = {},
        menu = {
            IconButton(onClick = {}) {
                Icon(imageVector = Icons.Default.MoreVert, contentDescription = "More")
            }
        },
    )
}

@Preview(name = "ChatBubbles - Light", showBackground = true, widthDp = 412)
@Preview(name = "ChatBubbles - 320dp", showBackground = true, widthDp = 320)
@Preview(name = "ChatBubbles - Font 2.0x", showBackground = true, widthDp = 412, fontScale = 2.0f)
@Composable
private fun ChatBubblesLightPreview() {
    CatbirdPreviewHost(darkTheme = false) { ChatBubblesPreviewContent() }
}

@Preview(name = "ChatBubbles - Dim", showBackground = true, widthDp = 412)
@Composable
private fun ChatBubblesDimPreview() {
    CatbirdPreviewHost(darkTheme = true, darkThemeMode = DarkThemeMode.Dim) { ChatBubblesPreviewContent() }
}

@Preview(name = "ChatBubbles - TrueBlack", showBackground = true, widthDp = 412)
@Composable
private fun ChatBubblesTrueBlackPreview() {
    CatbirdPreviewHost(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack) { ChatBubblesPreviewContent() }
}

@Preview(name = "ProfileHeader - Light", showBackground = true, widthDp = 412)
@Preview(name = "ProfileHeader - 320dp", showBackground = true, widthDp = 320)
@Preview(name = "ProfileHeader - Font 2.0x", showBackground = true, widthDp = 412, fontScale = 2.0f)
@Composable
private fun ProfileHeaderLightPreview() {
    CatbirdPreviewHost(darkTheme = false) { ProfileHeaderPreviewContent() }
}

@Preview(name = "ProfileHeader - Dim", showBackground = true, widthDp = 412)
@Composable
private fun ProfileHeaderDimPreview() {
    CatbirdPreviewHost(darkTheme = true, darkThemeMode = DarkThemeMode.Dim) { ProfileHeaderPreviewContent() }
}

@Preview(name = "ProfileHeader - TrueBlack", showBackground = true, widthDp = 412)
@Composable
private fun ProfileHeaderTrueBlackPreview() {
    CatbirdPreviewHost(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack) { ProfileHeaderPreviewContent() }
}
