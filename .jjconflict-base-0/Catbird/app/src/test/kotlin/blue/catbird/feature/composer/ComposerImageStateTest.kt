package blue.catbird.feature.composer

import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.composerReduce
import org.junit.Assert.assertEquals
import org.junit.Test

class ComposerImageStateTest {

    @Test
    fun `test removeImage and setAltText transitions`() {
        val image1 = ComposerImageRef(
            id = "id1",
            uri = "content://img1",
            altText = "Alt text 1"
        )
        val image2 = ComposerImageRef(
            id = "id2",
            uri = "content://img2",
            altText = "Alt text 2"
        )

        var state = ComposerThreadState(
            posts = listOf(
                ComposerPostDraft(id = "p1", images = listOf(image1, image2))
            )
        )

        // 1. Verify initial setup
        assertEquals(2, state.posts[0].images.size)
        assertEquals("Alt text 1", state.posts[0].images[0].altText)
        assertEquals("Alt text 2", state.posts[0].images[1].altText)

        // 2. Test setAltText
        state = composerReduce(state, ComposerAction.SetAlt("p1", "id1", "Updated Alt 1"))
        assertEquals("Updated Alt 1", state.posts[0].images[0].altText)
        assertEquals("Alt text 2", state.posts[0].images[1].altText)

        // 3. Test removeImage
        state = composerReduce(state, ComposerAction.RemoveImage("p1", "id1"))
        assertEquals(1, state.posts[0].images.size)
        assertEquals("id2", state.posts[0].images[0].id)

        // 4. Test remove non-existent image does nothing
        state = composerReduce(state, ComposerAction.RemoveImage("p1", "non-existent"))
        assertEquals(1, state.posts[0].images.size)
    }
}
