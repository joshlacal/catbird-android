package blue.catbird.services.posting

import blue.catbird.domain.model.FacetFeature
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.ComAtprotoIdentityResolveHandleOutput
import blue.catbird.petrel.generated.ComAtprotoIdentityResolveHandleParameters
import blue.catbird.petrel.generated.resolveHandle
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class FacetDetectorConcurrencyTest {

    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private lateinit var detector: FacetDetector

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoIdentityResolveHandleKt")
        detector = FacetDetector(atProtoClient)
    }

    @Test
    fun `detectFacets deduplicates repeated handles case-insensitively and preserves sorted byte offsets`() = runTest {
        val callCount = AtomicInteger(0)
        coEvery { atProtoClient.com.atproto.identity.resolveHandle(any()) } coAnswers {
            callCount.incrementAndGet()
            val params = secondArg<ComAtprotoIdentityResolveHandleParameters>()
            val handle = params.handle.toString().lowercase()
            ATProtoResponse(
                responseCode = 200,
                data = ComAtprotoIdentityResolveHandleOutput(did = DID.parse("did:plc:${handle.substringBefore('.')}")),
            )
        }

        val text = "Hi @Alice.bsky.social and @alice.bsky.social plus @bob.bsky.social"
        val facets = detector.detectFacets(text)

        // Only 2 unique handles resolved across 3 mentions
        assertEquals(2, callCount.get())
        assertEquals(3, facets.size)
        assertTrue(facets[0].byteStart < facets[1].byteStart)
        assertTrue(facets[1].byteStart < facets[2].byteStart)
        assertEquals("did:plc:alice", (facets[0].feature as FacetFeature.Mention).did)
        assertEquals("did:plc:alice", (facets[1].feature as FacetFeature.Mention).did)
        assertEquals("did:plc:bob", (facets[2].feature as FacetFeature.Mention).did)
    }

    @Test
    fun `detectFacets resolves 4 distinct handles concurrently in one batch duration`() = runTest {
        val active = AtomicInteger(0)
        val peak = AtomicInteger(0)
        coEvery { atProtoClient.com.atproto.identity.resolveHandle(any()) } coAnswers {
            val cur = active.incrementAndGet()
            peak.accumulateAndGet(cur, ::maxOf)
            delay(100)
            active.decrementAndGet()
            val params = secondArg<ComAtprotoIdentityResolveHandleParameters>()
            ATProtoResponse(
                responseCode = 200,
                data = ComAtprotoIdentityResolveHandleOutput(
                    did = DID.parse("did:plc:${params.handle.toString().substringBefore('.')}")
                ),
            )
        }

        val startTime = currentTime
        val facets = detector.detectFacets("@a.test @b.test @c.test @d.test")
        val elapsed = currentTime - startTime

        assertEquals(4, facets.size)
        // Sequential would take 400ms; bounded concurrent batch of 4 takes 100ms
        assertEquals(100L, elapsed)
        assertEquals(4, peak.get())
    }

    @Test
    fun `detectFacets respects Semaphore bound of 4 for 8 distinct handles`() = runTest {
        val active = AtomicInteger(0)
        val peak = AtomicInteger(0)
        coEvery { atProtoClient.com.atproto.identity.resolveHandle(any()) } coAnswers {
            val cur = active.incrementAndGet()
            peak.accumulateAndGet(cur, ::maxOf)
            delay(100)
            active.decrementAndGet()
            val params = secondArg<ComAtprotoIdentityResolveHandleParameters>()
            ATProtoResponse(
                responseCode = 200,
                data = ComAtprotoIdentityResolveHandleOutput(
                    did = DID.parse("did:plc:${params.handle.toString().substringBefore('.')}")
                ),
            )
        }

        val startTime = currentTime
        val facets = detector.detectFacets("@h1.test @h2.test @h3.test @h4.test @h5.test @h6.test @h7.test @h8.test")
        val elapsed = currentTime - startTime

        assertEquals(8, facets.size)
        assertTrue("Peak concurrency (${peak.get()}) must not exceed 4", peak.get() <= FacetDetector.MAX_CONCURRENT_HANDLE_RESOLUTIONS)
        // 8 handles with bound 4 and 100ms delay = 200ms (vs 800ms sequential)
        assertEquals(200L, elapsed)
    }

    @Test
    fun `detectFacetsBatch deduplicates handles once across all posts in a thread`() = runTest {
        val resolvedHandles = mutableListOf<String>()
        coEvery { atProtoClient.com.atproto.identity.resolveHandle(any()) } coAnswers {
            val params = secondArg<ComAtprotoIdentityResolveHandleParameters>()
            val handle = params.handle.toString()
            synchronized(resolvedHandles) { resolvedHandles.add(handle.lowercase()) }
            delay(50)
            ATProtoResponse(
                responseCode = 200,
                data = ComAtprotoIdentityResolveHandleOutput(
                    did = DID.parse("did:plc:${handle.lowercase().substringBefore('.')}")
                ),
            )
        }

        val startTime = currentTime
        val batch = detector.detectFacetsBatch(
            listOf(
                "Post 1 cc @alice.test @bob.test",
                "Post 2 cc @ALICE.test @carol.test",
                "Post 3 cc @bob.test @carol.test",
            )
        )
        val elapsed = currentTime - startTime

        assertEquals(3, batch.size)
        assertEquals(3, resolvedHandles.size) // alice, bob, carol each resolved ONCE across 3 posts
        assertEquals(50L, elapsed)
        assertEquals(2, batch[0].size)
        assertEquals(2, batch[1].size)
        assertEquals(2, batch[2].size)
    }

    @Test
    fun `resolveHandle rethrows CancellationException`() = runTest {
        coEvery { atProtoClient.com.atproto.identity.resolveHandle(any()) } throws CancellationException("cancelled")

        var caughtCancellation = false
        try {
            detector.resolveHandle("alice.test")
        } catch (_: CancellationException) {
            caughtCancellation = true
        }
        assertTrue(caughtCancellation)
    }
}
