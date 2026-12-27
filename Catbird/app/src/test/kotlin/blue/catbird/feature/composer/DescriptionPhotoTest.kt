package blue.catbird.feature.composer

import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.composerReduce
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DescriptionPhotoTest {
    private val one = ComposerImageRef("one", "file:///a.jpg", "Before sunrise")
    private val two = ComposerImageRef("two", "file:///b.jpg", "Sunrise")
    private val post = ComposerPostDraft(id = "post", images = listOf(one, two))
    private val other = ComposerPostDraft(id = "other", images = listOf(two.copy(uri = "file:///c.jpg")))
    private val thread = ComposerThreadState(posts = listOf(post, other), activePostIndex = 1)

    @Test
    fun usesOriginalPostAndImageIdsEvenAfterReordering() {
        assertEquals(DescriptionPhoto(two, 2, 2), thread.descriptionPhoto(post.id, two.id))
        val reordered = composerReduce(thread, ComposerAction.MoveImage(post.id, two.id, -1))
        assertEquals(DescriptionPhoto(two, 1, 2), reordered.descriptionPhoto(post.id, two.id))
    }

    @Test
    fun removedOrUnresolvedPhotoNeverFallsBackToItsNeighborOrAnotherPost() {
        val removed = composerReduce(thread, ComposerAction.RemoveImage(post.id, two.id))
        assertNull(removed.descriptionPhoto(post.id, two.id))
        assertNull(thread.descriptionPhoto("missing", two.id))
        val pending = two.copy(uri = "", importSource = "content://pending")
        val unfinished = thread.copy(posts = listOf(post.copy(images = listOf(pending))))
        assertNull(unfinished.descriptionPhoto(post.id, two.id))
    }
}
