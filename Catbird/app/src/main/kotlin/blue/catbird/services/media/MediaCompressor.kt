package blue.catbird.services.media

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.model.DraftPost
import blue.catbird.feature.composer.VideoMetadataExtractor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

data class CompressedVideoResult(
    val file: File,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val sizeBytes: Long,
    val mimeType: String = "video/mp4",
)

/**
 * Media3 Transformer video transcoding engine for Bluesky ATProto compliance.
 *
 * Enforces:
 * - H.264 (AVC) video encoding & AAC stereo audio
 * - Max 1080p resolution scaling with even pixel dimensions
 * - Target 4.0 Mbps bitrate with 2.5 Mbps two-pass fallback for oversized videos
 * - Duration clipping and output size cap at the shared DraftPost video limits
 * - Real-time progress reporting and coroutine cancellation cleanup
 */
@Singleton
class MediaCompressor
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val metadataExtractor: VideoMetadataExtractor,
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) {
        companion object {
            const val TARGET_VIDEO_BITRATE = 4_000_000 // 4 Mbps
            const val FALLBACK_VIDEO_BITRATE = 2_500_000 // 2.5 Mbps fallback
            const val MAX_DIMENSION = 1080
        }

        @OptIn(UnstableApi::class)
        suspend fun compressVideo(
            inputUri: Uri,
            onProgress: ((Float) -> Unit)? = null,
        ): Result<CompressedVideoResult> =
            withContext(ioDispatcher) {
                runCatching {
                    val metadata =
                        metadataExtractor.extract(inputUri, context.contentResolver)
                            ?: throw IllegalArgumentException("Could not extract video metadata from $inputUri")

                    val targetResolution = calculateTargetResolution(metadata.width, metadata.height)
                    val durationToUse = metadata.durationMs.coerceAtMost(DraftPost.MAX_VIDEO_DURATION_MS)

                    // Pass 1: Standard 4Mbps transcode
                    val outputFile = File(context.cacheDir, "transcode_${UUID.randomUUID()}.mp4")
                    executeTranscode(
                        inputUri = inputUri,
                        outputFile = outputFile,
                        targetWidth = targetResolution.first,
                        targetHeight = targetResolution.second,
                        clipEndMs = if (metadata.durationMs > DraftPost.MAX_VIDEO_DURATION_MS) DraftPost.MAX_VIDEO_DURATION_MS else null,
                        targetBitrate = TARGET_VIDEO_BITRATE,
                        onProgress = onProgress,
                    )

                    // Safety check: if the output exceeds the size limit, do Pass 2 fallback with 2.5Mbps
                    val finalFile =
                        if (outputFile.length() > DraftPost.MAX_VIDEO_SIZE_BYTES) {
                            Timber.w("Pass 1 output ${outputFile.length()} bytes exceeds the video size limit. Starting Pass 2 fallback...")
                            outputFile.delete()
                            val fallbackFile = File(context.cacheDir, "transcode_fallback_${UUID.randomUUID()}.mp4")
                            executeTranscode(
                                inputUri = inputUri,
                                outputFile = fallbackFile,
                                targetWidth = targetResolution.first,
                                targetHeight = targetResolution.second,
                                clipEndMs =
                                    if (metadata.durationMs >
                                        DraftPost.MAX_VIDEO_DURATION_MS
                                    ) {
                                        DraftPost.MAX_VIDEO_DURATION_MS
                                    } else {
                                        null
                                    },
                                targetBitrate = FALLBACK_VIDEO_BITRATE,
                                onProgress = onProgress,
                            )
                            fallbackFile
                        } else {
                            outputFile
                        }

                    val finalSize = finalFile.length()
                    if (finalSize > DraftPost.MAX_VIDEO_SIZE_BYTES) {
                        finalFile.delete()
                        throw IllegalStateException(
                            "Compressed video ($finalSize bytes) exceeds the ${DraftPost.MAX_VIDEO_SIZE_MB} MB limit.",
                        )
                    }

                    CompressedVideoResult(
                        file = finalFile,
                        width = targetResolution.first,
                        height = targetResolution.second,
                        durationMs = durationToUse,
                        sizeBytes = finalFile.length(),
                        mimeType = "video/mp4",
                    )
                }
            }

        @OptIn(UnstableApi::class)
        private suspend fun executeTranscode(
            inputUri: Uri,
            outputFile: File,
            targetWidth: Int,
            targetHeight: Int,
            clipEndMs: Long?,
            targetBitrate: Int,
            onProgress: ((Float) -> Unit)?,
        ): Unit =
            suspendCancellableCoroutine { continuation ->
                val mediaItemBuilder = MediaItem.Builder().setUri(inputUri)
                if (clipEndMs != null && clipEndMs > 0L) {
                    mediaItemBuilder.setClippingConfiguration(
                        MediaItem.ClippingConfiguration
                            .Builder()
                            .setEndPositionMs(clipEndMs)
                            .build(),
                    )
                }
                val mediaItem = mediaItemBuilder.build()

                val videoEffects =
                    listOf(
                        Presentation.createForWidthAndHeight(
                            targetWidth,
                            targetHeight,
                            Presentation.LAYOUT_SCALE_TO_FIT,
                        ),
                    )
                val editedMediaItem =
                    EditedMediaItem
                        .Builder(mediaItem)
                        .setEffects(Effects(emptyList(), videoEffects))
                        .build()

                val listener =
                    object : Transformer.Listener {
                        override fun onCompleted(
                            composition: Composition,
                            exportResult: ExportResult,
                        ) {
                            if (continuation.isActive) {
                                continuation.resume(Unit)
                            }
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) {
                            outputFile.delete()
                            if (continuation.isActive) {
                                continuation.resumeWithException(exportException)
                            }
                        }
                    }

                val transformer =
                    Transformer
                        .Builder(context)
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .setEncoderFactory(
                            DefaultEncoderFactory
                                .Builder(context)
                                .setRequestedVideoEncoderSettings(
                                    VideoEncoderSettings
                                        .Builder()
                                        .setBitrate(targetBitrate)
                                        .build(),
                                ).build(),
                        ).addListener(listener)
                        .build()

                continuation.invokeOnCancellation {
                    try {
                        transformer.cancel()
                        outputFile.delete()
                    } catch (e: Exception) {
                        Timber.e(e, "Error cancelling video transformation")
                    }
                }

                transformer.start(editedMediaItem, outputFile.absolutePath)

                // Progress polling loop in background
                if (onProgress != null) {
                    val progressHolder = ProgressHolder()
                    val progressJob =
                        kotlinx.coroutines.CoroutineScope(continuation.context).launch(Dispatchers.Main) {
                            while (continuation.isActive) {
                                val state = transformer.getProgress(progressHolder)
                                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                                    onProgress(progressHolder.progress / 100f)
                                }
                                delay(100)
                            }
                        }
                    continuation.invokeOnCancellation {
                        progressJob.cancel()
                    }
                }
            }

        fun calculateTargetResolution(
            srcWidth: Int,
            srcHeight: Int,
        ): Pair<Int, Int> {
            if (srcWidth <= 0 || srcHeight <= 0) return Pair(1280, 720)

            var w = srcWidth
            var h = srcHeight

            if (w > MAX_DIMENSION || h > MAX_DIMENSION) {
                val aspect = w.toFloat() / h.toFloat()
                if (w >= h) {
                    w = MAX_DIMENSION
                    h = (w / aspect).roundToInt()
                } else {
                    h = MAX_DIMENSION
                    w = (h * aspect).roundToInt()
                }
            }

            // Enforce even dimensions for H.264 macroblock alignment
            if (w % 2 != 0) w -= 1
            if (h % 2 != 0) h -= 1

            return Pair(w.coerceAtLeast(16), h.coerceAtLeast(16))
        }
    }
