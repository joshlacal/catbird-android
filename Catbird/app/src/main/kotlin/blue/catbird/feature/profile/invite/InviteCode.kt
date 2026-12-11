package blue.catbird.feature.profile.invite

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import blue.catbird.petrel.core.types.ATIdentifier
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import java.net.URI
import java.net.URISyntaxException

internal fun scannedProfile(payload: String?): String? {
    val raw = payload.orEmpty().trim()
    val uri =
        try {
            URI(if ("://" in raw) raw else "https://$raw")
        } catch (_: URISyntaxException) {
            null
        }
    if (uri == null || !uri.isBlueskyOrigin()) return null
    val segments = uri.path.trim('/').split('/')
    return if (segments.size == 2 && segments.first().equals("profile", true)) {
        segments.last().trimStart('@').takeIf(ATIdentifier::isValid)
    } else {
        null
    }
}

private fun URI.isBlueskyOrigin(): Boolean {
    val web = scheme.equals("https", true) || scheme.equals("http", true)
    val bluesky = host.equals("bsky.app", true) || host.equals("www.bsky.app", true)
    return web && bluesky && userInfo == null && port == -1
}

internal fun readQrProfile(bitmap: Bitmap): String? {
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(bitmap.width, bitmap.height, pixels)))
    val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true)
    return try {
        scannedProfile(MultiFormatReader().decode(image, hints).text)
    } catch (_: ReaderException) {
        null
    }
}

internal fun readQrPhoto(
    resolver: ContentResolver,
    uri: Uri,
): String? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    if (options.outWidth <= 0 || options.outHeight <= 0) return null
    options.inJustDecodeBounds = false
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 2048) {
        options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
    }
    return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }?.let { bitmap ->
        try {
            readQrProfile(bitmap)
        } finally {
            bitmap.recycle()
        }
    }
}
