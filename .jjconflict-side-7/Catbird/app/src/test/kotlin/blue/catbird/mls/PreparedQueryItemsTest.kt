package blue.catbird.mls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PreparedQueryItemsTest {
    @Test
    fun `protocol scope keeps repeated keys and exactly decoded opaque cursor`() {
        assertEquals(listOf("supportedProtocolVersions" to "1", "supportedProtocolVersions" to "2",
            "pageCursor" to "a+b/c=="), decodePreparedQueryItems(
            "supportedProtocolVersions=1&supportedProtocolVersions=2&pageCursor=a%2Bb%2Fc%3D%3D".toByteArray()))
    }

    @Test
    fun `invalid percent escaping fails without inventing a query`() {
        assertThrows(IllegalArgumentException::class.java) { decodePreparedQueryItems("pageCursor=%ZZ".toByteArray()) }
    }
}
