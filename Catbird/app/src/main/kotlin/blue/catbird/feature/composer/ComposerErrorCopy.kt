package blue.catbird.feature.composer

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Maps technical publishing and target-fetch failures to plain-language copy
 * and classifies transient transport errors eligible for offline queueing.
 */
object ComposerErrorCopy {
    fun isTransientNetworkError(error: Throwable?): Boolean {
        if (error == null) return false
        var current: Throwable? = error
        while (current != null) {
            ComposerVideoErrorCopy.transientVerdict(current)?.let { return it }
            if (current is IOException ||
                current is UnknownHostException ||
                current is SocketTimeoutException ||
                current is ConnectException
            ) {
                return true
            }
            val msg = current.message?.lowercase().orEmpty()
            if (msg.contains("timeout") ||
                msg.contains("timed out") ||
                msg.contains("unable to resolve host") ||
                msg.contains("failed to connect") ||
                msg.contains("network is unreachable") ||
                msg.contains("connection reset") ||
                msg.contains("connection aborted") ||
                msg.contains("no address associated") ||
                msg.contains("http 502") ||
                msg.contains("http 503") ||
                msg.contains("http 504") ||
                msg.contains("http 429") ||
                msg.contains("offline")
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }

    fun publishErrorMessage(
        error: Throwable?,
        isOnline: Boolean,
        canQueueOffline: Boolean = false,
    ): String {
        if (!isOnline) {
            return if (canQueueOffline) {
                "You're offline. Queue this post to send automatically when you're back online, or save it as a draft."
            } else {
                "You're offline. Save a draft now and publish once your connection returns."
            }
        }

        val videoCopy = if (isTransientNetworkError(error)) null else ComposerVideoErrorCopy.message(error)
        val msg = error?.message?.lowercase().orEmpty()
        return when {
            videoCopy != null -> videoCopy

            msg.contains("not authenticated") ||
                msg.contains("invalid_token") ||
                msg.contains("expired_token") ||
                msg.contains("http 401") -> {
                "Your session expired. Save a draft and sign in again before posting."
            }

            msg.contains("http 429") || msg.contains("ratelimit") || msg.contains("rate limit") -> {
                "You're posting too quickly. Wait a moment and try again."
            }

            msg.contains("http 400") || msg.contains("invalidrequest") || msg.contains("bad request") -> {
                "Bluesky couldn't accept this post. Check your text or attachments and try again."
            }

            msg.contains("http 500") || msg.contains("http 502") || msg.contains("http 503") || msg.contains("http 504") -> {
                "Bluesky is having trouble right now. Try again shortly or save a draft."
            }

            isTransientNetworkError(error) -> {
                if (canQueueOffline) {
                    "Couldn't reach Bluesky. Try again, queue it to send automatically, or save a draft."
                } else {
                    "Couldn't reach Bluesky. Check your connection and try again, or save a draft."
                }
            }

            else -> "Couldn't publish your post. Try again or save it as a draft."
        }
    }

    /** Composer attachment copy for a failed pre-upload of a video (never a raw exception message). */
    fun videoUploadErrorMessage(error: Throwable?): String = ComposerVideoErrorCopy.message(error) ?: ComposerVideoErrorCopy.GENERIC

    fun targetLoadMessage(
        error: Throwable?,
        isReplying: Boolean,
        isOnline: Boolean,
    ): String {
        if (!isOnline) {
            return if (isReplying) {
                "You're offline, so we couldn't load the post you're replying to."
            } else {
                "You're offline, so we couldn't load the post you're quoting."
            }
        }
        val msg = error?.message?.lowercase().orEmpty()
        if (msg.contains("not found") || msg.contains("404")) {
            return "The original post couldn't be found — it may have been deleted."
        }
        return if (isReplying) {
            "Couldn't load the post you're replying to. Try again or post as a new post."
        } else {
            "Couldn't load the post you're quoting. Try again or post without the quote."
        }
    }
}
