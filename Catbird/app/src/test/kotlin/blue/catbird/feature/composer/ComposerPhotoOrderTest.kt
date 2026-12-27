package blue.catbird.feature.composer

import blue.catbird.feature.composer.drafts.DraftMapper
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.canMovePhotos
import blue.catbird.feature.composer.state.composerReduce
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ComposerPhotoOrderTest {
    private val photos =
        (1..4).map {
            ComposerImageRef("img-$it", "file:///photo-$it.jpg", "Alt $it", it * 240, 240, "image:$it")
        }
    private val post = ComposerPostDraft(id = "first", text = "Photos", images = photos)
    private val other = post.copy(id = "second", text = "Other post")
    private val state = ComposerThreadState(posts = listOf(post, other), activePostIndex = 1, draftId = "draft")
    private val later = ComposerAction.MoveImage(post.id, photos.first().id, 1)

    @Test
    fun movingByIdFollowsTheSamePhotoAndLeavesTheActivePostAlone() {
        val once = composerReduce(state, later)
        val twice = composerReduce(once, later)
        assertEquals(listOf(photos[1], photos[2], photos[0], photos[3]), twice.posts.first().images)
        assertSame(photos[0], twice.posts.first().images[2])
        assertEquals(other, twice.posts.last())
        assertEquals(1, twice.activePostIndex)
        assertTrue(twice.isDirty)
        assertEquals(once, composerReduce(twice, later.copy(offset = -1)))
        assertEquals(twice, Json.decodeFromString<ComposerThreadState>(Json.encodeToString(twice)))
    }

    @Test
    fun staleIdsBoundsAndUnfinishedImportsLeaveTheDraftUntouched() {
        for (invalid in listOf(
            later.copy(postId = "missing"),
            later.copy(imageId = "gone"),
            later.copy(offset = -1),
            later.copy(offset = 0),
            later.copy(offset = 2),
            later.copy(imageId = photos.last().id),
        )) {
            assertSame(state, composerReduce(state, invalid))
        }
        val pending = state.copy(posts = listOf(post.copy(images = photos + photos.last().copy(id = "retry", uri = "")), other))
        assertFalse(pending.posts.first().canMovePhotos)
        assertSame(pending, composerReduce(pending, later))
        val removed = composerReduce(state, ComposerAction.RemoveImage(post.id, photos.first().id))
        assertSame(removed, composerReduce(removed, later))
    }

    @Test
    fun retryCompletesInPlaceBeforeMovingAndStaleCompletionCannotReplaceTheMovedPhoto() {
        val failed = photos[1].copy(uri = "", importSource = "content://fixture/photo")
        val pending = state.copy(posts = listOf(post.copy(images = listOf(photos[0], failed, photos[2])), other))
        val attempt = failed.copy(importing = true)
        val retry = composerReduce(pending, ComposerAction.UpdateImport(post.id, failed, attempt))
        assertSame(retry, composerReduce(retry, later))
        val done = composerReduce(retry, ComposerAction.UpdateImport(post.id, attempt, photos[1]))
        val moved = composerReduce(done, later)
        assertEquals(listOf(photos[1], photos[0], photos[2]), moved.posts.first().images)
        assertSame(moved, composerReduce(moved, ComposerAction.UpdateImport(post.id, attempt, failed)))
    }

    @Test
    fun editsStillTargetTheMovedImageAndOnlyTheCropInvalidatesItsSavedFile() {
        val moved = composerReduce(state, later)
        val edited = composerReduce(moved, ComposerAction.SetAlt(post.id, photos.first().id, "New description"))
        val cropped = composerReduce(edited, ComposerAction.SetImageCrop(post.id, photos.first().id, "file:///new.jpg", 420, 280))
        val image = cropped.posts.first().images[1]
        assertEquals("New description", image.altText)
        assertEquals("file:///new.jpg", image.uri)
        assertNull(image.localRefPath)
        assertEquals(
            photos[1],
            cropped.posts
                .first()
                .images
                .first(),
        )
        assertEquals(other, cropped.posts.last())
    }

    @Test
    fun syncedDraftKeepsMovedOrderReferencesAndDescriptions() {
        val moved = composerReduce(state, later)
        val (draft, media) = DraftMapper.toServerDraft(moved, "device", "Pixel")
        val files = media.keys.associateWith { File("/synthetic/$it") }
        val restored = DraftMapper.fromServerDraft(draft, files)
        assertEquals(
            moved.posts.map { it.images.map { image -> image.localRefPath to image.altText } },
            restored.posts.map {
                it.images.map { image -> image.localRefPath to image.altText }
            },
        )
    }
}
