package blue.catbird.services.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.graphics.scale
import blue.catbird.di.DefaultDispatcher
import blue.catbird.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ImageCompressor
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        @param:DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) {
        /**
         * Compress an image from Uri for MLS group avatar or user avatar.
         * Target: Max dimension [maxDimension]px (default 512px for avatars), max size [maxBytes] (default 900KB).
         */
        suspend fun compressAvatar(
            uri: Uri,
            maxDimension: Int = 512,
            maxBytes: Int = 900 * 1024,
        ): Result<ByteArray> =
            withContext(ioDispatcher) {
                runCatching {
                    val inputStream =
                        context.contentResolver.openInputStream(uri)
                            ?: throw IllegalArgumentException("Cannot open stream for URI: $uri")
                    val rawBytes = inputStream.use { it.readBytes() }
                    compressByteArray(rawBytes, maxDimension, maxBytes)
                }
            }

        /**
         * In-memory bitmap scaling and iterative JPEG compression.
         */
        suspend fun compressByteArray(
            rawBytes: ByteArray,
            maxDimension: Int = 512,
            maxBytes: Int = 900 * 1024,
        ): ByteArray =
            withContext(defaultDispatcher) {
                if (rawBytes.isEmpty()) {
                    throw IllegalArgumentException("Input bytes cannot be empty")
                }

                val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOptions)
                val origWidth = boundsOptions.outWidth
                val origHeight = boundsOptions.outHeight

                if (origWidth <= 0 || origHeight <= 0) {
                    throw IllegalArgumentException("Invalid image dimensions")
                }

                // Calculate sample size
                var inSampleSize = 1
                var halfWidth = origWidth / 2
                var halfHeight = origHeight / 2
                while (halfWidth / inSampleSize >= maxDimension && halfHeight / inSampleSize >= maxDimension) {
                    inSampleSize *= 2
                }

                val decodeOptions =
                    BitmapFactory.Options().apply {
                        this.inSampleSize = inSampleSize
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }

                val decoded =
                    BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOptions)
                        ?: throw IllegalStateException("Failed to decode image bitmap")

                // Scale to exact target dimension maintaining aspect ratio
                val scale =
                    maxOf(
                        decoded.width.toFloat() / maxDimension,
                        decoded.height.toFloat() / maxDimension,
                        1f,
                    )
                val targetWidth = (decoded.width / scale).toInt().coerceAtLeast(1)
                val targetHeight = (decoded.height / scale).toInt().coerceAtLeast(1)

                val scaled =
                    if (decoded.width != targetWidth || decoded.height != targetHeight) {
                        decoded.scale(targetWidth, targetHeight).also {
                            if (it != decoded) decoded.recycle()
                        }
                    } else {
                        decoded
                    }

                try {
                    var quality = 85
                    var output = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, quality, output)

                    while (output.size() > maxBytes && quality > 20) {
                        quality -= 10
                        output = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, quality, output)
                    }

                    val finalBytes = output.toByteArray()
                    if (finalBytes.size > maxBytes) {
                        throw IllegalStateException("Image exceeds maximum allowed size (${finalBytes.size} > $maxBytes)")
                    }
                    finalBytes
                } finally {
                    scaled.recycle()
                }
            }
    }
