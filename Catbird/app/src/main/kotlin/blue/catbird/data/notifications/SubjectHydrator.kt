package blue.catbird.data.notifications

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap

/**
 * Hydrates notification subjects (posts, starter packs) by URI: unique URIs only, chunks fetched
 * in parallel under one shared [Semaphore] (like `SavedFeedsHydrator`), overlapping callers share
 * in-flight fetches, and results are remembered for [ttlMs] so chained pagination pages do not
 * refetch the same popular subject. A failed chunk only affects its own URIs.
 *
 * [fetchChunk] returns the subjects the server knows (absent = deleted), or null / throws on failure.
 */
class SubjectHydrator<T : Any>(
    private val chunkSize: Int = 25,
    maxConcurrentRequests: Int = MAX_CONCURRENT_REQUESTS,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxCachedEntries: Int = 1_000,
    private val clock: () -> Long = System::currentTimeMillis,
    private val fetchChunk: suspend (List<String>) -> Map<String, T>?,
) {
    /** URIs that were fetched (so absence means deleted) and the subjects found among them. */
    data class Result<T>(
        val found: Map<String, T>,
        val fetched: Set<String>,
    )

    /** `value == null` → fetched and absent (deleted). */
    private data class Lookup<T>(
        val value: T?,
    )

    private data class Entry<T>(
        val lookup: Lookup<T>,
        val at: Long,
    )

    private val permits = Semaphore(maxConcurrentRequests)
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Lookup<T>?>>()
    private val cache = ConcurrentHashMap<String, Entry<T>>()

    /**
     * [scope] keys the cache and in-flight map (the account DID), so accounts never share results.
     * [useCache] = false bypasses cached reads (pull-to-refresh) but still dedupes in-flight work.
     */
    suspend fun hydrate(
        uris: Collection<String>,
        scope: String,
        useCache: Boolean = true,
    ): Result<T> {
        val unique = uris.distinct()
        if (unique.isEmpty()) return Result(emptyMap(), emptySet())
        val now = clock()
        val lookups = HashMap<String, Lookup<T>>()
        val owned = LinkedHashMap<String, CompletableDeferred<Lookup<T>?>>()
        val awaited = HashMap<String, CompletableDeferred<Lookup<T>?>>()

        for (uri in unique) {
            val key = key(scope, uri)
            val cached = if (useCache) cache[key]?.takeIf { now - it.at < ttlMs } else null
            if (cached != null) {
                lookups[uri] = cached.lookup
                continue
            }
            val mine = CompletableDeferred<Lookup<T>?>()
            val existing = inFlight.putIfAbsent(key, mine)
            if (existing == null) owned[uri] = mine else awaited[uri] = existing
        }

        try {
            coroutineScope {
                for (chunk in owned.keys.toList().chunked(chunkSize)) {
                    launch { fetchAndPublish(chunk, scope, owned) }
                }
            }
        } finally {
            // Chunks cancelled before they ran never published: unblock waiters as "failed".
            owned.forEach { (uri, deferred) ->
                deferred.complete(null)
                inFlight.remove(key(scope, uri), deferred)
            }
        }
        for ((uri, deferred) in owned + awaited) {
            deferred.await()?.let { lookups[uri] = it }
        }

        val found = LinkedHashMap<String, T>()
        for (uri in unique) lookups[uri]?.value?.let { found[uri] = it }
        return Result(found = found, fetched = lookups.keys)
    }

    fun clear() = cache.clear()

    private suspend fun fetchAndPublish(
        chunk: List<String>,
        scope: String,
        owned: Map<String, CompletableDeferred<Lookup<T>?>>,
    ) {
        val result =
            try {
                permits.withPermit { fetchChunk(chunk) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Subject hydration chunk failed (${chunk.size} URIs)")
                null
            }
        val at = clock()
        for (uri in chunk) {
            val lookup = result?.let { Lookup(it[uri]) }
            if (lookup != null) cache[key(scope, uri)] = Entry(lookup, at)
            owned.getValue(uri).complete(lookup)
            inFlight.remove(key(scope, uri), owned.getValue(uri))
        }
        if (cache.size > maxCachedEntries) evictExpired(at)
    }

    private fun evictExpired(now: Long) {
        cache.entries.removeIf { now - it.value.at >= ttlMs }
        if (cache.size > maxCachedEntries) cache.clear()
    }

    private fun key(
        scope: String,
        uri: String,
    ) = "$scope|$uri"

    companion object {
        const val MAX_CONCURRENT_REQUESTS = 4

        /** Short enough that like/repost counts on older notification rows stay close to live. */
        const val DEFAULT_TTL_MS = 60_000L
    }
}
