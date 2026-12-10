package blue.catbird.services.posting

import android.net.Uri
import blue.catbird.domain.model.PostVideo
import blue.catbird.feature.composer.ComposerErrorCopy
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.services.media.MediaCompressor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Orchestrator for the two-stage video pipeline in Catbird:
 * 1. Client-side transcoding via Media3 Transformer (0% -> 35% progress)
 * 2. ATProto video upload and server job status polling (35% -> 100% progress)
 */
@Singleton
class VideoUploadManager
    @Inject
    constructor(
        private val mediaCompressor: MediaCompressor,
        private val postingService: PostingService,
    ) {
        /**
         * Executes the complete two-stage video pipeline:
         * - Transcodes to 1080p H.264/AAC MP4 capped at the shared DraftPost video limits
         * - Uploads the transcoded output to Bluesky ATProto video service
         */
        fun processAndUploadVideo(
            sourceUri: Uri,
            postId: String,
        ): Flow<ComposerVideoState> =
            channelFlow {
                send(ComposerVideoState.Idle(sourceUri.toString()))

                // Stage 1: Transcode video (0.05 -> 0.35)
                send(ComposerVideoState.Transcoding(sourceUri.toString(), 0.05f))
                val compressResult =
                    mediaCompressor.compressVideo(sourceUri) { transcodeProgress ->
                        val mapped = 0.05f + (transcodeProgress * 0.30f)
                        trySend(ComposerVideoState.Transcoding(sourceUri.toString(), mapped))
                    }

                val compressed =
                    compressResult.getOrElse { error ->
                        Timber.e(error, "Video compression stage failed for $postId")
                        send(ComposerVideoState.Error(sourceUri.toString(), error.message ?: "Video transcoding failed"))
                        return@channelFlow
                    }

                var compressedFile: File? = compressed.file
                try {
                    // Stage 2: Upload to Bluesky ATProto (0.35 -> 1.0)
                    send(ComposerVideoState.Uploading(sourceUri.toString(), 0.35f))
                    val postVideo =
                        PostVideo(
                            uri = Uri.fromFile(compressed.file),
                            durationMs = compressed.durationMs,
                            width = compressed.width,
                            height = compressed.height,
                            sizeBytes = compressed.sizeBytes,
                            mimeType = compressed.mimeType,
                        )

                    val blob =
                        postingService.uploadVideo(postVideo) { uploadProgress ->
                            val overall = 0.35f + (uploadProgress * 0.65f)
                            trySend(ComposerVideoState.Uploading(sourceUri.toString(), overall))
                        }

                    send(
                        ComposerVideoState.Done(
                            uri = sourceUri.toString(),
                            jobId = "",
                            // Full blob (ref, mimeType, size) so publish can embed it without re-uploading.
                            blobJson = VideoBlobCodec.encode(blob),
                            width = compressed.width,
                            height = compressed.height,
                        ),
                    )
                } catch (e: Exception) {
                    Timber.e(e, "Video upload stage failed for $postId")
                    send(ComposerVideoState.Error(sourceUri.toString(), ComposerErrorCopy.videoUploadErrorMessage(e)))
                } finally {
                    try {
                        compressedFile?.delete()
                    } catch (e: Exception) {
                        Timber.w(e, "Failed to delete temporary compressed video file")
                    }
                }
            }
    }
