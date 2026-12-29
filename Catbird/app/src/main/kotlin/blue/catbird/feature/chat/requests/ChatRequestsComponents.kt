package blue.catbird.feature.chat.requests

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.RemoveModerator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.TitleMediumEmphasized
import blue.catbird.theme.accentTextColor
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.delight.BirdMood
import blue.catbird.ui.delight.BirdRole
import blue.catbird.ui.delight.CatbirdBirdCompanion
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun ChatRequestDetailPlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .testTag("chat_requests_detail_placeholder"),
        contentAlignment = Alignment.Center,
    ) {
        CatbirdEmptyState(
            title = stringResource(R.string.chat_request_detail_placeholder_title),
            message = stringResource(R.string.chat_request_detail_placeholder_message),
            companionSlot = {
                CatbirdBirdCompanion(
                    size = 64.dp,
                    role = BirdRole.COMPANION,
                    mood = BirdMood.NEUTRAL,
                )
            },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun RequestItemRow(
    convoId: String,
    avatarUrl: String?,
    displayName: String,
    handle: String,
    previewText: String,
    timestamp: String?,
    unread: Boolean,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    onAvatarClick: (() -> Unit)? = null,
    onAccept: () -> Unit,
    onRejectClick: () -> Unit,
) {
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
    val targetCornerRadius = if (isSelected) 28.dp else 20.dp
    val cornerRadius by animateDpAsState(
        targetValue = targetCornerRadius,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "request_card_corner",
    )
    val rowShape = RoundedCornerShape(if (reduceMotion) targetCornerRadius else cornerRadius)

    val targetBackground =
        when {
            isSelected -> MaterialTheme.colorScheme.secondaryContainer
            unread -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        }
    val animatedBackground by animateColorAsState(
        targetValue = targetBackground,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "request_card_bg",
    )
    val rowBackground = if (reduceMotion) targetBackground else animatedBackground
    val accentBarColor = MaterialTheme.colorScheme.primary
    val unreadStateLabel = stringResource(R.string.chat_unread_state)
    val rowDescription = buildRequestRowDescription(displayName, handle, timestamp, previewText)

    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(rowShape)
                .background(rowBackground, rowShape)
                .drawUnreadAccentBar(unread = unread, color = accentBarColor)
                .testTag("chat_request_item_$convoId")
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = rowDescription
                    if (unread) stateDescription = unreadStateLabel
                    if (isSelected) selected = true
                }.clickable(onClick = onClick),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (unread) 18.dp else 16.dp,
                        end = 16.dp,
                        top = 14.dp,
                        bottom = 14.dp,
                    ),
        ) {
            RequestItemBody(
                avatarUrl = avatarUrl,
                displayName = displayName,
                handle = handle,
                previewText = previewText,
                timestamp = timestamp,
                unread = unread,
                isSelected = isSelected,
                onAvatarClick = onAvatarClick,
            )
            Spacer(modifier = Modifier.height(12.dp))
            RequestItemActions(
                convoId = convoId,
                onAccept = onAccept,
                onRejectClick = onRejectClick,
            )
        }
    }
}

private fun Modifier.drawUnreadAccentBar(
    unread: Boolean,
    color: Color,
): Modifier =
    drawWithContent {
        drawContent()
        if (unread) {
            val barWidthPx = 4.dp.toPx()
            val leftX = if (layoutDirection == LayoutDirection.Rtl) size.width - barWidthPx else 0f
            drawRect(
                color = color,
                topLeft = Offset(leftX, 0f),
                size = Size(barWidthPx, size.height),
            )
        }
    }

private fun buildRequestRowDescription(
    displayName: String,
    handle: String,
    timestamp: String?,
    previewText: String,
): String =
    buildString {
        append(displayName)
        if (handle.isNotBlank()) append(", @$handle")
        if (!timestamp.isNullOrBlank()) append(", $timestamp")
        if (previewText.isNotBlank()) append(", $previewText")
    }

