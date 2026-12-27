package blue.catbird.data.repository

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.deleteDraft
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DraftDeletionTest {
    private val client = mockk<ATProtoClient>(relaxed = true)
    private val drafts = client.app.bsky.draft
    private val mediaStore = mockk<DraftMediaStore>(relaxed = true)
    private val repository = DraftRepository(client, mediaStore, mockk())
    private val refs = setOf("image:1", "video:2", "video:2:caption:en")

    @Before
    fun setup() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyDraftDeleteDraftKt")
    }

    @After
    fun tearDown() {
        unmockkStatic("blue.catbird.petrel.generated.AppBskyDraftDeleteDraftKt")
    }

    @Test
    fun confirmedDeletionRemovesEachUnprotectedFileExactlyOnce() =
        runTest {
            coEvery { drafts.deleteDraft(any()) } returns ATProtoResponse(responseCode = 204, data = null)
            assertTrue(repository.delete("draft-1", refs).isSuccess)
            refs.forEach { ref -> coVerify(exactly = 1) { mediaStore.delete(ref) } }
        }

    @Test
    fun rejectedDeletesKeepAllMedia() =
        runTest {
            for (code in listOf(400, 401, 404, 500)) {
                coEvery { drafts.deleteDraft(any()) } returns ATProtoResponse(responseCode = code, data = null)
                val result = repository.delete("draft-1", refs)
                assertTrue("HTTP $code", result.isFailure)
                coVerify(exactly = 0) { mediaStore.delete(any()) }
            }
        }

    @Test
    fun transportFailureKeepsMedia() =
        runTest {
            val offline = java.io.IOException("offline")
            coEvery { drafts.deleteDraft(any()) } throws offline
            assertEquals(offline, repository.delete("draft-1", setOf("image:1")).exceptionOrNull())
            coVerify(exactly = 0) { mediaStore.delete(any()) }
        }

    @Test
    fun cancellationPropagatesAndKeepsMediaEvenWhenTheRequestReturnsSuccess() =
        runTest {
            coEvery { drafts.deleteDraft(any()) } throws CancellationException("cancel")
            val cancelled = async { repository.delete("draft-1", refs) }
            cancelled.join()
            assertTrue(cancelled.isCancelled)
            coEvery { drafts.deleteDraft(any()) } coAnswers {
                currentCoroutineContext().cancel()
                ATProtoResponse(responseCode = 204, data = Unit)
            }
            val late = async { repository.delete("draft-1", refs) }
            late.join()
            assertTrue(late.isCancelled)
            coVerify(exactly = 0) { mediaStore.delete(any()) }
        }
}
