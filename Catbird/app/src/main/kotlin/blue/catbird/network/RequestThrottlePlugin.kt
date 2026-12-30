package blue.catbird.network

import androidx.annotation.VisibleForTesting
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Traffic lane classification for [RequestThrottle].
 *
 * Separating interactive reads/writes from long-running bulk uploads and background
 * log polling prevents large media uploads or chat catch-up loops from starving
 * interactive screens.
 */
enum class RequestThrottleLane {
    INTERACTIVE,
    BULK,
}

private val CLOCK_ORIGIN_NANOS: Long = System.nanoTime()
internal const val NO_COOLDOWN_DEADLINE: Long = Long.MIN_VALUE

/**
 * Inspectable concurrency and rate-limit state backing an installed [RequestThrottle] plugin.
 */
internal class RequestThrottleState(
    interactiveMaxConcurrent: Int,
    bulkMaxConcurrent: Int,
) {
    val interactiveSemaphore = Semaphore(interactiveMaxConcurrent)
    val bulkSemaphore = Semaphore(bulkMaxConcurrent)
    val cooldownUntilMs = AtomicLong(NO_COOLDOWN_DEADLINE)
    val consecutive429s = AtomicInteger(0)

    fun semaphoreFor(lane: RequestThrottleLane): Semaphore = when (lane) {
        RequestThrottleLane.INTERACTIVE -> interactiveSemaphore
        RequestThrottleLane.BULK -> bulkSemaphore
    }
}

/**
 * Configuration for [RequestThrottle].
 */
class RequestThrottleConfig {
    /** Max concurrent interactive requests (feeds, threads, profiles, search, writes). */
    var interactiveMaxConcurrent: Int = 8

    /** Max concurrent bulk/background requests (video/blob uploads, job polling, chat log polling). */
    var bulkMaxConcurrent: Int = 2

    /** Base fallback cooldown when a 429 response has no usable Retry-After header. */
    var baseBackoffMs: Long = 1_000L

    /** Hard upper cap on any single 429 cooldown window (including Retry-After). */
    var maxCooldownMs: Long = 30_000L

    /** Allocation-free classifier selecting the lane for an encoded request URL path. */
    var laneClassifier: (encodedPath: String) -> RequestThrottleLane = ::defaultRequestThrottleLane

    /** Monotonic clock in milliseconds (injectable for deterministic unit tests). */
    internal var nowMsProvider: () -> Long = { (System.nanoTime() - CLOCK_ORIGIN_NANOS) / 1_000_000L }

    /** Wall-clock epoch milliseconds used only when parsing HTTP-date Retry-After headers. */
    internal var wallClockMsProvider: () -> Long = { System.currentTimeMillis() }

    @VisibleForTesting
    internal var onStateCreated: ((RequestThrottleState) -> Unit)? = null
}

private val BULK_XRPC_SUFFIXES =
    arrayOf(
        "app.bsky.video.uploadVideo",
        "app.bsky.video.uploadPart",
        "com.atproto.repo.uploadBlob",
        "app.bsky.video.getJobStatus",
        "chat.bsky.convo.getLog",
    )

/**
 * Classifies long-running upload and background polling XRPC endpoints into [RequestThrottleLane.BULK].
 * All other endpoints default to [RequestThrottleLane.INTERACTIVE].
 */
fun defaultRequestThrottleLane(encodedPath: String): RequestThrottleLane {
    for (suffix in BULK_XRPC_SUFFIXES) {
        if (encodedPath.endsWith(suffix)) return RequestThrottleLane.BULK
    }
    return RequestThrottleLane.INTERACTIVE
}

/**
 * Parses an HTTP `Retry-After` header (delta-seconds or RFC-1123 HTTP-date) into a clamped
 * millisecond delay, returning `null` if absent or unparseable.
 */