@Composable
private fun RequestItemBody(
    avatarUrl: String?,
    displayName: String,
    handle: String,
    previewText: String,
    timestamp: String?,
    unread: Boolean,
    isSelected: Boolean,
    onAvatarClick: (() -> Unit)?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier =
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .then(
                        if (onAvatarClick != null) {
                            Modifier.clickable(
                                role = Role.Button,
                                onClickLabel = displayName,
                                onClick = onAvatarClick,
                            )
                        } else {
                            Modifier
                        },
                    ),
            contentAlignment = Alignment.Center,
        ) {
            AvatarImage(
                avatarUrl = avatarUrl,
                displayName = displayName,
                size = 48.dp,
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            RequestItemHeader(
                displayName = displayName,
                handle = handle,
                timestamp = timestamp,
                unread = unread,
                isSelected = isSelected,
            )

            if (previewText.isNotBlank()) {
                Text(
                    text = previewText,
                    style = MaterialTheme.typography.bodyMedium,
                    color =
                        if (unread || isSelected) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun RequestItemHeader(
    displayName: String,
    handle: String,
    timestamp: String?,
    unread: Boolean,
    isSelected: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayName,
                style =
                    if (unread || isSelected) {
                        TitleMediumEmphasized
                    } else {
                        MaterialTheme.typography.titleMedium
                    },
                color =
                    if (isSelected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (handle.isNotBlank()) {
                Text(
                    text = "@$handle",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (!timestamp.isNullOrBlank()) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = timestamp,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color =
                    when {
                        isSelected -> MaterialTheme.colorScheme.onSecondaryContainer
                        unread -> accentTextColor()
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                maxLines = 1,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun RequestItemActions(
    convoId: String,
    onAccept: () -> Unit,
    onRejectClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            onClick = onAccept,
            shape = CircleShape,
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("chat_request_accept_$convoId"),
        ) {
            Text(stringResource(R.string.chat_accept))
        }

        OutlinedButton(
            onClick = onRejectClick,
            shape = CircleShape,
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("chat_request_reject_$convoId"),
        ) {
            Text(stringResource(R.string.chat_reject))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RejectRequestActionSheet(
    displayName: String,
    canReport: Boolean,
    onDismiss: () -> Unit,
    onDeleteForMe: () -> Unit,
    onBlockAccount: () -> Unit,
    onReport: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp)
                    .testTag("chat_reject_action_sheet"),
        ) {
            Text(
                text = stringResource(R.string.chat_reject_request_title, displayName),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            )

            RejectSheetActionRow(
                icon = Icons.Outlined.Delete,
                label = stringResource(R.string.chat_delete_for_me),
                iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                labelColor = MaterialTheme.colorScheme.onSurface,
                onClick = onDeleteForMe,
                testTag = "chat_reject_delete_for_me",
            )

            RejectSheetActionRow(
                icon = Icons.Outlined.RemoveModerator,
                label = stringResource(R.string.chat_block_account),
                subtitle = stringResource(R.string.chat_block_requires_confirmation),
                iconTint = MaterialTheme.colorScheme.error,
                labelColor = MaterialTheme.colorScheme.error,
                onClick = onBlockAccount,
                testTag = "chat_reject_block_account",
            )

            RejectSheetActionRow(
                icon = Icons.Outlined.Flag,
                label = stringResource(R.string.chat_report),
                iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                labelColor = MaterialTheme.colorScheme.onSurface,
                enabled = canReport,
                onClick = onReport,
                testTag = "chat_reject_report",
            )
        }
    }
}

@Composable
private fun RejectSheetActionRow(
    icon: ImageVector,
    label: String,
    iconTint: Color,
    labelColor: Color,
    onClick: () -> Unit,
    testTag: String,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val contentAlpha = if (enabled) 1f else 0.38f

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .testTag(testTag)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                }.clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = if (subtitle != null) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint.copy(alpha = contentAlpha),
            modifier =
                Modifier
                    .padding(top = if (subtitle != null) 2.dp else 0.dp)
                    .size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = labelColor.copy(alpha = contentAlpha),
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                )
            }
        }
    }
}

@Composable
internal fun BlockRequesterConfirmationDialog(
    displayName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (displayName.isNotBlank()) {
                    stringResource(R.string.chat_block_user_confirm_title, displayName)
                } else {
                    stringResource(R.string.feed_block_account)
                },
            )
        },
        text = {
            Text(stringResource(R.string.chat_block_user_confirm_body))
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("chat_block_confirm_button"),
            ) {
                Text(
                    stringResource(R.string.lists_block),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("chat_block_cancel_button"),
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

internal fun formatRequestTimestamp(
    epochMs: Long,
    nowMs: Long = System.currentTimeMillis(),
): String {
    val diff = (nowMs - epochMs).coerceAtLeast(0L)
    return when {
        diff < 60_000 -> "now"
        diff < 3_600_000 -> "${diff / 60_000}m"
        diff < 86_400_000 -> "${diff / 3_600_000}h"
        diff < 604_800_000 -> "${diff / 86_400_000}d"
        else -> {
            val date = SimpleDateFormat("MMM d", Locale.getDefault())
            date.format(Date(epochMs))
        }
    }
}
