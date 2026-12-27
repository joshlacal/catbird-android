package blue.catbird.feature.composer

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.graphics.scale
import blue.catbird.services.media.ImageCompressor
import blue.catbird.services.media.orientFrom
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

internal fun Context.processAndSaveImage(
    uri: Uri,
    contentResolver: ContentResolver,
): Triple<File, Int, Int> {
    val compressed =
        ImageCompressor.compressUriSync(
            contentResolver = contentResolver,
            uri = uri,
            maxDimension = 2048,
            maxBytes = 1_000_000,
        )
    val outFile = File(cacheDir, "img_${UUID.randomUUID()}.jpg")
    var written = false
    try {
        FileOutputStream(outFile).use { it.write(compressed.bytes) }
        written = true
        return Triple(outFile, compressed.width, compressed.height)
    } finally {
        if (!written) outFile.delete()
    }
}

internal fun ContentResolver.decodeComposerPhoto(uri: Uri): Bitmap {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }

    val srcWidth = options.outWidth
    val srcHeight = options.outHeight
    val longestEdge = maxOf(srcWidth, srcHeight)
    val maxEdge = 2048

    var sampleSize = 1
    while (longestEdge / sampleSize > maxEdge) {
        sampleSize *= 2
    }

    val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val decoded =
        openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOptions)
        } ?: error("Failed to decode the photo")

    val bitmap = decoded.orientFrom(openInputStream(uri))
    val currentWidth = bitmap.width
    val currentHeight = bitmap.height
    return if (currentWidth > maxEdge || currentHeight > maxEdge) {
        val ratio = currentWidth.toFloat() / currentHeight.toFloat()
        val (tw, th) =
            if (currentWidth > currentHeight) {
                maxEdge to (maxEdge / ratio).toInt().coerceAtLeast(1)
            } else {
                (maxEdge * ratio).toInt().coerceAtLeast(1) to maxEdge
            }
        bitmap.scale(tw, th).also {
            if (it != bitmap) bitmap.recycle()
        }
    } else {
        bitmap
    }
}

internal fun Context.saveComposerPhoto(photo: Bitmap): Triple<File, Int, Int> {
    val outFile = File(cacheDir, "img_${UUID.randomUUID()}.jpg")
    var written = false
    try {
        photo.writeComposerJpeg(outFile)
        written = true
        return Triple(outFile, photo.width, photo.height)
    } finally {
        if (!written) outFile.delete()
    }
}

private fun Bitmap.writeComposerJpeg(file: File) {
    for (quality in 90 downTo 10 step 10) {
        val buffer = ByteArrayOutputStream()
        check(compress(Bitmap.CompressFormat.JPEG, quality, buffer))
        if (buffer.size() <= 1_000_000 || quality == 10) {
            FileOutputStream(file).use { buffer.writeTo(it) }
            return
        }
    }
    error("Could not encode the photo")
}
