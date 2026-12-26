package blue.catbird.data.bluemoji

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Bounded successful reads only. Per-key stripes coalesce simultaneous requests without retaining failed tasks. */
internal class BluemojiReadCache<V : Any>(
    private val capacity: Int,
    private val ttlSeconds: Int,
) {
    private val entries = LinkedHashMap<String, Pair<Long, V>>()
    private val locks = Array(16) { Mutex() }

    @Synchronized
    private fun cached(key: String): V? {
        val (stored, value) = entries[key] ?: return null
        val expired = System.nanoTime() - stored >= ttlSeconds * 1_000_000_000L
        if (expired) entries.remove(key)
        return value.takeUnless { expired }
    }

    @Synchronized
    fun store(
        key: String,
        value: V,
    ) {
        entries.remove(key)
        entries[key] = System.nanoTime() to value
        if (entries.size > capacity) entries.remove(entries.keys.first())
    }

    suspend fun value(
        key: String,
        load: suspend () -> V,
    ): V =
        locks[key.hashCode() and locks.lastIndex].withLock {
            cached(key) ?: load().also { store(key, it) }
        }
}
