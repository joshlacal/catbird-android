package blue.catbird.services.media

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * Reads EXIF orientation tags from image streams and byte arrays and applies the corresponding
 * rotation/flip transforms and dimension swaps.
 */
object ImageOrientationNormalizer {
    fun readOrientation(inputStream: InputStream?): Int {
        if (inputStream == null) return ExifInterface.ORIENTATION_NORMAL
        return runCatching {
            inputStream.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }

    fun readOrientation(bytes: ByteArray): Int {
        if (bytes.isEmpty()) return ExifInterface.ORIENTATION_NORMAL
        return readOrientation(ByteArrayInputStream(bytes))
    }

    fun requiresTransform(orientation: Int): Boolean =
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL,
            ExifInterface.ORIENTATION_ROTATE_180,
            ExifInterface.ORIENTATION_FLIP_VERTICAL,
            ExifInterface.ORIENTATION_TRANSPOSE,
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_TRANSVERSE,
            ExifInterface.ORIENTATION_ROTATE_270,
            -> true
            else -> false
        }

    fun swapsDimensions(orientation: Int): Boolean =
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_ROTATE_270,
            ExifInterface.ORIENTATION_TRANSPOSE,
            ExifInterface.ORIENTATION_TRANSVERSE,
            -> true
            else -> false
        }

    fun orientedDimensions(
        width: Int,
        height: Int,
        orientation: Int,
    ): Pair<Int, Int> =
        if (swapsDimensions(orientation)) {
            height to width
        } else {
            width to height
        }

    fun transformMatrix(orientation: Int): Matrix? {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            else -> return null
        }
        return matrix
    }

    /**
     * Returns an upright [Bitmap] for [orientation], recycling [bitmap] if a new instance is created.
     */
    fun normalize(
        bitmap: Bitmap,
        orientation: Int,
    ): Bitmap {
        val matrix = transformMatrix(orientation) ?: return bitmap
        val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (transformed !== bitmap) {
            bitmap.recycle()
        }
        return transformed
    }

    fun normalize(
        bitmap: Bitmap,
        inputStream: InputStream?,
    ): Bitmap = normalize(bitmap, readOrientation(inputStream))

    fun normalize(
        bitmap: Bitmap,
        bytes: ByteArray,
    ): Bitmap = normalize(bitmap, readOrientation(bytes))
}
