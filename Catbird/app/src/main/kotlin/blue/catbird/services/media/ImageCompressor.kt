package blue.catbird.services.media

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.graphics.scale
import blue.catbird.di.DefaultDispatcher
import blue.catbird.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

data class CompressedImage(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CompressedImage) return false
        return width == other.width && height == other.height && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        return result
    }
}

@Singleton
class ImageCompressor
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        @param:DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) {
        /**
         * Streams an image from [uri] via [contentResolver], downsamples with `inSampleSize`,
         * bakes EXIF orientation before scaling, scales to [maxDimension], and compresses to JPEG
         * under [maxBytes] without loading the full raw file into memory.
         */
        suspend fun compressImage(
            uri: Uri,
            maxDimension: Int = 2048,
            maxBytes: Int = 1_000_000,
            contentResolver: ContentResolver = context.contentResolver,
        ): Result<CompressedImage> =
            withContext(ioDispatcher) {
                runCatching {
                    compressUriSync(contentResolver, uri, maxDimension, maxBytes)
                }.onFailure { if (it is CancellationException) throw it }
            }

        /**
         * Compress an image from Uri for MLS group avatar or user avatar.
         * Target: Max dimension [maxDimension]px (default 512px for avatars), max size [maxBytes] (default 900KB).
         */
        suspend fun compressAvatar(
            uri: Uri,
            maxDimension: Int = 512,
            maxBytes: Int = 900 * 1024,
        ): Result<ByteArray> = compressImage(uri, maxDimension, maxBytes).map { it.bytes }

        /**
         * In-memory bitmap downsampling, EXIF orientation baking, scaling, and iterative JPEG compression.
         */
        suspend fun compressByteArray(
            rawBytes: ByteArray,
            maxDimension: Int = 512,
            maxBytes: Int = 900 * 1024,
        ): ByteArray =
            withContext(defaultDispatcher) {
                compressByteArrayToImage(rawBytes, maxDimension, maxBytes).bytes
            }

        internal companion object {
            internal fun compressUriSync(
                contentResolver: ContentResolver,
                uri: Uri,
                maxDimension: Int = 2048,
                maxBytes: Int = 1_000_000,
            ): CompressedImage {
                val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                val boundsStream =
                    requireNotNull(contentResolver.openInputStream(uri)) {
                        "Cannot open stream for URI: $uri"
                    }
                boundsStream.use { raw ->
                    val buffered = BufferedInputStream(raw)
                    buffered.mark(1)
                    require(buffered.read() != -1) { "Input stream cannot be empty" }
                    buffered.reset()
                    BitmapFactory.decodeStream(buffered, null, boundsOptions)
                }

                val origWidth = boundsOptions.outWidth
                val origHeight = boundsOptions.outHeight
                require(origWidth > 0 && origHeight > 0) { "Invalid image dimensions" }

                val decodeOptions =
                    BitmapFactory.Options().apply {
                        inSampleSize = calculateInSampleSize(origWidth, origHeight, maxDimension)
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                val decodeStream =
                    requireNotNull(contentResolver.openInputStream(uri)) {
                        "Cannot open stream for URI: $uri"
                    }
                val decoded =
                    checkNotNull(decodeStream.use { BitmapFactory.decodeStream(it, null, decodeOptions) }) {
                        "Failed to decode image bitmap"
                    }

                return orientScaleAndCompress(
                    decoded = decoded,
                    exifStream = contentResolver.openInputStream(uri),
                    maxDimension = maxDimension,
                    maxBytes = maxBytes,
                )
            }

            internal fun compressByteArrayToImage(
                rawBytes: ByteArray,
                maxDimension: Int = 512,
                maxBytes: Int = 900 * 1024,
            ): CompressedImage {
                require(rawBytes.isNotEmpty()) { "Input bytes cannot be empty" }

                val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOptions)
                val origWidth = boundsOptions.outWidth
                val origHeight = boundsOptions.outHeight

                require(origWidth > 0 && origHeight > 0) { "Invalid image dimensions" }

                val decodeOptions =
                    BitmapFactory.Options().apply {
                        inSampleSize = calculateInSampleSize(origWidth, origHeight, maxDimension)
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }

                val decoded =
                    checkNotNull(BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOptions)) {
                        "Failed to decode image bitmap"
                    }

                return orientScaleAndCompress(
                    decoded = decoded,
                    exifStream = ByteArrayInputStream(rawBytes),
                    maxDimension = maxDimension,
                    maxBytes = maxBytes,
                )
            }

            private fun calculateInSampleSize(
                origWidth: Int,
                origHeight: Int,
                maxDimension: Int,
            ): Int {
                var inSampleSize = 1
                val longestEdge = maxOf(origWidth, origHeight)
                val shortestEdge = minOf(origWidth, origHeight)
                while (longestEdge / (inSampleSize * 2) >= maxDimension && shortestEdge / (inSampleSize * 2) >= 1) {
                    inSampleSize *= 2
                }
                return inSampleSize
            }

            private fun orientScaleAndCompress(
                decoded: Bitmap,
                exifStream: java.io.InputStream?,
                maxDimension: Int,
                maxBytes: Int,
            ): CompressedImage {
                var current = decoded
                return try {
                    current = current.orientFrom(exifStream)
                    val scale =
                        maxOf(
                            current.width.toFloat() / maxDimension,
                            current.height.toFloat() / maxDimension,
                            1f,
                        )
                    val targetWidth = (current.width / scale).roundToInt().coerceIn(1, maxDimension)
                    val targetHeight = (current.height / scale).roundToInt().coerceIn(1, maxDimension)

                    if (current.width != targetWidth || current.height != targetHeight) {
                        val scaled = current.scale(targetWidth, targetHeight)
                        if (scaled !== current) {
                            current.recycle()
                            current = scaled
                        }
                    }

                    var quality = 85
                    var output = ByteArrayOutputStream()
                    current.compress(Bitmap.CompressFormat.JPEG, quality, output)

                    while (output.size() > maxBytes && quality > 20) {
                        quality -= 10
                        output = ByteArrayOutputStream()
                        current.compress(Bitmap.CompressFormat.JPEG, quality, output)
                    }

                    val finalBytes = output.toByteArray()
                    check(finalBytes.size <= maxBytes) {
                        "Image exceeds maximum allowed size (${finalBytes.size} > $maxBytes)"
                    }
                    CompressedImage(
                        bytes = finalBytes,
                        width = current.width,
                        height = current.height,
                    )
                } finally {
                    current.recycle()
                }
            }
        }
    }