internal fun parseRetryAfterMs(
    headerValue: String?,
    wallClockNowMs: Long,
    maxCooldownMs: Long,
): Long? {
    val trimmed = headerValue?.trim().orEmpty()
    if (trimmed.isEmpty()) return null

    // 1. Delta-seconds (e.g. "2" or "15")
    trimmed.toLongOrNull()?.let { seconds ->
        if (seconds <= 0L) return 0L
        val millis = if (seconds > Long.MAX_VALUE / 1_000L) maxCooldownMs else seconds * 1_000L
        return millis.coerceIn(0L, maxCooldownMs)
    }

    // 2. HTTP-date (RFC 1123, e.g. "Wed, 21 Oct 2026 07:28:00 GMT")
    return runCatching {
        val targetEpochMs =
            ZonedDateTime
                .parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME)
                .toInstant()
                .toEpochMilli()
        (targetEpochMs - wallClockNowMs).coerceIn(0L, maxCooldownMs)
    }.getOrNull()
}

/**
 * Ktor client plugin that bounds outgoing concurrency with separate interactive and bulk
 * permit pools and applies reactive HTTP 429 cooldowns without adding artificial pacing
 * delays to healthy traffic.
 *
 * Uses Ktor's [Send] hook with `semaphore.withPermit` so errors, timeouts, and coroutine
 * cancellations always release their permit.
 */
val RequestThrottle =
    createClientPlugin("RequestThrottle", ::RequestThrottleConfig) {
        val interactiveMax = pluginConfig.interactiveMaxConcurrent.coerceAtLeast(1)
        val bulkMax = pluginConfig.bulkMaxConcurrent.coerceAtLeast(1)
        val baseBackoffMs = pluginConfig.baseBackoffMs.coerceAtLeast(1L)
        val maxCooldownMs = pluginConfig.maxCooldownMs.coerceAtLeast(baseBackoffMs)
        val laneClassifier = pluginConfig.laneClassifier
        val nowMsProvider = pluginConfig.nowMsProvider
        val wallClockMsProvider = pluginConfig.wallClockMsProvider

        val state =
            RequestThrottleState(
                interactiveMaxConcurrent = interactiveMax,
                bulkMaxConcurrent = bulkMax,
            )
        pluginConfig.onStateCreated?.invoke(state)

        on(Send) { request ->
            // Wait out any active 429 cooldown BEFORE acquiring a concurrency permit so
            // cancelled waiters never consume or leak permits.
            while (true) {
                val deadline = state.cooldownUntilMs.get()
                if (deadline == NO_COOLDOWN_DEADLINE) break
                val waitMs = deadline - nowMsProvider()
                if (waitMs <= 0L) break
                delay(waitMs)
            }

            val lane = laneClassifier(request.url.encodedPath)
            val semaphore = state.semaphoreFor(lane)

            val call =
                semaphore.withPermit {
                    proceed(request)
                }

            if (call.response.status == HttpStatusCode.TooManyRequests) {
                val streak = state.consecutive429s.incrementAndGet()
                val retryAfterMs =
                    parseRetryAfterMs(
                        headerValue = call.response.headers[HttpHeaders.RetryAfter],
                        wallClockNowMs = wallClockMsProvider(),
                        maxCooldownMs = maxCooldownMs,
                    )
                val cooldownMs =
                    retryAfterMs ?: computeExponentialBackoffMs(
                        attempt = streak,
                        baseBackoffMs = baseBackoffMs,
                        maxCooldownMs = maxCooldownMs,
                    )
                if (cooldownMs > 0L) {
                    val targetDeadline = nowMsProvider() + cooldownMs
                    state.cooldownUntilMs.updateAndGet { prev -> maxOf(prev, targetDeadline) }
                }
            } else {
                state.consecutive429s.set(0)
            }

            call
        }
    }

private fun computeExponentialBackoffMs(
    attempt: Int,
    baseBackoffMs: Long,
    maxCooldownMs: Long,
): Long {
    val shift = (attempt - 1).coerceIn(0, 16)
    val multiplier = 1L shl shift
    val computed =
        if (baseBackoffMs > Long.MAX_VALUE / multiplier) {
            maxCooldownMs
        } else {
            baseBackoffMs * multiplier
        }
    return computed.coerceAtMost(maxCooldownMs)
}
