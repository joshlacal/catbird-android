package blue.catbird.services.media

import android.graphics.Bitmap
import androidx.exifinterface.media.ExifInterface
import java.io.InputStream

/**
 * Facade delegating EXIF orientation reads, dimension swaps, and bitmap normalization to the
 * shared [BitmapOrientation] helpers.
 */
object ImageOrientationNormalizer {
    fun readOrientation(inputStream: InputStream?): Int = readExifOrientation(inputStream)

    fun readOrientation(bytes: ByteArray): Int = readExifOrientation(bytes)

    fun requiresTransform(orientation: Int): Boolean = requiresOrientationTransform(orientation)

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

    /**
     * Returns an upright [Bitmap] for [orientation], recycling [bitmap] if a new instance is created.
     */
    fun normalize(
        bitmap: Bitmap,
        orientation: Int,
    ): Bitmap = bitmap.orient(orientation)

    fun normalize(
        bitmap: Bitmap,
        inputStream: InputStream?,
    ): Bitmap = bitmap.orientFrom(inputStream)

    fun normalize(
        bitmap: Bitmap,
        bytes: ByteArray,
    ): Bitmap = bitmap.orient(readExifOrientation(bytes))
}
