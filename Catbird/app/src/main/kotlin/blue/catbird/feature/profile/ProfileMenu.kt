package blue.catbird.feature.profile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import blue.catbird.R
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import blue.catbird.ui.components.BlockConfirmDialog
import blue.catbird.util.ShareUtils

@Composable
fun ProfileMenu(
    profile: ProfileDetailed,
    isMe: Boolean,
    hasSession: Boolean,
    viewerIsVerifier: Boolean = false,
    onSearchPosts: () -> Unit,
    onAddToLists: () -> Unit,
    onAddToStarterPacks: () -> Unit = {},
    onToggleFollow: () -> Unit,
    onMuteReposts: (Boolean) -> Unit,
    onToggleMute: () -> Unit,
    onBlock: () -> Unit,
    onReport: () -> Unit,
    onVerify: () -> Unit = {},
    onRemoveVerification: () -> Unit = {},
    canSubscribeToActivity: Boolean = false,
    onActivitySubscription: () -> Unit = {},
    modifier: Modifier = Modifier,
    onEditLiveStatus: (() -> Unit)? = null,
    onStreamplaceVideos: (() -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    var showShareWarningDialog by remember { mutableStateOf(false) }
    var showBlockConfirmDialog by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val isLabeler = profile.associated.isLabeler
    val isBlocked = profile.viewer.blocking != null
    val isMuted = profile.viewer.muted
    val isMutedByList = profile.viewer.mutedByList
    val isBlockingByList = profile.viewer.blockingByList
    val isFollowing = profile.viewer.following != null
    val isMutedOnlyReposts = profile.viewer.mutedOnlyReposts

    val hasNoUnauthenticatedLabel = profile.labels.contains("!no-unauthenticated")

    fun triggerShare() {
        val url = ShareUtils.profileShareUrl(profile.handle, profile.did)
        ShareUtils.shareText(context, url, "Share Profile")
    }

    if (showShareWarningDialog) {
        AlertDialog(
            onDismissRequest = { showShareWarningDialog = false },
            modifier = Modifier.adaptiveDialogWidth(),
            title = { Text("Note about sharing") },
            text = {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                ) {
                    Text("This profile is only visible to logged-in users. People who aren't signed in won't be able to see it.")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showShareWarningDialog = false
                        triggerShare()
                    },
                ) {
                    Text("Share anyway")
                }
            },
            dismissButton = {
                TextButton(onClick = { showShareWarningDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showBlockConfirmDialog) {
        BlockConfirmDialog(
            isBlocked = isBlocked,
            onConfirm = {
                showBlockConfirmDialog = false
                onBlock()
            },
            onDismiss = { showBlockConfirmDialog = false },
        )
    }

    IconButton(onClick = { expanded = true }, modifier = modifier) {
        Icon(
            imageVector = Icons.Default.MoreVert,
            contentDescription = "More profile options",
        )
    }

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = { expanded = false },
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        // 1. Share
        DropdownMenuItem(
            text = { Text("Share profile") },
            leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
            onClick = {
                expanded = false
                if (hasNoUnauthenticatedLabel) {
                    showShareWarningDialog = true
                } else {
                    triggerShare()
                }
            },
        )

        // 2. Search posts
        DropdownMenuItem(
            text = { Text("Search posts") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            onClick = {
                expanded = false
                onSearchPosts()
            },
        )

        if (isMe && hasSession && onEditLiveStatus != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.live_manage)) },
                leadingIcon = { Icon(Icons.Default.LiveTv, contentDescription = null) },
                onClick = {
                    expanded = false
                    onEditLiveStatus()
                },
            )
        }
        if (onStreamplaceVideos != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.streamplace_videos)) },
                leadingIcon = { Icon(Icons.Default.VideoLibrary, contentDescription = null) },
                onClick = {
                    expanded = false
                    onStreamplaceVideos()
                },
            )
        }

        if (hasSession && !isMe) {
            // Activity notifications (posts / replies), when the account allows it
            if (canSubscribeToActivity) {
                val subscribed = profile.viewer.activitySubscription?.isActive == true
                DropdownMenuItem(
                    text = { Text(if (subscribed) "Edit activity notifications" else "Get activity notifications") },
                    leadingIcon = {
                        Icon(
                            if (subscribed) Icons.Default.NotificationsActive else Icons.Default.Notifications,
                            contentDescription = null,
                        )
                    },
                    onClick = {
                        expanded = false
                        onActivitySubscription()
                    },
                )
            }

            // 3. Follow/Unfollow (for labelers or blocked accounts)
            if (isLabeler || isBlocked) {
                DropdownMenuItem(
                    text = { Text(if (isFollowing) "Unfollow account" else "Follow account") },
                    leadingIcon = {
                        Icon(
                            if (isFollowing) Icons.Default.PersonRemove else Icons.Default.PersonAdd,
                            contentDescription = null,
                        )
                    },
                    onClick = {
                        expanded = false
                        onToggleFollow()
                    },
                )
            }

            // 4. Add to lists
            DropdownMenuItem(
                text = { Text("Add to lists") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                onClick = {
                    expanded = false
                    onAddToLists()
                },
            )
            // 4b. Add to starter packs
            DropdownMenuItem(
                text = { Text("Add to starter packs") },
                leadingIcon = { Icon(Icons.Default.PersonAdd, contentDescription = null) },
                onClick = {
                    expanded = false
                    onAddToStarterPacks()
                },
            )

            // 5. Verification (if viewer is trusted verifier)
            if (viewerIsVerifier) {
                val hasVerification = profile.verification?.verifications?.isNotEmpty() == true
                if (hasVerification) {
                    DropdownMenuItem(
                        text = { Text("Remove verification") },
                        leadingIcon = { Icon(Icons.Default.Verified, contentDescription = null) },
                        onClick = {
                            expanded = false
                            onRemoveVerification()
                        },
                    )
                } else {
                    DropdownMenuItem(
                        text = { Text("Verify account") },
                        leadingIcon = { Icon(Icons.Default.Verified, contentDescription = null) },
                        onClick = {
                            expanded = false
                            onVerify()
                        },
                    )
                }
            }

            // 6. Mute reposts (hidden when muted/blocked/mutedByList)
            if (!isMuted && !isBlocked && !isMutedByList) {
                DropdownMenuItem(
                    text = { Text(if (isMutedOnlyReposts) "Show reposts in feeds" else "Hide reposts in feeds") },
                    leadingIcon = { Icon(Icons.Default.Repeat, contentDescription = null) },
                    onClick = {
                        expanded = false
                        onMuteReposts(!isMutedOnlyReposts)
                    },
                )
            }

            // 7. Mute account (hidden when blocking or mutedByList)
            if (!isBlocked && !isMutedByList) {
                DropdownMenuItem(
                    text = { Text(if (isMuted) "Unmute account" else "Mute account") },
                    leadingIcon = {
                        Icon(
                            if (isMuted) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                            contentDescription = null,
                        )
                    },
                    onClick = {
                        expanded = false
                        onToggleMute()
                    },
                )
            }

            // 8. Block account (hidden when blockingByList)
            if (!isBlockingByList) {
                DropdownMenuItem(
                    text = { Text(if (isBlocked) "Unblock account" else "Block account") },
                    leadingIcon = { Icon(Icons.Default.Block, contentDescription = null) },
                    onClick = {
                        expanded = false
                        showBlockConfirmDialog = true
                    },
                )
            }

            // 9. Report
            DropdownMenuItem(
                text = { Text("Report account") },
                leadingIcon = { Icon(Icons.Default.Flag, contentDescription = null) },
                onClick = {
                    expanded = false
                    onReport()
                },
            )
        }

        // 10. Copy DID / at-uri
        DropdownMenuItem(
            text = { Text("Copy DID") },
            leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
            onClick = {
                expanded = false
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("DID", profile.did))
            },
        )

        DropdownMenuItem(
            text = { Text("Copy handle") },
            leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
            onClick = {
                expanded = false
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Handle", profile.handle))
            },
        )
    }
}
