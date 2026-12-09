package blue.catbird.domain.error

import androidx.compose.runtime.Immutable
import blue.catbird.domain.feed.FeedError
import blue.catbird.petrel.auth.gateway.GatewayException
import blue.catbird.petrel.bsky.BskyAgentException
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException as KtorSocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.TimeoutCancellationException
import java.io.EOFException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Plain-language UI representation of a recoverable or terminal load/action failure.
 * Raw exception text, stack traces, and class names must never be exposed in [title] or [message].
 */
@Immutable
data class UiError(
    val title: String,
    val message: String,
    val isRetryable: Boolean = true,
    val kind: Kind = Kind.UNKNOWN,
) {
    enum class Kind {
        OFFLINE,
        TIMEOUT,
        AUTH,
        RATE_LIMITED,
        SERVER,
        FEEDGEN_DOWN,
        BLOCKED,
        UNKNOWN,
    }
}

/**
 * Pure mapper converting network, HTTP, ATProto/gateway, and [FeedError] failures into
 * consistent plain-language [UiError] copy without leaking raw exception details.
 */
object UiErrorMapper {

    private const val DEFAULT_TITLE = "Something went wrong"
    private const val DEFAULT_MESSAGE = "We couldn't complete this request. Please try again."

    private val HTTP_STATUS_REGEX = Regex("""\b(?:HTTP\s*|status\s*[:=]?\s*)([45]\d\d)\b""", RegexOption.IGNORE_CASE)

    fun map(
        throwable: Throwable?,
        fallbackTitle: String = DEFAULT_TITLE,
        fallbackMessage: String = DEFAULT_MESSAGE,
    ): UiError {
        if (throwable == null) {
            return UiError(
                title = fallbackTitle,
                message = fallbackMessage,
                isRetryable = true,
                kind = UiError.Kind.UNKNOWN,
            )
        }

        val chain = collectCauseChain(throwable)

        for (current in chain) {
            when (current) {
                is TimeoutCancellationException,
                is SocketTimeoutException,
                is KtorSocketTimeoutException,
                is ConnectTimeoutException,
                is HttpRequestTimeoutException -> return UiError(
                    title = "Request timed out",
                    message = "The server took too long to respond. Please try again.",
                    isRetryable = true,
                    kind = UiError.Kind.TIMEOUT,
                )

                is UnknownHostException,
                is ConnectException,
                is NoRouteToHostException,
                is SocketException,
                is EOFException,
                is SSLException -> return UiError(
                    title = "Can't connect",
                    message = "Check your internet connection and try again.",
                    isRetryable = true,
                    kind = UiError.Kind.OFFLINE,
                )

                is GatewayException.SessionExpired,
                is GatewayException.MissingSession,
                is GatewayException.InvalidSession,
                is GatewayException.AuthenticationRequired,
                is BskyAgentException.NotAuthenticated -> return UiError(
                    title = "Sign in again",
                    message = "Your session expired. Please sign in again to continue.",
                    isRetryable = false,
                    kind = UiError.Kind.AUTH,
                )

                is ResponseException -> {
                    return mapHttpStatus(
                        statusCode = current.response.status.value,
                        fallbackTitle = fallbackTitle,
                        fallbackMessage = fallbackMessage,
                    )
                }
            }
        }

        // GatewayException.NetworkError wraps a network Throwable; if its cause wasn't a specific
        // socket/timeout subtype above, treat it as an offline connectivity error.
        if (chain.any { it is GatewayException.NetworkError }) {
            return UiError(
                title = "Can't connect",
                message = "Check your internet connection and try again.",
                isRetryable = true,
                kind = UiError.Kind.OFFLINE,
            )
        }

        // Classify known HTTP status codes embedded in generic wrapper exceptions without
        // ever copying the raw exception message into UI output.
        for (current in chain) {
            val rawMessage = current.message ?: continue
            val statusCode = HTTP_STATUS_REGEX.find(rawMessage)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (statusCode != null) {
                return mapHttpStatus(
                    statusCode = statusCode,
                    fallbackTitle = fallbackTitle,
                    fallbackMessage = fallbackMessage,
                )
            }
        }

        return UiError(
            title = fallbackTitle,
            message = fallbackMessage,
            isRetryable = true,
            kind = UiError.Kind.UNKNOWN,
        )
    }

