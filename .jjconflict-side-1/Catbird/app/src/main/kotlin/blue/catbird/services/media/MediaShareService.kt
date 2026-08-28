package blue.catbird.services.media

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MediaShareService @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  companion object {
    private const val TAG = "MediaShareService"
    private const val SHARE_CACHE_DIR = "shared_media"
  }

  suspend fun shareBitmap(
    bitmap: Bitmap,
    mimeType: String = "image/jpeg",
    title: String = "Share via",
  ): Result<Unit> = withContext(Dispatchers.IO) {
    try {
      val extension = when {
        mimeType.contains("png") -> "png"
        else -> "jpg"
      }
      val file = File(getShareCacheDir(), "share_${System.currentTimeMillis()}.$extension")

      FileOutputStream(file).use { stream ->
        val format = if (mimeType.contains("png")) {
          Bitmap.CompressFormat.PNG
        } else {
          Bitmap.CompressFormat.JPEG
        }
        bitmap.compress(format, 95, stream)
      }

      val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
      )

      launchShareIntent(uri, mimeType, title)
      Result.success(Unit)
    } catch (e: Exception) {
      Timber.e(e, "$TAG: Failed to share bitmap")
      Result.failure(e)
    }
  }

  suspend fun shareBytes(
    bytes: ByteArray,
    mimeType: String,
    fileName: String = "share_${System.currentTimeMillis()}",
    title: String = "Share via",
  ): Result<Unit> = withContext(Dispatchers.IO) {
    try {
      val extension = mimeType.substringAfterLast("/")
      val file = File(getShareCacheDir(), "$fileName.$extension")
      file.writeBytes(bytes)

      val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
      )

      launchShareIntent(uri, mimeType, title)
      Result.success(Unit)
    } catch (e: Exception) {
      Timber.e(e, "$TAG: Failed to share bytes")
      Result.failure(e)
    }
  }

  suspend fun shareMediaFromUrl(
    url: String,
    mimeType: String,
    title: String = "Share via",
  ): Result<Unit> = withContext(Dispatchers.IO) {
    try {
      val extension = when {
        mimeType.contains("png") -> "png"
        mimeType.contains("gif") -> "gif"
        mimeType.contains("jpeg") || mimeType.contains("jpg") -> "jpg"
        mimeType.contains("webp") -> "webp"
        mimeType.contains("mp4") -> "mp4"
        else -> mimeType.substringAfterLast("/", "bin")
      }
      val file = File(getShareCacheDir(), "share_${System.currentTimeMillis()}.$extension")
      URL(url).openStream().use { input ->
        FileOutputStream(file).use { output ->
          input.copyTo(output)
        }
      }
      val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
      )
      launchShareIntent(uri, mimeType, title)
      Result.success(Unit)
    } catch (e: Exception) {
      Timber.e(e, "$TAG: Failed to share media from URL")
      Result.failure(e)
    }
  }

  suspend fun shareUrl(
    url: String,
    title: String = "Share via",
  ) {
    withContext(Dispatchers.Main) {
      val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, url)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      context.startActivity(Intent.createChooser(intent, title).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      })
    }
  }

  fun cleanShareCache() {
    try {
      getShareCacheDir().listFiles()?.forEach { it.delete() }
    } catch (e: Exception) {
      Timber.w(e, "$TAG: Failed to clean share cache")
    }
  }

  private fun getShareCacheDir(): File {
    val dir = File(context.cacheDir, SHARE_CACHE_DIR)
    if (!dir.exists()) dir.mkdirs()
    return dir
  }

  private fun launchShareIntent(uri: Uri, mimeType: String, title: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
      type = mimeType
      putExtra(Intent.EXTRA_STREAM, uri)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(Intent.createChooser(intent, title).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    })
  }
}
