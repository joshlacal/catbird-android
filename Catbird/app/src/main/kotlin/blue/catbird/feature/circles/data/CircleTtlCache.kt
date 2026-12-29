package blue.catbird.feature.circles.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class CircleTtlCache<K : Any, V>(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private class Entry<V>(
        val value: V,
        val insertedAtMs: Long,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<K, Entry<V>>(16, 0.75f, true)
    private val inFlight = HashMap<K, CompletableDeferred<V>>()

    suspend fun getOrLoad(
        key: K,
        load: suspend () -> V,
    ): V {
        var resolved: Entry<V>? = null
        while (resolved == null) {
            currentCoroutineContext().ensureActive()
            val lookup = acquireSlot(key)
            resolved =
                when {
                    lookup.cached != null -> lookup.cached
                    lookup.isLeader -> Entry(executeLeader(key, checkNotNull(lookup.deferred), load), 0L)
                    else -> awaitFollower(checkNotNull(lookup.deferred))
                }
        }
        return resolved.value
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            inFlight.clear()
        }
    }

    private suspend fun awaitFollower(deferred: CompletableDeferred<V>): Entry<V>? =
        try {
            Entry(deferred.await(), 0L)
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        }

    private fun acquireSlot(key: K): SlotLookup<V> =
        synchronized(lock) {
            val existing = getIfFreshLocked(key)
            if (existing != null) {
                SlotLookup(cached = existing, deferred = null, isLeader = false)
            } else {
                val active = inFlight[key]
                if (active != null) {
                    SlotLookup(cached = null, deferred = active, isLeader = false)
                } else {
                    val created = CompletableDeferred<V>()
                    inFlight[key] = created
                    SlotLookup(cached = null, deferred = created, isLeader = true)
                }
            }
        }

    private suspend fun executeLeader(
        key: K,
        deferred: CompletableDeferred<V>,
        load: suspend () -> V,
    ): V {
        val result = runCatching { load() }
        result.fold(
            onSuccess = { value ->
                synchronized(lock) {
                    if (inFlight[key] === deferred) {
                        inFlight.remove(key)
                        putLocked(key, value)
                    }
                }
                deferred.complete(value)
            },
            onFailure = { err ->
                synchronized(lock) {
                    if (inFlight[key] === deferred) {
                        inFlight.remove(key)
                    }
                }
                deferred.completeExceptionally(err)
            },
        )
        return result.getOrThrow()
    }

    private fun getIfFreshLocked(key: K): Entry<V>? {
        val entry = entries[key] ?: return null
        return if (nowMs() - entry.insertedAtMs < ttlMs) {
            entry
        } else {
            entries.remove(key)
            null
        }
    }

    private fun putLocked(
        key: K,
        value: V,
    ) {
        entries[key] = Entry(value = value, insertedAtMs = nowMs())
        while (entries.size > maxEntries) {
            entries.remove(entries.keys.first())
        }
    }

    private class SlotLookup<V>(
        val cached: Entry<V>?,
        val deferred: CompletableDeferred<V>?,
        val isLeader: Boolean,
    )

    companion object {
        const val DEFAULT_MAX_ENTRIES = 256
        const val DEFAULT_TTL_MS = 3L * 60_000L
    }
}
