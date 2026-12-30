package blue.catbird.feature.circles.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext

internal class CoalescingLruTtlCache<K : Any, V>(
    private val maxEntries: Int,
    private val ttlMs: Long,
    private val cacheNulls: Boolean = true,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive." }
        require(ttlMs > 0) { "ttlMs must be positive." }
    }

    private data class CacheEntry<V>(
        val value: V,
        val expiresAtMs: Long,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<K, CacheEntry<V>>(maxEntries, 0.75f, true)
    private val inFlight = HashMap<K, Deferred<V>>()
    private var generation = 0L

    suspend fun getOrFetch(
        key: K,
        fetch: suspend () -> V,
    ): V {
        val dispatcherContext = currentCoroutineContext().minusKey(Job)
        var cachedHit: CacheEntry<V>? = null
        var deferred: Deferred<V>? = null
        synchronized(lock) {
            val now = clockMs()
            val existing = entries[key]
            if (existing != null && now < existing.expiresAtMs) {
                cachedHit = existing
            } else {
                if (existing != null) entries.remove(key)
                deferred = inFlight[key] ?: createInFlightLocked(key, dispatcherContext, fetch)
            }
        }
        return if (cachedHit != null) {
            @Suppress("UNCHECKED_CAST")
            (cachedHit as CacheEntry<V>).value
        } else {
            checkNotNull(deferred).await()
        }
    }

    fun clear() {
        synchronized(lock) {
            generation++
            entries.clear()
            inFlight.clear()
        }
    }

    private fun createInFlightLocked(
        key: K,
        dispatcherContext: kotlin.coroutines.CoroutineContext,
        fetch: suspend () -> V,
    ): Deferred<V> {
        val startGen = generation
        lateinit var created: Deferred<V>
        created =
            CoroutineScope(SupervisorJob() + dispatcherContext).async(start = CoroutineStart.LAZY) {
                try {
                    val value = fetch()
                    synchronized(lock) {
                        if (startGen == generation && (cacheNulls || value != null)) {
                            putEntryLocked(key, value, clockMs() + ttlMs)
                        }
                    }
                    value
                } finally {
                    synchronized(lock) {
                        if (inFlight[key] === created) {
                            inFlight.remove(key)
                        }
                    }
                }
            }
        inFlight[key] = created
        return created
    }

    private fun putEntryLocked(
        key: K,
        value: V,
        expiresAtMs: Long,
    ) {
        entries[key] = CacheEntry(value, expiresAtMs)
        while (entries.size > maxEntries) {
            val eldest = entries.entries.iterator().next()
            entries.remove(eldest.key)
        }
    }
}
