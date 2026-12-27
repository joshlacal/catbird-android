package blue.catbird.feature.circles.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.net.toUri
import blue.catbird.di.IoDispatcher
import blue.catbird.services.media.ImageCompressor
import blue.catbird.services.media.orientFrom
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton

const val MAX_CIRCLE_ATTACHMENTS = 4
const val MAX_CIRCLE_ALT_TEXT_LENGTH = 1000
internal const val CIRCLE_PLAINTEXT_IMAGE_MIME = "image/jpeg"
internal const val CIRCLE_CIPHERTEXT_IMAGE_MIME = "application/octet-stream"
private const val MAX_CIRCLE_IMAGE_DIMENSION = 2048
private const val MAX_CIRCLE_IMAGE_BYTES = 975_000

data class CirclePendingAttachment(
    val id: String,
    val uriString: String,
    val altText: String = "",
)

data class PreparedCircleImage(
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
    val altText: String?,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PreparedCircleImage) return false
        return jpegBytes.contentEquals(other.jpegBytes) &&
            width == other.width &&
            height == other.height &&
            altText == other.altText
    }

    override fun hashCode(): Int {
        var result = jpegBytes.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + (altText?.hashCode() ?: 0)
        return result
    }
}

/**
 * Prepares picked Circle photos for upload: applies EXIF orientation to pixels, re-encodes through
 * [ImageCompressor] so no EXIF/GPS/TIFF/IPTC metadata survives into the ciphertext or plaintext blob,
 * and measures final pixel dimensions.
 */
@Singleton
class CircleMediaPrep
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val compressor: ImageCompressor,
        @param:IoDispatcher private val io: CoroutineDispatcher,
    ) {
        suspend fun prepare(attachment: CirclePendingAttachment): PreparedCircleImage =
            withContext(io) {
                val uri = attachment.uriString.toUri()
                val rawBytes =
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalArgumentException("Could not open selected photo.")
                val orientedBytes = orientIfNeeded(rawBytes)
                val compressed =
                    try {
                        compressor.compressByteArray(
                            rawBytes = orientedBytes,
                            maxDimension = MAX_CIRCLE_IMAGE_DIMENSION,
                            maxBytes = MAX_CIRCLE_IMAGE_BYTES,
                        )
                    } finally {
                        orientedBytes.fill(0)
                        if (orientedBytes !== rawBytes) rawBytes.fill(0)
                    }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(compressed, 0, compressed.size, bounds)
                check(bounds.outWidth > 0 && bounds.outHeight > 0) { "Prepared photo could not be read." }
                val alt =
                    attachment.altText
                        .trim()
                        .take(MAX_CIRCLE_ALT_TEXT_LENGTH)
                        .takeIf { it.isNotEmpty() }
                PreparedCircleImage(
                    jpegBytes = compressed,
                    width = bounds.outWidth,
                    height = bounds.outHeight,
                    altText = alt,
                )
            }

        private fun orientIfNeeded(rawBytes: ByteArray): ByteArray {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            check(bounds.outWidth > 0 && bounds.outHeight > 0) { "Selected file is not a valid image." }
            var sample = 1
            val edge = maxOf(bounds.outWidth, bounds.outHeight)
            while (edge / sample > MAX_CIRCLE_IMAGE_DIMENSION * 2) sample *= 2
            val decoded =
                BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?: throw IllegalStateException("Selected photo could not be decoded.")
            val oriented = decoded.orientFrom(ByteArrayInputStream(rawBytes))
            return try {
                val out = ByteArrayOutputStream()
                check(oriented.compress(Bitmap.CompressFormat.JPEG, 92, out)) { "Failed to re-encode photo." }
                out.toByteArray()
            } finally {
                if (oriented !== decoded) oriented.recycle()
                decoded.recycle()
            }
        }
    }
