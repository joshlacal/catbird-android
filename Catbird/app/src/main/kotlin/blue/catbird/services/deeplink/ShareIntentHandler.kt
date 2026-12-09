package blue.catbird.services.deeplink

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/**
 * Result of parsing a share intent.
 */
sealed class ShareIntentResult {
  /** Share text content — open post composer pre-filled with the text. */
  data class ShareText(val text: String) : ShareIntentResult()

  /** Share a single image — open post composer with the image attached. */
  data class ShareImage(val imageUri: Uri, val text: String?) : ShareIntentResult()

  /** Share multiple images — open post composer with images attached. */
  data class ShareImages(val imageUris: List<Uri>, val text: String?) : ShareIntentResult()

  /** Share a video — open post composer with the video attached. */
  data class ShareVideo(val videoUri: Uri, val text: String?) : ShareIntentResult()
  /** The intent is a deep link (ACTION_VIEW) — delegate to DeepLinkResolver. */
  data class DeepLink(val uri: Uri) : ShareIntentResult()

  /** Intent was not a supported share or view action. */
  data object Unsupported : ShareIntentResult()
}

/**
 * Handles incoming share and view intents.
 *
 * Supported actions:
 * - `ACTION_SEND` with text/plain → [ShareIntentResult.ShareText]
 * - `ACTION_SEND` with image MIME types → [ShareIntentResult.ShareImage]
 * - `ACTION_SEND_MULTIPLE` with image MIME types → [ShareIntentResult.ShareImages]
 * - `ACTION_VIEW` with a URI → [ShareIntentResult.DeepLink]
 */
object ShareIntentHandler {

  fun handle(intent: Intent): ShareIntentResult {
    return when (intent.action) {
      Intent.ACTION_SEND -> handleSend(intent)
      Intent.ACTION_SEND_MULTIPLE -> handleSendMultiple(intent)
      Intent.ACTION_VIEW -> handleView(intent)
      else -> ShareIntentResult.Unsupported
    }
  }

  private fun handleSend(intent: Intent): ShareIntentResult {
    val type = intent.type ?: return ShareIntentResult.Unsupported

    return when {
      type == "text/plain" -> {
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        if (text != null) ShareIntentResult.ShareText(text)
        else ShareIntentResult.Unsupported
      }

      type.startsWith("image/") -> {
        val imageUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
          ?: firstClipUri(intent)
        if (imageUri != null) {
          val text = intent.getStringExtra(Intent.EXTRA_TEXT)
          ShareIntentResult.ShareImage(imageUri, text)
        } else {
          ShareIntentResult.Unsupported
        }
      }

      type.startsWith("video/") -> {
        val videoUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
          ?: firstClipUri(intent)
        if (videoUri != null) {
          val text = intent.getStringExtra(Intent.EXTRA_TEXT)
          ShareIntentResult.ShareVideo(videoUri, text)
        } else {
          ShareIntentResult.Unsupported
        }
      }

      else -> ShareIntentResult.Unsupported
    }
  }

  private fun handleSendMultiple(intent: Intent): ShareIntentResult {
    val type = intent.type ?: return ShareIntentResult.Unsupported
    if (!type.startsWith("image/")) return ShareIntentResult.Unsupported

    val uris = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
      ?.filterNotNull()
      ?.takeIf { it.isNotEmpty() }
      ?: allClipUris(intent)
    if (uris.isEmpty()) return ShareIntentResult.Unsupported

    val text = intent.getStringExtra(Intent.EXTRA_TEXT)
    return ShareIntentResult.ShareImages(uris, text)
  }

  private fun firstClipUri(intent: Intent): Uri? {
    val clip = intent.clipData ?: return null
    for (i in 0 until clip.itemCount) {
      clip.getItemAt(i)?.uri?.let { return it }
    }
    return null
  }

  private fun allClipUris(intent: Intent): List<Uri> {
    val clip = intent.clipData ?: return emptyList()
    return buildList {
      for (i in 0 until clip.itemCount) {
        clip.getItemAt(i)?.uri?.let { add(it) }
      }
    }
  }

  private fun handleView(intent: Intent): ShareIntentResult {
    val uri = intent.data ?: return ShareIntentResult.Unsupported
    return ShareIntentResult.DeepLink(uri)
  }
}