    fun mapHttpStatus(
        statusCode: Int,
        fallbackTitle: String = DEFAULT_TITLE,
        fallbackMessage: String = DEFAULT_MESSAGE,
    ): UiError = when (statusCode) {
        401 -> UiError(
            title = "Sign in again",
            message = "Your session expired. Please sign in again to continue.",
            isRetryable = false,
            kind = UiError.Kind.AUTH,
        )

        403 -> UiError(
            title = "Access restricted",
            message = "You don't have permission to access this content.",
            isRetryable = false,
            kind = UiError.Kind.AUTH,
        )

        429 -> UiError(
            title = "Too many requests",
            message = "You're moving fast. Wait a moment and try again.",
            isRetryable = true,
            kind = UiError.Kind.RATE_LIMITED,
        )

        in 500..599 -> UiError(
            title = "Service temporarily unavailable",
            message = "The server ran into a problem. Please try again in a moment.",
            isRetryable = true,
            kind = UiError.Kind.SERVER,
        )

        else -> UiError(
            title = fallbackTitle,
            message = fallbackMessage,
            isRetryable = true,
            kind = UiError.Kind.UNKNOWN,
        )
    }

    fun mapFeedError(feedError: FeedError): UiError = when (feedError) {
        is FeedError.FeedgenDown -> when (feedError.kind) {
            FeedError.FeedgenDown.Kind.DOES_NOT_EXIST -> UiError(
                title = "Feed not found",
                message = "This custom feed no longer exists.",
                isRetryable = false,
                kind = UiError.Kind.FEEDGEN_DOWN,
            )

            FeedError.FeedgenDown.Kind.MISCONFIGURED -> UiError(
                title = "Feed misconfigured",
                message = "This custom feed isn't configured properly right now.",
                isRetryable = false,
                kind = UiError.Kind.FEEDGEN_DOWN,
            )

            FeedError.FeedgenDown.Kind.BAD_RESPONSE -> UiError(
                title = "Feed unavailable",
                message = "This custom feed returned an unexpected response. Try again later.",
                isRetryable = true,
                kind = UiError.Kind.FEEDGEN_DOWN,
            )

            FeedError.FeedgenDown.Kind.OFFLINE -> UiError(
                title = "Feed is offline",
                message = "This custom feed isn't responding right now. Please try again later.",
                isRetryable = true,
                kind = UiError.Kind.FEEDGEN_DOWN,
            )

            FeedError.FeedgenDown.Kind.RATE_LIMITED -> UiError(
                title = "Too many requests",
                message = "This custom feed is temporarily busy. Wait a moment and try again.",
                isRetryable = true,
                kind = UiError.Kind.RATE_LIMITED,
            )

            FeedError.FeedgenDown.Kind.UNKNOWN -> UiError(
                title = "Couldn't load feed",
                message = "This custom feed ran into a problem. Please try again.",
                isRetryable = true,
                kind = UiError.Kind.FEEDGEN_DOWN,
            )
        }

        is FeedError.Blocked -> UiError(
            title = "Content unavailable",
            message = "Posts from this account are hidden due to moderation or blocking.",
            isRetryable = false,
            kind = UiError.Kind.BLOCKED,
        )

        is FeedError.Network -> UiError(
            title = "Can't connect",
            message = "Check your internet connection and try again.",
            isRetryable = true,
            kind = UiError.Kind.OFFLINE,
        )

        is FeedError.Unknown -> UiError(
            title = "Couldn't load feed",
            message = "We couldn't load this feed right now. Please try again.",
            isRetryable = true,
            kind = UiError.Kind.UNKNOWN,
        )
    }

    private fun collectCauseChain(root: Throwable, maxDepth: Int = 6): List<Throwable> {
        val result = ArrayList<Throwable>(maxDepth)
        var current: Throwable? = root
        while (current != null && result.size < maxDepth && current !in result) {
            result.add(current)
            current = current.cause
        }
        return result
    }
}
