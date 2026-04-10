package blue.catbird.ui.thread.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

/**
 * Context menu for post actions (long-press menu).
 *
 * @param expanded Whether the menu is currently visible.
 * @param onDismiss Callback to close the menu.
 * @param postText Text content of the post (for copy action).
 * @param postUri AT-URI of the post.
 * @param authorHandle Author handle for building web URL.
 * @param isOwnPost Whether the current user authored this post.
 * @param onReport Callback when "Report" is tapped.
 * @param onMuteAuthor Callback when "Mute Author" is tapped.
 * @param onBlockAuthor Callback when "Block Author" is tapped.
 * @param modifier Modifier applied to the menu.
 */
@Composable
fun PostContextMenu(
  expanded: Boolean,
  onDismiss: () -> Unit,
  postText: String,
  postUri: String,
  authorHandle: String,
  isOwnPost: Boolean,
  onReport: () -> Unit,
  onMuteAuthor: () -> Unit,
  onBlockAuthor: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current

  DropdownMenu(
    expanded = expanded,
    onDismissRequest = onDismiss,
    modifier = modifier,
  ) {
    // Copy Text
    if (postText.isNotBlank()) {
      DropdownMenuItem(
        text = { Text("Copy Text") },
        leadingIcon = {
          Icon(Icons.Outlined.ContentCopy, contentDescription = null)
        },
        onClick = {
          copyToClipboard(context, "Post text", postText)
          onDismiss()
        },
      )
    }

    // Copy Link
    DropdownMenuItem(
      text = { Text("Copy Link") },
      leadingIcon = {
        Icon(Icons.Outlined.Link, contentDescription = null)
      },
      onClick = {
        val webUrl = atUriToWebUrl(postUri, authorHandle)
        copyToClipboard(context, "Post link", webUrl)
        onDismiss()
      },
    )

    // Share
    DropdownMenuItem(
      text = { Text("Share") },
      leadingIcon = {
        Icon(Icons.Outlined.Share, contentDescription = null)
      },
      onClick = {
        val webUrl = atUriToWebUrl(postUri, authorHandle)
        val intent = Intent(Intent.ACTION_SEND).apply {
          type = "text/plain"
          putExtra(Intent.EXTRA_TEXT, webUrl)
        }
        context.startActivity(Intent.createChooser(intent, "Share post"))
        onDismiss()
      },
    )

    // Actions for others' posts
    if (!isOwnPost) {
      // Report
      DropdownMenuItem(
        text = { Text("Report") },
        leadingIcon = {
          Icon(Icons.Outlined.Flag, contentDescription = null)
        },
        onClick = {
          onReport()
          onDismiss()
        },
      )

      // Mute Author
      DropdownMenuItem(
        text = { Text("Mute Author") },
        leadingIcon = {
          Icon(Icons.Outlined.VolumeOff, contentDescription = null)
        },
        onClick = {
          onMuteAuthor()
          onDismiss()
        },
      )

      // Block Author
      DropdownMenuItem(
        text = { Text("Block Author") },
        leadingIcon = {
          Icon(Icons.Outlined.Block, contentDescription = null)
        },
        onClick = {
          onBlockAuthor()
          onDismiss()
        },
      )
    }
  }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
  val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
  clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
  Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
}

/**
 * Converts an AT-URI to a bsky.app web URL.
 * AT-URI format: at://did:plc:xxx/app.bsky.feed.post/rkey
 */
private fun atUriToWebUrl(atUri: String, handle: String): String {
  val rkey = atUri.substringAfterLast("/")
  val cleanHandle = handle.removePrefix("@")
  return "https://bsky.app/profile/$cleanHandle/post/$rkey"
}
