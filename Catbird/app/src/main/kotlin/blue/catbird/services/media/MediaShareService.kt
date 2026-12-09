package blue.catbird.services.media

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MediaShareService internal constructor(
  private val context: Context,
  okHttpClient: OkHttpClient,
  private val maxShareBytes: Long,
) {
  @Inject
  constructor(
    @ApplicationContext context: Context,
    okHttpClient: OkHttpClient,
  ) : this(context, okHttpClient, MediaTransferSecurity.DEFAULT_MAX_MEDIA_BYTES)

  constructor(context: Context) : this(
    context = context,
    okHttpClient = MediaTransferSecurity.defaultMediaOkHttpClient(),
    maxShareBytes = MediaTransferSecurity.DEFAULT_MAX_MEDIA_BYTES,
  )

  private val httpsClient: OkHttpClient = MediaTransferSecurity.httpsOnlyClient(okHttpClient)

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
      val safeMime = when {
        mimeType.contains("png", ignoreCase = true) -> "image/png"
        else -> "image/jpeg"
      }
      val file = MediaTransferSecurity.resolveConfinedFile(
        targetDir = getShareCacheDir(),
        rawBaseName = "share_${System.currentTimeMillis()}",
        mimeType = safeMime,
        fallbackPrefix = "share",
      )

      FileOutputStream(file).use { stream ->
        val format = if (safeMime == "image/png") {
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

      launchShareIntent(uri, safeMime, title)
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
      val file = MediaTransferSecurity.resolveConfinedFile(
        targetDir = getShareCacheDir(),
        rawBaseName = fileName,
        mimeType = mimeType,
        fallbackPrefix = "share",
      )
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
    var partialFile: File? = null
    try {
      val safeUrl = MediaTransferSecurity.validateHttpsMediaUrl(url)
      val request = Request.Builder()
        .url(safeUrl)
        .get()
        .build()

      val file = httpsClient.newCall(request).execute().use { response ->
        if (!response.request.url.isHttps) {
          throw IOException("Refused redirect to non-HTTPS URL")
        }
        if (!response.isSuccessful) {
          throw IOException("Media share download failed with HTTP ${response.code}")
        }
        val body = response.body
        val declaredLength = body.contentLength()
        if (declaredLength > maxShareBytes) {
          throw MediaSizeLimitExceededException(
            "Media Content-Length $declaredLength exceeds maximum allowed size of $maxShareBytes bytes",
          )
        }
        val target = MediaTransferSecurity.resolveConfinedFile(
          targetDir = getShareCacheDir(),
          rawBaseName = "share_${System.currentTimeMillis()}",
          mimeType = mimeType,
          fallbackPrefix = "share",
        )
        partialFile = target
        FileOutputStream(target).use { output ->
          body.byteStream().use { input ->
            MediaTransferSecurity.copyBounded(input, output, maxShareBytes)
          }
        }
        target
      }

      val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
      )
      launchShareIntent(uri, mimeType, title)
      Result.success(Unit)
    } catch (e: Exception) {
      partialFile?.let { runCatching { it.delete() } }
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

  internal fun getShareCacheDir(): File {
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
