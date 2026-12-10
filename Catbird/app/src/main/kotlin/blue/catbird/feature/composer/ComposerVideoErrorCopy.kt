package blue.catbird.feature.composer

import blue.catbird.domain.model.DraftPost
import blue.catbird.services.posting.VideoChangedDuringUploadException
import blue.catbird.services.posting.VideoMultipartException
import blue.catbird.services.posting.VideoMultipartTransportException
import blue.catbird.services.posting.VideoTooLargeException
import blue.catbird.services.posting.VideoUploadRejectedException

/**
 * Plain-language copy and offline-queue classification for video upload failures, mirroring
 * iOS PostComposerErrorCopy.swift:28-48. Used by [ComposerErrorCopy].
 */
internal object ComposerVideoErrorCopy {
    private const val KEPT = "Your attachment is still here"
    private const val HTTP_UNAUTHORIZED = 401
    private const val HTTP_FORBIDDEN = 403
    private const val HTTP_TIMEOUT = 408
    private const val HTTP_TOO_MANY = 429
    private val SERVER_ERRORS = 500..599
    private val AUTH_CODES = setOf("AuthRequired", "ExpiredToken", "InvalidToken", "ServiceAuthDenied", "UploadForbidden")
    private val SESSION_ENDED_CODES = setOf("UploadExpired", "UploadAborted", "UploadFailed", "UploadNotFound")

    const val AUTHORIZATION = "Your account couldn't authorize this video upload. Your draft has been kept."
    const val GENERIC = "Couldn't upload your video. $KEPT; try again later."
    const val SESSION_ENDED = "The previous video upload ended. $KEPT; retry to start a new attempt."
    const val START_UNCERTAIN =
        "The video service may have started this upload, but its answer was lost. $KEPT; retry to start again."
    const val TRANSFER_TIMED_OUT = "Your video is taking too long to upload. $KEPT; try again."
    const val UNEXPECTED_RESPONSE = "The video service returned an unexpected response. $KEPT; try again later."
    const val UNSUPPORTED_ENDPOINT = "The video service can't accept this upload right now. $KEPT; try again later."
    const val TOO_MANY_OPEN_UPLOADS = "You have too many video uploads in progress. Wait for them to finish, then try again."
    const val DAILY_LIMIT = "You've reached today's video upload limit. Your draft has been kept; try again tomorrow."
    const val FILE_CHANGED = "The video file changed while it was uploading. $KEPT; try again."
    const val UNSUPPORTED_FORMAT = "This video format isn't supported. Choose another video."
    val tooLarge: String get() = "This video is too large. Videos must be ${DraftPost.MAX_VIDEO_SIZE_MB} MB or smaller."
    val tooLong: String get() = "This video is too long. Videos must be ${DraftPost.maxVideoDurationLabel} or shorter."
    const val OVER_SERVICE_SIZE =
        "This video is larger than the video service accepts today, possibly over your daily allowance. Your draft has been kept."

    /**
     * Whether [error] (one link of a cause chain) is a retryable video-service failure, a definite
     * non-network failure, or not a video upload type at all (null: let the generic rules decide).
     * [VideoChangedDuringUploadException] is an IOException only so HTTP body writers propagate it;
     * it is a local file problem, never offline.
     */
    fun transientVerdict(error: Throwable): Boolean? =
        when (error) {
            is VideoMultipartTransportException ->
                error.retryable || (error.statusCode == null && error.cause?.let(ComposerErrorCopy::isTransientNetworkError) == true)
            is VideoUploadRejectedException -> isRetryableStatus(error.statusCode)
            is VideoMultipartException, is VideoChangedDuringUploadException, is VideoTooLargeException -> false
            else -> null
        }

    /** Copy for the first video upload failure in [error]'s cause chain, or null when there is none. */
    fun message(error: Throwable?): String? {
        var current = error
        while (current != null) {
            val copy =
                when (current) {
                    is VideoMultipartTransportException -> transportMessage(current)
                    is VideoMultipartException -> multipartMessage(current)
                    is VideoUploadRejectedException -> rejectedMessage(current)
                    is VideoTooLargeException -> tooLarge
                    is VideoChangedDuringUploadException -> FILE_CHANGED
                    else -> null
                }
            if (copy != null) return copy
            current = current.cause
        }
        return null
    }

    private fun isRetryableStatus(status: Int): Boolean = status == HTTP_TIMEOUT || status == HTTP_TOO_MANY || status in SERVER_ERRORS

    private fun isAuthFailure(
        status: Int?,
        code: String?,
    ): Boolean = status == HTTP_UNAUTHORIZED || status == HTTP_FORBIDDEN || code in AUTH_CODES

    private fun multipartMessage(error: VideoMultipartException): String =
        when (error) {
            is VideoMultipartException.StartUncertain -> START_UNCERTAIN
            is VideoMultipartException.SessionTerminal -> SESSION_ENDED
            is VideoMultipartException.TransferTimedOut -> TRANSFER_TIMED_OUT
            is VideoMultipartException.InvalidPlan,
            is VideoMultipartException.InvalidReceipt,
            is VideoMultipartException.InvalidStatus,
            -> UNEXPECTED_RESPONSE
        }

    private fun transportMessage(error: VideoMultipartTransportException): String =
        when {
            isAuthFailure(error.statusCode, error.code) -> AUTHORIZATION
            error.code == "TooManyOpenUploads" -> TOO_MANY_OPEN_UPLOADS
            error.code == "DailyLimitExceeded" -> DAILY_LIMIT
            error.code == "VideoTooLarge" -> OVER_SERVICE_SIZE
            error.code == "VideoTooLong" -> tooLong
            error.code == "UnsupportedContentType" -> UNSUPPORTED_FORMAT
            error.code in SESSION_ENDED_CODES -> SESSION_ENDED
            error.isUnsupportedEndpoint -> UNSUPPORTED_ENDPOINT
            else -> GENERIC
        }

    private fun rejectedMessage(error: VideoUploadRejectedException): String =
        if (isAuthFailure(error.statusCode, error.error)) AUTHORIZATION else GENERIC
}
