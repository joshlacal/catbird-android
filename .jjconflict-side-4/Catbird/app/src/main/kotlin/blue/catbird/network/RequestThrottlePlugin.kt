package blue.catbird.network

import android.util.Log
import io.ktor.client.plugins.api.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.delay

/**
 * Ktor client plugin that throttles outgoing HTTP requests to avoid
 * server-side rate limiting (429).
 *
 * Two mechanisms:
 * 1. **Concurrency limit** — at most [maxConcurrent] requests in flight at once
 * 2. **Minimum interval** — at least [minIntervalMs] between request starts
 *
 * This protects against the burst of requests at app startup when multiple
 * systems (feed, notifications, MLS sync, profiles) all fire simultaneously.
 */
class RequestThrottleConfig {
    var maxConcurrent: Int = 6
    var minIntervalMs: Long = 100L
}

val RequestThrottle = createClientPlugin("RequestThrottle", ::RequestThrottleConfig) {
    val maxConcurrent = pluginConfig.maxConcurrent
    val minIntervalMs = pluginConfig.minIntervalMs
    val semaphore = Semaphore(maxConcurrent)
    var lastRequestTime = 0L
    val lock = Any()

    onRequest { request, _ ->
        // Enforce minimum interval between requests
        val now = System.currentTimeMillis()
        val waitMs = synchronized(lock) {
            val elapsed = now - lastRequestTime
            if (elapsed < minIntervalMs) {
                lastRequestTime = now + (minIntervalMs - elapsed)
                minIntervalMs - elapsed
            } else {
                lastRequestTime = now
                0L
            }
        }
        if (waitMs > 0) {
            delay(waitMs)
        }

        // Enforce concurrency limit
        semaphore.acquire()
    }

    onResponse { _ ->
        semaphore.release()
    }
}
