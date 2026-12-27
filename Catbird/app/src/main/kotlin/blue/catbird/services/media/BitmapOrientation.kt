package blue.catbird.services.media

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.InputStream

/** Reads the EXIF orientation tag from [stream], closing it and defaulting to [ExifInterface.ORIENTATION_NORMAL]. */
internal fun readExifOrientation(stream: InputStream?): Int =
    runCatching {
        stream?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
    }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

/** Reads the EXIF orientation tag from raw image [bytes], defaulting to [ExifInterface.ORIENTATION_NORMAL]. */
internal fun readExifOrientation(bytes: ByteArray): Int =
    if (bytes.isEmpty()) {
        ExifInterface.ORIENTATION_NORMAL
    } else {
        readExifOrientation(ByteArrayInputStream(bytes))
    }

/** Returns true when [orientation] requires a rotation or flip pixel transform. */
internal fun requiresOrientationTransform(orientation: Int): Boolean =
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL,
        ExifInterface.ORIENTATION_FLIP_VERTICAL,
        ExifInterface.ORIENTATION_ROTATE_180,
        ExifInterface.ORIENTATION_ROTATE_90,
        ExifInterface.ORIENTATION_ROTATE_270,
        ExifInterface.ORIENTATION_TRANSPOSE,
        ExifInterface.ORIENTATION_TRANSVERSE,
        -> true
        else -> false
    }

/** Computes post-rotation `(width, height)` for an image with the given EXIF [orientation]. */
internal fun orientedDimensions(
    width: Int,
    height: Int,
    orientation: Int,
): Pair<Int, Int> =
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90,
        ExifInterface.ORIENTATION_ROTATE_270,
        ExifInterface.ORIENTATION_TRANSPOSE,
        ExifInterface.ORIENTATION_TRANSVERSE,
        -> height to width
        else -> width to height
    }

/** Applies the given EXIF [orientation] tag to this bitmap, recycling the source when a new bitmap is created. */
internal fun Bitmap.orient(orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
        ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(if (orientation == ExifInterface.ORIENTATION_TRANSPOSE) 90f else -90f)
            matrix.postScale(-1f, 1f)
        }
        else -> return this
    }
    return Bitmap.createBitmap(this, 0, 0, width, height, matrix, true).also { if (it !== this) recycle() }
}

/** Apply EXIF orientation before display or re-encoding; consumes the stream and the original bitmap. */
internal fun Bitmap.orientFrom(stream: InputStream?): Bitmap = orient(readExifOrientation(stream))
