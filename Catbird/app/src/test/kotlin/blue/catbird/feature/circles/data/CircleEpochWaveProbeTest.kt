package blue.catbird.feature.circles.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Base64

class CircleEpochWaveProbeTest {
    private fun epochJson(
        number: Long,
        head: ByteArray,
    ): CircleRawJson {
        val encoded = Base64.getEncoder().withoutPadding().encodeToString(head)
        return CircleRawJson.parse(
            """{"current":{"epochNumber":$number,"epochHead":{"${'$'}bytes":"$encoded"}}}""".encodeToByteArray(),
        )
    }

    @Test
    fun delayedMatchingEpochSucceedsDespiteImmediateSpeculativeIOException() =
        runTest {
            val expected = ByteArray(32) { 42 }
            val target19 = epochJson(19, expected)
            val speculative18Failed = CompletableDeferred<Unit>()
            val speculative17Cancelled = CompletableDeferred<Boolean>()
            val actual =
                findAuthorEpoch(expected) { key ->
                    when (key) {
                        "self" -> epochJson(20, ByteArray(32))
                        "000000000019" -> {
                            delay(50)
                            target19
                        }
                        "000000000018" -> {
                            speculative18Failed.complete(Unit)
                            throw IOException("speculative probe 18 failed")
                        }
                        "000000000017" -> {
                            try {
                                delay(10_000)
                                epochJson(17, ByteArray(32))
                            } finally {
                                speculative17Cancelled.complete(true)
                            }
                        }
                        else -> epochJson(key.toLong(), ByteArray(32))
                    }
                }
            assertEquals(target19.raw(), actual)
            assertTrue(speculative18Failed.isCompleted)
            assertTrue(speculative17Cancelled.await())
        }

    @Test
    fun genuineFailureIsSurfacedWhenNoMatchingRecordCanBeReturned() =
        runTest {
            val expected = ByteArray(32) { 43 }
            val outcome =
                runCatching {
                    findAuthorEpoch(expected) { key ->
                        when (key) {
                            "self" -> epochJson(20, ByteArray(32))
                            "000000000018" -> throw IOException("transport unavailable")
                            else -> epochJson(key.toLong(), ByteArray(32))
                        }
                    }
                }
            val error = outcome.exceptionOrNull()
            assertTrue("Expected IOException, got $error", error is IOException)
            assertEquals("transport unavailable", error?.message)
        }

    @Test
    fun callerCancellationIsPreservedEvenWhenSpeculativeProbeFails() =
        runTest {
            val expected = ByteArray(32) { 44 }
            val probe19Started = CompletableDeferred<Unit>()
            val probe19Cancelled = CompletableDeferred<Boolean>()
            val speculative18Failed = CompletableDeferred<Unit>()
            val lookup =
                async {
                    findAuthorEpoch(expected) { key ->
                        when (key) {
                            "self" -> epochJson(20, ByteArray(32))
                            "000000000019" -> {
                                probe19Started.complete(Unit)
                                try {
                                    delay(10_000)
                                    epochJson(19, expected)
                                } finally {
                                    probe19Cancelled.complete(true)
                                }
                            }
                            "000000000018" -> {
                                speculative18Failed.complete(Unit)
                                throw IOException("speculative failure")
                            }
                            else -> epochJson(key.toLong(), ByteArray(32))
                        }
                    }
                }
            probe19Started.await()
            speculative18Failed.await()
            lookup.cancelAndJoin()
            assertTrue(probe19Cancelled.await())
            assertTrue(runCatching { lookup.await() }.exceptionOrNull() is CancellationException)
        }

    @Test
    fun multiThreadedWaveSchedulingSucceedsWithoutConcurrentModification() =
        runBlocking(Dispatchers.Default) {
            val expected = ByteArray(32) { 45 }
            repeat(50) { iteration ->
                val matchingEpoch = 19L - (iteration % 8)
                val target = epochJson(matchingEpoch, expected)
                val failingEpoch = 19L - ((iteration + 1) % 8)
                val actual =
                    findAuthorEpoch(expected) { key ->
                        when (key) {
                            "self" -> epochJson(20, ByteArray(32))
                            matchingEpoch.toString().padStart(12, '0') -> target
                            failingEpoch.toString().padStart(12, '0') -> throw IOException("speculative failure $iteration")
                            else -> {
                                yield()
                                epochJson(key.toLong(), ByteArray(32))
                            }
                        }
                    }
                assertEquals(target.raw(), actual)
            }
        }
}
