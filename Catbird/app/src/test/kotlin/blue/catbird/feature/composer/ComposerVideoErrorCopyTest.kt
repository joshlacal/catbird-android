package blue.catbird.feature.composer

import blue.catbird.services.posting.VideoChangedDuringUploadException
import blue.catbird.services.posting.VideoMultipartException
import blue.catbird.services.posting.VideoMultipartTransportException
import blue.catbird.services.posting.VideoTooLargeException
import blue.catbird.services.posting.VideoUploadRejectedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ComposerVideoErrorCopyTest {
    private fun transport(
        status: Int?,
        code: String? = null,
        retryable: Boolean = false,
        cause: Throwable? = null,
    ) = VideoMultipartTransportException(
        statusCode = status,
        code = code,
        serverMessage = null,
        retryable = retryable,
        cause = cause,
    )

    private fun publish(error: Throwable) = ComposerErrorCopy.publishErrorMessage(error, isOnline = true, canQueueOffline = true)

    @Test
    fun `multipart transport codes map to plain copy`() {
        val cases =
            mapOf(
                transport(401) to ComposerVideoErrorCopy.AUTHORIZATION,
                transport(403, "ServiceAuthDenied") to ComposerVideoErrorCopy.AUTHORIZATION,
                transport(400, "UploadForbidden") to ComposerVideoErrorCopy.AUTHORIZATION,
                transport(400, "TooManyOpenUploads") to ComposerVideoErrorCopy.TOO_MANY_OPEN_UPLOADS,
                transport(400, "DailyLimitExceeded") to ComposerVideoErrorCopy.DAILY_LIMIT,
                transport(400, "VideoTooLarge") to ComposerVideoErrorCopy.OVER_SERVICE_SIZE,
                transport(400, "VideoTooLong") to ComposerVideoErrorCopy.tooLong,
                transport(400, "UnsupportedContentType") to ComposerVideoErrorCopy.UNSUPPORTED_FORMAT,
                transport(400, "UploadExpired") to ComposerVideoErrorCopy.SESSION_ENDED,
                transport(400, "UploadAborted") to ComposerVideoErrorCopy.SESSION_ENDED,
                transport(404, "UploadNotFound") to ComposerVideoErrorCopy.SESSION_ENDED,
                transport(404) to ComposerVideoErrorCopy.UNSUPPORTED_ENDPOINT,
                transport(400, "MethodNotFound") to ComposerVideoErrorCopy.UNSUPPORTED_ENDPOINT,
                transport(400, "PartSizeMismatch") to ComposerVideoErrorCopy.GENERIC,
            )
        cases.forEach { (error, expected) ->
            assertEquals("${error.statusCode} ${error.code}", expected, publish(error))
            assertFalse(ComposerErrorCopy.isTransientNetworkError(error))
        }
    }

    @Test
    fun `multipart session failures map to plain copy`() {
        val cases =
            mapOf(
                VideoMultipartException.StartUncertain(SocketTimeoutException("timeout")) to ComposerVideoErrorCopy.START_UNCERTAIN,
                VideoMultipartException.SessionTerminal("expired") to ComposerVideoErrorCopy.SESSION_ENDED,
                VideoMultipartException.TransferTimedOut() to ComposerVideoErrorCopy.TRANSFER_TIMED_OUT,
                VideoMultipartException.InvalidPlan() to ComposerVideoErrorCopy.UNEXPECTED_RESPONSE,
                VideoMultipartException.InvalidReceipt() to ComposerVideoErrorCopy.UNEXPECTED_RESPONSE,
                VideoMultipartException.InvalidStatus() to ComposerVideoErrorCopy.UNEXPECTED_RESPONSE,
            )
        cases.forEach { (error, expected) ->
            assertEquals(error::class.simpleName, expected, publish(error))
            // Never replayed automatically (an uncertain start is not queued even with a network cause).
            assertFalse(error::class.simpleName, ComposerErrorCopy.isTransientNetworkError(error))
        }
    }

    @Test
    fun `local file and legacy route failures map to plain copy and are not queued`() {
        val changed = VideoChangedDuringUploadException(expected = 10, actual = 4)
        assertEquals(ComposerVideoErrorCopy.FILE_CHANGED, publish(changed))
        assertFalse(ComposerErrorCopy.isTransientNetworkError(changed))

        val tooLarge = VideoTooLargeException(400_000_000L)
        assertEquals(ComposerVideoErrorCopy.tooLarge, publish(tooLarge))
        assertFalse(ComposerErrorCopy.isTransientNetworkError(tooLarge))

        val unauthorized = VideoUploadRejectedException(401, "AuthRequired", null)
        assertEquals(ComposerVideoErrorCopy.AUTHORIZATION, publish(unauthorized))
        val badRequest = VideoUploadRejectedException(400, "InvalidRequest", "bad")
        assertEquals(ComposerVideoErrorCopy.GENERIC, publish(badRequest))
        assertFalse(ComposerErrorCopy.isTransientNetworkError(badRequest))
    }

    @Test
    fun `wrapped video failures are found through the cause chain`() {
        val wrapped = IllegalStateException("Failed to read video", VideoTooLargeException(null))
        assertEquals(ComposerVideoErrorCopy.tooLarge, publish(wrapped))
        assertEquals(ComposerVideoErrorCopy.tooLarge, ComposerErrorCopy.videoUploadErrorMessage(wrapped))
        assertEquals(ComposerVideoErrorCopy.GENERIC, ComposerErrorCopy.videoUploadErrorMessage(IllegalStateException("x")))
    }

    @Test
    fun `retryable and connection-level multipart failures stay queueable`() {
        val queueable =
            listOf(
                transport(503, "ServiceOverloaded", retryable = true),
                transport(429, retryable = true),
                transport(null, cause = UnknownHostException("video.bsky.app")),
                VideoUploadRejectedException(502, null, null),
            )
        queueable.forEach { error ->
            assertTrue(error.message, ComposerErrorCopy.isTransientNetworkError(error))
            // Falls through to the generic network/server copy, never the video-specific copy.
            val copy = publish(error)
            assertTrue(copy, copy.startsWith("Couldn't reach Bluesky.") || copy.startsWith("Bluesky is having trouble"))
        }
        assertFalse(ComposerErrorCopy.isTransientNetworkError(transport(null, cause = IllegalStateException("bad"))))
    }

    @Test
    fun `offline copy still wins over video copy`() {
        val message = ComposerErrorCopy.publishErrorMessage(transport(400, "DailyLimitExceeded"), isOnline = false, canQueueOffline = true)
        assertTrue(message.startsWith("You're offline."))
    }
}
