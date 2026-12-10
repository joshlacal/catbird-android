package blue.catbird.data.notifications

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class SubjectHydratorTest {
    /** Fake getPosts: counts calls and peak concurrency; "deleted" URIs are absent; "boom" fails the chunk. */
    private class FakeApi(
        private val latencyMs: Long = 50,
    ) {
        val calls = AtomicInteger()
        val requestedUris = mutableListOf<String>()
        private val inFlight = AtomicInteger()
        val peak = AtomicInteger()

        suspend fun fetch(chunk: List<String>): Map<String, String>? {
            calls.incrementAndGet()
            synchronized(requestedUris) { requestedUris += chunk }
            val now = inFlight.incrementAndGet()
            peak.accumulateAndGet(now) { a, b -> maxOf(a, b) }
            try {
                delay(latencyMs)
                if (chunk.any { it.startsWith("boom") }) error("HTTP 500")
                return chunk.filterNot { it.startsWith("deleted") }.associateWith { "post:$it" }
            } finally {
                inFlight.decrementAndGet()
            }
        }
    }

    private var now = 0L

    private fun hydrator(api: FakeApi) = SubjectHydrator(clock = { now }, fetchChunk = api::fetch)

    @Test
    fun uniqueSubjectsAreFetchedInParallelChunksBoundedAtFour() =
        runTest {
            val api = FakeApi()
            val uris = (1..250).map { "at://p/$it" }
            val result = hydrator(api).hydrate(uris + uris.take(40), scope = "did:me")

            assertEquals(10, api.calls.get()) // 250 unique / 25
            assertEquals(250, api.requestedUris.toSet().size)
            assertEquals(250, api.requestedUris.size) // duplicates never requested
            assertEquals(4, api.peak.get())
            assertEquals(uris, result.found.keys.toList()) // request order preserved
        }

    @Test
    fun chainedPagesReuseRecentSubjectsWithinTheTtl() =
        runTest {
            val api = FakeApi()
            val h = hydrator(api)
            h.hydrate(listOf("at://p/viral", "at://p/a"), "did:me")
            val second = h.hydrate(listOf("at://p/viral", "at://p/b"), "did:me")

            assertEquals(listOf("at://p/viral", "at://p/a", "at://p/b"), api.requestedUris)
            assertEquals(setOf("at://p/viral", "at://p/b"), second.found.keys)

            now += SubjectHydrator.DEFAULT_TTL_MS
            h.hydrate(listOf("at://p/viral"), "did:me")
            assertEquals(3, api.calls.get()) // one call per hydrate; expired → refetched
            assertEquals(2, api.requestedUris.count { it == "at://p/viral" })
        }

    @Test
    fun refreshBypassesTheCacheAndAccountsDoNotShareResults() =
        runTest {
            val api = FakeApi()
            val h = hydrator(api)
            h.hydrate(listOf("at://p/1"), "did:me")
            h.hydrate(listOf("at://p/1"), "did:me", useCache = false)
            h.hydrate(listOf("at://p/1"), "did:other")
            assertEquals(3, api.calls.get())
        }

    @Test
    fun overlappingCallersShareOneInFlightFetch() =
        runTest {
            val api = FakeApi(latencyMs = 200)
            val h = hydrator(api)
            val results =
                listOf(
                    async { h.hydrate(listOf("at://p/1", "at://p/2"), "did:me") },
                    async { h.hydrate(listOf("at://p/2", "at://p/1"), "did:me") },
                ).awaitAll()
            assertEquals(1, api.calls.get())
            results.forEach { assertEquals(setOf("at://p/1", "at://p/2"), it.found.keys) }
        }

    @Test
    fun failedChunkOnlyAffectsItsOwnSubjectsAndDeletedAreReportedFetched() =
        runTest {
            val api = FakeApi()
            val h = SubjectHydrator(chunkSize = 2, clock = { now }, fetchChunk = api::fetch)
            val result = h.hydrate(listOf("at://p/ok1", "deleted/1", "boom/1", "at://p/x"), "did:me")

            assertEquals(setOf("at://p/ok1"), result.found.keys)
            // ok1 + deleted were fetched (deleted = absent → caller drops it); the failed chunk was not.
            assertEquals(setOf("at://p/ok1", "deleted/1"), result.fetched)
            assertFalse("boom/1" in result.fetched)
            assertFalse("at://p/x" in result.fetched)

            // Failures are not cached: the next page retries them.
            h.hydrate(listOf("at://p/x"), "did:me")
            assertTrue(api.requestedUris.count { it == "at://p/x" } == 2)
        }
}
