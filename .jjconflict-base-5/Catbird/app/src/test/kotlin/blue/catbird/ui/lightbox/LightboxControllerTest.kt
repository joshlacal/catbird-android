package blue.catbird.ui.lightbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LightboxControllerTest {
    private val controller = LightboxController()

    @Test
    fun open_setsCurrentRequest() {
        assertNull(controller.current.value)
        val request = LightboxRequest(
            images = listOf(LightboxImage("https://example.com/image1.jpg", null, "alt 1")),
            initialIndex = 0,
        )
        controller.open(request)
        assertEquals(request, controller.current.value)
    }

    @Test
    fun open_whileOpen_isIgnored() {
        val req1 = LightboxRequest(
            images = listOf(LightboxImage("https://example.com/image1.jpg", null, "alt 1")),
            initialIndex = 0,
        )
        val req2 = LightboxRequest(
            images = listOf(LightboxImage("https://example.com/image2.jpg", null, "alt 2")),
            initialIndex = 0,
        )
        controller.open(req1)
        assertEquals(req1, controller.current.value)

        controller.open(req2)
        assertEquals(req1, controller.current.value)
    }

    @Test
    fun open_emptyImages_isIgnored() {
        controller.open(LightboxRequest(emptyList(), 0))
        assertNull(controller.current.value)
    }

    @Test
    fun close_returnsTrueWhenOpen_andClears() {
        val req = LightboxRequest(
            images = listOf(LightboxImage("https://example.com/image1.jpg", null, "alt 1")),
            initialIndex = 0,
        )
        controller.open(req)
        assertNotNull(controller.current.value)

        val closed = controller.close()
        assertTrue(closed)
        assertNull(controller.current.value)

        val closedAgain = controller.close()
        assertFalse(closedAgain)
    }
}
