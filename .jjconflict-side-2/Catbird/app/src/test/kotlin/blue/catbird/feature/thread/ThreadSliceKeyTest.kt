package blue.catbird.feature.thread

import blue.catbird.domain.model.ThreadItemV2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ThreadSliceKeyTest {

    @Test
    fun `slice with replies returns first reply uri`() {
        val item1 = ThreadItemV2(uri = "uri-1", depth = 1, post = null)
        val item2 = ThreadItemV2(uri = "uri-2", depth = 2, post = null)
        val slice = ReplySlice(replies = listOf(item1, item2))

        val key = threadSliceKey(slice, 0)

        assertEquals("uri-1", key)
    }

    @Test
    fun `empty-replies slice returns a non-null fallback`() {
        val slice = ReplySlice(replies = emptyList())

        val key = threadSliceKey(slice, 3)

        assertNotNull(key)
        assertEquals("slice-3", key)
    }

    @Test
    fun `two empty slices at different indices get distinct keys`() {
        val slice1 = ReplySlice(replies = emptyList())
        val slice2 = ReplySlice(replies = emptyList())

        val key1 = threadSliceKey(slice1, 0)
        val key2 = threadSliceKey(slice2, 1)

        assertNotEquals(key1, key2)
    }
}
