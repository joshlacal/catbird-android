package blue.catbird.services.media

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MediaDownloadService internal constructor(
  private val context: Context,
  okHttpClient: OkHttpClient,
  private val maxDownloadBytes: Long,
) {
  @Inject
  constructor(
    @ApplicationContext context: Context,
    okHttpClient: OkHttpClient,
  ) : this(context, okHttpClient, MediaTransferSecurity.DEFAULT_MAX_MEDIA_BYTES)

  private val httpsClient: OkHttpClient = MediaTransferSecurity.httpsOnlyClient(okHttpClient)

  companion object {
    private const val CHANNEL_ID = "media_download"
    private const val CHANNEL_NAME = "Media Downloads"
    private const val TAG = "MediaDownloadService"
  }

  init {
    createNotificationChannel()
  }

  suspend fun saveBitmapToGallery(
    bitmap: Bitmap,
    displayName: String = "catbird_${System.currentTimeMillis()}",
    mimeType: String = "image/jpeg",
  ): Result<String> = withContext(Dispatchers.IO) {
    try {
      val safeMime = when {
        mimeType.contains("png", ignoreCase = true) -> "image/png"
        else -> "image/jpeg"
      }
      val fileName = MediaTransferSecurity.sanitizedFileName(displayName, safeMime, "catbird")
      val format = if (safeMime == "image/png") {
        Bitmap.CompressFormat.PNG
      } else {
        Bitmap.CompressFormat.JPEG
      }

      if (Build.VERSION.SDK_INT >= 29) {
        val contentValues = ContentValues().apply {
          put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
          put(MediaStore.Images.Media.MIME_TYPE, safeMime)
          put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Catbird")
          put(MediaStore.Images.Media.IS_PENDING, 1)
        }

        val uri = context.contentResolver.insert(
          MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
          contentValues,
        ) ?: return@withContext Result.failure(Exception("Failed to create MediaStore entry"))

        try {
          val stream = context.contentResolver.openOutputStream(uri)
            ?: throw IOException("Failed to open output stream")
          stream.use { output ->
            bitmap.compress(format, 95, output)
          }

          contentValues.clear()
          contentValues.put(MediaStore.Images.Media.IS_PENDING, 0)
          context.contentResolver.update(uri, contentValues, null, null)
        } catch (e: Throwable) {
          runCatching { context.contentResolver.delete(uri, null, null) }
          throw e
        }

        showDownloadCompleteNotification(fileName)
        Result.success(uri.toString())
      } else {
        val picturesDir = File(
          Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
          "Catbird",
        )
        val imageFile = MediaTransferSecurity.resolveConfinedFile(picturesDir, displayName, safeMime, "catbird")
        imageFile.outputStream().use { stream ->
          bitmap.compress(format, 95, stream)
        }

        val contentValues = ContentValues().apply {
          put(MediaStore.Images.Media.DISPLAY_NAME, imageFile.name)
          put(MediaStore.Images.Media.MIME_TYPE, safeMime)
          @Suppress("DEPRECATION")
          put(MediaStore.Images.Media.DATA, imageFile.absolutePath)
        }

        val uri = context.contentResolver.insert(
          MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
          contentValues,
        ) ?: return@withContext Result.failure(Exception("Failed to create MediaStore entry"))

        showDownloadCompleteNotification(imageFile.name)
        Result.success(uri.toString())
      }
    } catch (e: Exception) {
      Timber.e(e, "$TAG: Failed to save image")
      Result.failure(e)
    }
  }

  suspend fun saveBytesToGallery(
    bytes: ByteArray,
    displayName: String = "catbird_${System.currentTimeMillis()}",
    mimeType: String,
    isVideo: Boolean = false,
  ): Result<String> = withContext(Dispatchers.IO) {
    try {
      val fileName = MediaTransferSecurity.sanitizedFileName(displayName, mimeType, "catbird")

      val collection = if (isVideo) {
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
      } else {
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
      }

      if (Build.VERSION.SDK_INT >= 29) {
        val relativePath = if (isVideo) {
          "${Environment.DIRECTORY_MOVIES}/Catbird"
        } else {
          "${Environment.DIRECTORY_PICTURES}/Catbird"
        }

        val contentValues = ContentValues().apply {
          put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
          put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
          put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
          put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val uri = context.contentResolver.insert(collection, contentValues)
          ?: return@withContext Result.failure(Exception("Failed to create MediaStore entry"))

        try {
          val stream = context.contentResolver.openOutputStream(uri)
            ?: throw IOException("Failed to open output stream")
          stream.use { output ->
            output.write(bytes)
          }

          contentValues.clear()
          contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
          context.contentResolver.update(uri, contentValues, null, null)
        } catch (e: Throwable) {
          runCatching { context.contentResolver.delete(uri, null, null) }
          throw e
        }

        showDownloadCompleteNotification(fileName)
        Result.success(uri.toString())
      } else {
        val targetDir = if (isVideo) {
          File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Catbird")
        } else {
          File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Catbird")
        }
        val targetFile = MediaTransferSecurity.resolveConfinedFile(targetDir, displayName, mimeType, "catbird")
        targetFile.outputStream().use { stream ->
          stream.write(bytes)
        }

        val contentValues = ContentValues().apply {
          put(MediaStore.MediaColumns.DISPLAY_NAME, targetFile.name)
          put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
          @Suppress("DEPRECATION")
          put(MediaStore.MediaColumns.DATA, targetFile.absolutePath)
        }

        val uri = context.contentResolver.insert(collection, contentValues)
          ?: return@withContext Result.failure(Exception("Failed to create MediaStore entry"))

        showDownloadCompleteNotification(targetFile.name)
        Result.success(uri.toString())
      }
    } catch (e: Exception) {
      Timber.e(e, "$TAG: Failed to save media")
      Result.failure(e)
    }
  }

  suspend fun downloadAndSaveFromUrl(
    url: String,
    displayName: String = "catbird_${System.currentTimeMillis()}",
    mimeType: String,
    isVideo: Boolean = false,
  ): Result<String> = withContext(Dispatchers.IO) {
    var notifiedFileName: String? = null
    try {
      val safeUrl = MediaTransferSecurity.validateHttpsMediaUrl(url)
      val fileName = MediaTransferSecurity.sanitizedFileName(displayName, mimeType, "catbird")
      notifiedFileName = fileName
      showDownloadStartNotification(fileName)

      val request = Request.Builder()
        .url(safeUrl)
        .get()
        .build()

      httpsClient.newCall(request).execute().use { response ->
        if (!response.request.url.isHttps) {
          throw IOException("Refused redirect to non-HTTPS URL")
        }
        if (!response.isSuccessful) {
          throw IOException("Media download failed with HTTP ${response.code}")
        }
        val body = response.body
        val declaredLength = body.contentLength()
        if (declaredLength > maxDownloadBytes) {
          throw MediaSizeLimitExceededException(
            "Media Content-Length $declaredLength exceeds maximum allowed size of $maxDownloadBytes bytes",
          )
        }

        val collection = if (isVideo) {
          MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
          MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

        if (Build.VERSION.SDK_INT >= 29) {
          val relativePath = if (isVideo) {
            "${Environment.DIRECTORY_MOVIES}/Catbird"
          } else {
            "${Environment.DIRECTORY_PICTURES}/Catbird"
          }

          val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
          }

          val uri = context.contentResolver.insert(collection, contentValues)
            ?: return@withContext Result.failure(Exception("Failed to create MediaStore entry"))

          try {
            val output = context.contentResolver.openOutputStream(uri)
              ?: throw IOException("Failed to open output stream")
            output.use { out ->
              body.byteStream().use { input ->
                MediaTransferSecurity.copyBounded(input, out, maxDownloadBytes)
              }
            }

            contentValues.clear()
            contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
            context.contentResolver.update(uri, contentValues, null, null)
          } catch (e: Throwable) {
            runCatching { context.contentResolver.delete(uri, null, null) }
            throw e
          }

          showDownloadCompleteNotification(fileName)
          Result.success(uri.toString())
        } else {
          val targetDir = if (isVideo) {
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Catbird")
          } else {
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Catbird")
          }
          val targetFile = MediaTransferSecurity.resolveConfinedFile(targetDir, displayName, mimeType, "catbird")
          try {
            targetFile.outputStream().use { output ->
              body.byteStream().use { input ->
                MediaTransferSecurity.copyBounded(input, output, maxDownloadBytes)
              }
            }
          } catch (e: Throwable) {
            runCatching { targetFile.delete() }
            throw e
          }

          val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, targetFile.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            @Suppress("DEPRECATION")
            put(MediaStore.MediaColumns.DATA, targetFile.absolutePath)
          }

          val uri = context.contentResolver.insert(collection, contentValues)
            ?: run {
              runCatching { targetFile.delete() }
              return@withContext Result.failure(Exception("Failed to create MediaStore entry"))
            }

          showDownloadCompleteNotification(targetFile.name)
          Result.success(uri.toString())
        }
      }
    } catch (e: Exception) {
      notifiedFileName?.let(::cancelDownloadNotification)
      Timber.e(e, "$TAG: Failed to download media from URL")
      Result.failure(e)
    }
  }

  private fun createNotificationChannel() {
    val channel = NotificationChannel(
      CHANNEL_ID,
      CHANNEL_NAME,
      NotificationManager.IMPORTANCE_LOW,
    ).apply {
      description = "Notifications for media downloads"
    }
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(channel)
  }

  private fun showDownloadStartNotification(fileName: String) {
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.stat_sys_download)
      .setContentTitle("Downloading media")
      .setContentText(fileName)
      .setProgress(0, 0, true)
      .setOngoing(true)
      .build()

    val manager = context.getSystemService(NotificationManager::class.java)
    manager.notify(fileName.hashCode(), notification)
  }

  private fun showDownloadCompleteNotification(fileName: String) {
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.stat_sys_download_done)
      .setContentTitle("Download complete")
      .setContentText(fileName)
      .setAutoCancel(true)
      .build()

    val manager = context.getSystemService(NotificationManager::class.java)
    manager.notify(fileName.hashCode(), notification)
  }

  private fun cancelDownloadNotification(fileName: String) {
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.cancel(fileName.hashCode())
  }
}
