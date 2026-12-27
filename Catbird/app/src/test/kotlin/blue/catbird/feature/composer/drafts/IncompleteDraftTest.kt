package blue.catbird.feature.composer.drafts

import blue.catbird.data.repository.DraftMediaStore
import blue.catbird.data.repository.DraftRepository
import blue.catbird.data.repository.DraftSummary
import blue.catbird.petrel.core.types.Language
import blue.catbird.petrel.generated.AppBskyDraftDefsDraft
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedCaption
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedGallery
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedGalleryItemsDraftEmbedGalleryItemsUnion
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedImage
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedLocalRef
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedVideo
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftPost
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class IncompleteDraftTest {
    @get:Rule val tmp = TemporaryFolder()
    private val store = mockk<DraftMediaStore>(relaxed = true)
    private val repo = DraftRepository(mockk(relaxed = true), store, mockk(relaxed = true))
    private val photo = AppBskyDraftDefsDraftEmbedImage(localRef = AppBskyDraftDefsDraftEmbedLocalRef(path = "one"), alt = "A bird")
    private val missing = photo.copy(localRef = AppBskyDraftDefsDraftEmbedLocalRef(path = "two"))
    private val gallery =
        AppBskyDraftDefsDraftEmbedGallery(
            items =
                listOf(photo, missing).map {
                    AppBskyDraftDefsDraftEmbedGalleryItemsDraftEmbedGalleryItemsUnion.DraftEmbedImage(it)
                },
        )
    private val video =
        AppBskyDraftDefsDraftEmbedVideo(
            localRef = AppBskyDraftDefsDraftEmbedLocalRef(path = "video"),
            captions = listOf(AppBskyDraftDefsDraftEmbedCaption(lang = Language("en"), content = "WEBVTT")),
        )

    private fun summary(post: AppBskyDraftDefsDraftPost) =
        DraftSummary("source", "", "", AppBskyDraftDefsDraft(posts = listOf(post)), 1, 2, false, true, "", emptySet())

    @Test
    fun staleListFlagDoesNotAllowPartialOrLegacyOrVideoDrafts() =
        runTest {
            every { store.load(any()) } returns null
            every { store.load("one") } returns tmp.newFile().apply { writeText("available") }
            val posts =
                listOf(
                    AppBskyDraftDefsDraftPost(text = "Partial", embedGallery = gallery),
                    AppBskyDraftDefsDraftPost(text = "Legacy", embedImages = listOf(missing)),
                    AppBskyDraftDefsDraftPost(text = "Video", embedVideos = listOf(video)),
                )
            for (post in posts) {
                val result = runCatching { repo.loadDraftState(summary(post)) }
                assertTrue(result.exceptionOrNull() is DraftRepository.MissingDraftMediaException)
            }
            verify(exactly = 0) { store.saveText(any(), any()) }
            verify(exactly = 0) { store.delete(any()) }
            val copy = requireNotNull(DraftRecovery.textCopy(AppBskyDraftDefsDraft(posts = posts)))
            assertEquals(posts.map { it.text }, copy.posts.map { it.text })
            assertTrue(DraftMapper.localRefs(copy).isEmpty())
            assertTrue(copy.posts.none { it.hasMediaOrLink || it.hasBluemoji })
            assertNull(copy.draftId)
            assertNull(DraftRecovery.textCopy(summary(posts.first().copy(text = " ")).draft))
        }

    @Test
    fun missingLocalOnlyCaptionsAlsoProtectTheOriginal() =
        runTest {
            every { store.load(any()) } returns null
            every { store.load("video") } returns tmp.newFile().apply { writeText("available") }
            val caption = AppBskyDraftDefsDraftEmbedCaption(lang = Language("fr"), content = "")
            val source = video.copy(captions = listOf(caption))
            val draft = summary(AppBskyDraftDefsDraftPost(text = "Video", embedVideos = listOf(source)))
            val result = runCatching { repo.loadDraftState(draft) }
            assertTrue(result.exceptionOrNull() is DraftRepository.MissingDraftMediaException)
            verify(exactly = 0) { store.saveText(any(), any()) }
        }

    @Test
    fun rechecksFilesAndRestoresCompleteLocalGalleryWithAltText() =
        runTest {
            every { store.load(any()) } returns tmp.newFile().apply { writeText("available") }
            val draft = summary(AppBskyDraftDefsDraftPost(text = "Local", embedGallery = gallery))
            val restored = repo.loadDraftState(draft.copy(hasMissingMedia = true))
            assertEquals("source", restored.draftId)
            assertEquals(listOf("one", "two"), restored.activePost.images.map { it.localRefPath })
            assertEquals("A bird", restored.activePost.images[0].altText)
            val (saved, _) = DraftMapper.toServerDraft(restored, "phone", "Android")
            assertEquals(gallery, saved.posts.single().embedGallery)
        }
}
