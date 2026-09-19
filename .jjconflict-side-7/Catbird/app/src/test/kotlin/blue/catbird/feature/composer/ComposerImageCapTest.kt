package blue.catbird.feature.composer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerImageCapTest {

    @Test
    fun `applyGalleryCap returns Ok when under limit`() {
        val result = applyGalleryCap(current = 2, incoming = 3)
        assertEquals(AddImagesResult.Ok, result)
    }

    @Test
    fun `applyGalleryCap returns Full when already at 10`() {
        val result = applyGalleryCap(current = 10, incoming = 1)
        assertEquals(AddImagesResult.Full, result)
    }

    @Test
    fun `applyGalleryCap returns Partial when exceeding 10`() {
        val result = applyGalleryCap(current = 9, incoming = 3)
        assertTrue(result is AddImagesResult.Partial)
        val partial = result as AddImagesResult.Partial
        assertEquals(1, partial.added)
        assertEquals(2, partial.dropped)
    }

    @Test
    fun `applyGalleryCap with exact cap returns Ok`() {
        val result = applyGalleryCap(current = 6, incoming = 4)
        assertEquals(AddImagesResult.Ok, result)
    }
}
