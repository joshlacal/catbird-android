package blue.catbird.ui.profile.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdButtonStyle
import blue.catbird.ui.theme.CatbirdTheme

/**
 * Action buttons shown on another user's profile.
 *
 * Includes follow/unfollow toggle, message button, and a "more" overflow menu
 * with mute / block / report / share / copy DID.
 */
@Composable
fun ProfileActionButtons(
  isFollowing: Boolean,
  isMuted: Boolean,
  isBlocked: Boolean,
  did: String,
  onFollowToggle: () -> Unit,
  onMessage: () -> Unit,
  onMuteToggle: () -> Unit,
  onBlockToggle: () -> Unit,
  onShare: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var showMenu by remember { mutableStateOf(false) }
  val clipboardManager = LocalClipboardManager.current
  val spacing = CatbirdTheme.spacing

  Row(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(spacing.small),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (isBlocked) {
      CatbirdButton(
        text = "Unblock",
        onClick = onBlockToggle,
        modifier = Modifier.weight(1f),
        style = CatbirdButtonStyle.Secondary,
        leadingIcon = {
          Icon(
            imageVector = Icons.Default.Block,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
        },
      )
    } else {
      CatbirdButton(
        text = if (isFollowing) "Following" else "Follow",
        onClick = onFollowToggle,
        modifier = Modifier.weight(1f),
        style = if (isFollowing) CatbirdButtonStyle.Secondary else CatbirdButtonStyle.Primary,
        leadingIcon = {
          Icon(
            imageVector = if (isFollowing) Icons.Default.Check else Icons.Default.Add,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
        },
      )
    }

    if (!isBlocked) {
      CatbirdButton(
        text = "Message",
        onClick = onMessage,
        modifier = Modifier.weight(1f),
        style = CatbirdButtonStyle.Tonal,
        leadingIcon = {
          Icon(
            imageVector = Icons.AutoMirrored.Filled.Chat,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
        },
      )
    }

    Box {
      FilledTonalIconButton(onClick = { showMenu = true }) {
        Icon(
          imageVector = Icons.Default.MoreVert,
          contentDescription = "More options",
        )
      }
      DropdownMenu(
        expanded = showMenu,
        onDismissRequest = { showMenu = false },
      ) {
        if (!isBlocked) {
          DropdownMenuItem(
            text = { Text(if (isMuted) "Unmute" else "Mute") },
            onClick = {
              showMenu = false
              onMuteToggle()
            },
            leadingIcon = {
                Icon(
                  imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                  contentDescription = null,
                )
              },
          )
        }
        DropdownMenuItem(
          text = { Text(if (isBlocked) "Unblock" else "Block") },
          onClick = {
            showMenu = false
            onBlockToggle()
          },
          leadingIcon = {
            Icon(
              imageVector = Icons.Default.Block,
              contentDescription = null,
            )
          },
        )
        HorizontalDivider()
        DropdownMenuItem(
          text = { Text("Share") },
          onClick = {
            showMenu = false
            onShare()
          },
          leadingIcon = {
            Icon(
              imageVector = Icons.Default.Share,
              contentDescription = null,
            )
          },
        )
        DropdownMenuItem(
          text = { Text("Copy DID") },
          onClick = {
            showMenu = false
            clipboardManager.setText(AnnotatedString(did))
          },
          leadingIcon = {
            Icon(
              imageVector = Icons.Default.ContentCopy,
              contentDescription = null,
            )
          },
        )
      }
    }
  }
}
