package blue.catbird.feature.chat

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import blue.catbird.services.media.orientFrom
import java.io.ByteArrayOutputStream

internal class ChatPhoto(
    val jpeg: ByteArray,
    val width: Int,
    val height: Int,
)

internal fun prepareChatPhoto(
    resolver: ContentResolver,
    uri: Uri,
): ChatPhoto {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Invalid photo dimensions" }
    val options = BitmapFactory.Options()
    var sample = 1
    val edge = maxOf(bounds.outWidth, bounds.outHeight)
    while (edge / sample > 2048) sample *= 2
    options.inSampleSize = sample
    val decoded =
        requireNotNull(resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }) {
            "Could not decode photo"
        }
    val bitmap = decoded.orientFrom(resolver.openInputStream(uri))
    try {
        for (quality in 90 downTo 0 step 10) {
            val jpeg = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, jpeg)) { "Could not compress photo" }
            if (jpeg.size() <= 1_000_000) return ChatPhoto(jpeg.toByteArray(), bitmap.width, bitmap.height)
        }
        error("The photo is too large to send.")
    } finally {
        bitmap.recycle()
    }
}
