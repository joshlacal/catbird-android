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
import timber.log.Timber
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MediaDownloadService @Inject constructor(
  @ApplicationContext private val context: Context,
) {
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
      val extension = when {
        mimeType.contains("png") -> "png"
        mimeType.contains("gif") -> "gif"
        else -> "jpg"
      }
      val fileName = "$displayName.$extension"
      val format = if (mimeType.contains("png")) {
        Bitmap.CompressFormat.PNG
      } else {
        Bitmap.CompressFormat.JPEG
      }

      if (Build.VERSION.SDK_INT >= 29) {
        val contentValues = ContentValues().apply {
          put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
          put(MediaStore.Images.Media.MIME_TYPE, mimeType)
          put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Catbird")
          put(MediaStore.Images.Media.IS_PENDING, 1)
        }

        val uri = context.contentResolver.insert(
          MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
          contentValues,
        ) ?: return@withContext Result.failure(Exception("Failed to create MediaStore entry"))

        context.contentResolver.openOutputStream(uri)?.use { stream ->
          bitmap.compress(format, 95, stream)
        } ?: return@withContext Result.failure(Exception("Failed to open output stream"))

        contentValues.clear()
        contentValues.put(MediaStore.Images.Media.IS_PENDING, 0)
        context.contentResolver.update(uri, contentValues, null, null)

        showDownloadCompleteNotification(fileName)
        Result.success(uri.toString())
      } else {
        val picturesDir = File(
          Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
          "Catbird",
        )
        if (!picturesDir.exists()) picturesDir.mkdirs()
        val imageFile = File(picturesDir, fileName)
        imageFile.outputStream().use { stream ->
          bitmap.compress(format, 95, stream)
        }

        val contentValues = ContentValues().apply {
          put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
          put(MediaStore.Images.Media.MIME_TYPE, mimeType)
          @Suppress("DEPRECATION")
          put(MediaStore.Images.Media.DATA, imageFile.absolutePath)
        }

        val uri = context.contentResolver.insert(
          MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
          contentValues,
        ) ?: return@withContext Result.failure(Exception("Failed to create MediaStore entry"))

        showDownloadCompleteNotification(fileName)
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
      val extension = mimeType.substringAfterLast("/")
      val fileName = "$displayName.$extension"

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

        context.contentResolver.openOutputStream(uri)?.use { stream ->
          stream.write(bytes)
        } ?: return@withContext Result.failure(Exception("Failed to open output stream"))

        contentValues.clear()
        contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
        context.contentResolver.update(uri, contentValues, null, null)

        showDownloadCompleteNotification(fileName)
        Result.success(uri.toString())
      } else {
        val targetDir = if (isVideo) {
          File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Catbird")
        } else {
          File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Catbird")
        }
        if (!targetDir.exists()) targetDir.mkdirs()
        val targetFile = File(targetDir, fileName)
        targetFile.outputStream().use { stream ->
          stream.write(bytes)
        }

        val contentValues = ContentValues().apply {
          put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
          put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
          @Suppress("DEPRECATION")
          put(MediaStore.MediaColumns.DATA, targetFile.absolutePath)
        }

        val uri = context.contentResolver.insert(collection, contentValues)
          ?: return@withContext Result.failure(Exception("Failed to create MediaStore entry"))

        showDownloadCompleteNotification(fileName)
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
    try {
      showDownloadStartNotification(displayName)
      val extension = mimeType.substringAfterLast("/")
      val fileName = "$displayName.$extension"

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

        context.contentResolver.openOutputStream(uri)?.use { output ->
          URL(url).openStream().use { input ->
            input.copyTo(output)
          }
        } ?: return@withContext Result.failure(Exception("Failed to open output stream"))

        contentValues.clear()
        contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
        context.contentResolver.update(uri, contentValues, null, null)

        showDownloadCompleteNotification(fileName)
        Result.success(uri.toString())
      } else {
        val targetDir = if (isVideo) {
          File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Catbird")
        } else {
          File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Catbird")
        }
        if (!targetDir.exists()) targetDir.mkdirs()
        val targetFile = File(targetDir, fileName)
        targetFile.outputStream().use { output ->
          URL(url).openStream().use { input ->
            input.copyTo(output)
          }
        }

        val contentValues = ContentValues().apply {
          put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
          put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
          @Suppress("DEPRECATION")
          put(MediaStore.MediaColumns.DATA, targetFile.absolutePath)
        }

        val uri = context.contentResolver.insert(collection, contentValues)
          ?: return@withContext Result.failure(Exception("Failed to create MediaStore entry"))

        showDownloadCompleteNotification(fileName)
        Result.success(uri.toString())
      }
    } catch (e: Exception) {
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
}
