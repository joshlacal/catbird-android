package blue.catbird.feature.thread

import blue.catbird.domain.model.ThreadItemV2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ThreadSliceKeyTest {

    private fun display(items: List<ThreadItemV2>) = buildThreadDisplay(
        items = items,
        view = ThreadViewOption.LINEAR,
        viewerDid = null,
        hiddenPostUris = emptySet(),
        threadgateHiddenReplies = emptySet(),
    )

    @Test
    fun `thread display items have distinct keys`() {
        val item1 = ThreadItemV2(uri = "uri-1", depth = 0, post = null, isAnchor = true)
        val item2 = ThreadItemV2(uri = "uri-2", depth = 1, post = null)
        val displayItems = display(listOf(item1, item2))

        val keys = displayItems.map { it.key }
        assertEquals(keys.size, keys.distinct().size)
    }

    @Test
    fun `tombstone keys are formatted with uri`() {
        val item = ThreadItemV2(uri = "uri-blocked", depth = 0, post = null, isBlocked = true, isAnchor = true)
        val displayItems = display(listOf(item))

        assertNotNull(displayItems.firstOrNull())
        assertEquals("anchor_blocked_uri-blocked", displayItems.first().key)
    }

    @Test
    fun `two different items get distinct keys`() {
        val item1 = ThreadItemV2(uri = "uri-1", depth = 1, post = null, isBlocked = true)
        val item2 = ThreadItemV2(uri = "uri-2", depth = 1, post = null, isBlocked = true)
        val displayItems = display(listOf(
            ThreadItemV2(uri = "anchor", depth = 0, post = null, isAnchor = true),
            item1,
            item2
        ))

        val keys = displayItems.map { it.key }
        assertNotEquals(keys[1], keys[2])
    }
}
