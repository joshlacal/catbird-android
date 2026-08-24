package blue.catbird.data.repository

import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyDraftCreateDraftOutput
import blue.catbird.petrel.generated.createDraft
import blue.catbird.petrel.generated.deleteDraft
import blue.catbird.petrel.generated.updateDraft
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DraftRepositoryTest {

    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val mediaStore = mockk<DraftMediaStore>(relaxed = true)
    private val deviceIdProvider = mockk<DeviceIdProvider>(relaxed = true)

    private lateinit var repository: DraftRepository

    @Before
    fun setup() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyDraftCreateDraftKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyDraftUpdateDraftKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyDraftDeleteDraftKt")
        every { deviceIdProvider.getDeviceId() } returns "dev-1"
        every { deviceIdProvider.getDeviceName() } returns "Test Device"
        repository = DraftRepository(atProtoClient, mediaStore, deviceIdProvider)
    }

    @Test
    fun `save creates new draft when existingId is null`() = runTest {
        coEvery {
            atProtoClient.app.bsky.draft.createDraft(any())
        } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyDraftCreateDraftOutput(id = "draft-123"),
        )

        val state = ComposerThreadState(
            posts = listOf(ComposerPostDraft(id = "p1", text = "Hello draft")),
        )

        val result = repository.save(state, existingId = null)
        assertTrue(result.isSuccess)
        assertEquals("draft-123", result.getOrThrow())
        coVerify { atProtoClient.app.bsky.draft.createDraft(any()) }
    }

    @Test
    fun `save updates existing draft when existingId provided`() = runTest {
        coEvery {
            atProtoClient.app.bsky.draft.updateDraft(any())
        } returns ATProtoResponse(
            responseCode = 200,
            data = Unit,
        )

        val state = ComposerThreadState(
            posts = listOf(ComposerPostDraft(id = "p1", text = "Updated draft")),
        )

        val result = repository.save(state, existingId = "draft-456")
        assertTrue(result.isSuccess)
        assertEquals("draft-456", result.getOrThrow())
        coVerify { atProtoClient.app.bsky.draft.updateDraft(any()) }
    }

    @Test
    fun `save fails when post text exceeds 1000 graphemes`() = runTest {
        val longText = "a".repeat(1001)
        val state = ComposerThreadState(
            posts = listOf(ComposerPostDraft(id = "p1", text = longText)),
        )

        val result = repository.save(state)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is DraftRepository.DraftTextTooLongException)
    }

    @Test
    fun `delete calls server and cleans local media`() = runTest {
        coEvery {
            atProtoClient.app.bsky.draft.deleteDraft(any())
        } returns ATProtoResponse(
            responseCode = 200,
            data = Unit,
        )

        val result = repository.delete("draft-1", setOf("image:1", "image:2"))
        assertTrue(result.isSuccess)
        coVerify { mediaStore.delete("image:1") }
        coVerify { mediaStore.delete("image:2") }
    }
}
