package blue.catbird.feature.composer

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import blue.catbird.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class ExtractedVideoMetadata(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val mimeType: String,
    val thumbnailUri: Uri?,
)

@Singleton
open class VideoMetadataExtractor @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    open suspend fun extract(uri: Uri, contentResolver: ContentResolver): ExtractedVideoMetadata? = withContext(ioDispatcher) {
        val retriever = MediaMetadataRetriever()
        try {
            // 1. Get MIME type
            var mime = contentResolver.getType(uri)
            if (mime == null) {
                val path = uri.path.orEmpty().lowercase()
                mime = when {
                    path.endsWith(".mp4") -> "video/mp4"
                    path.endsWith(".mov") || path.endsWith(".quicktime") -> "video/quicktime"
                    path.endsWith(".webm") -> "video/webm"
                    path.endsWith(".gif") -> "image/gif"
                    else -> "video/mp4"
                }
            }

            // 2. Get file size
            var sizeBytes = 0L
            try {
                contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIndex != -1) {
                            sizeBytes = cursor.getLong(sizeIndex)
                        }
                    }
                }
            } catch (e: Exception) {
                Timber.w(e, "Could not query OpenableColumns.SIZE for $uri")
            }
            if (sizeBytes <= 0L) {
                try {
                    contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        sizeBytes = pfd.statSize
                    }
                } catch (e: Exception) {
                    Timber.w(e, "Could not query statSize for $uri")
                }
            }

            // 3. Extract duration, width, height, rotation via MediaMetadataRetriever
            retriever.setDataSource(context, uri)
            val durationStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val durationMs = durationStr?.toLongOrNull() ?: 0L

            val widthStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val heightStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val rotationStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)

            var width = widthStr?.toIntOrNull() ?: 0
            var height = heightStr?.toIntOrNull() ?: 0
            val rotation = rotationStr?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) {
                val temp = width
                width = height
                height = temp
            }

            // 4. Extract frame thumbnail
            var thumbnailUri: Uri? = null
            try {
                val frameBitmap = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.frameAtTime
                if (frameBitmap != null) {
                    val thumbFile = File(context.cacheDir, "thumb_${UUID.randomUUID()}.jpg")
                    FileOutputStream(thumbFile).use { out ->
                        frameBitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
                    }
                    frameBitmap.recycle()
                    thumbnailUri = Uri.fromFile(thumbFile)
                }
            } catch (e: Exception) {
                Timber.w(e, "Failed to extract thumbnail frame for video $uri")
            }

            ExtractedVideoMetadata(
                durationMs = durationMs,
                width = width,
                height = height,
                sizeBytes = sizeBytes,
                mimeType = mime,
                thumbnailUri = thumbnailUri,
            )
        } catch (e: Exception) {
            Timber.e(e, "Failed to extract metadata for video $uri")
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {}
        }
    }
}
