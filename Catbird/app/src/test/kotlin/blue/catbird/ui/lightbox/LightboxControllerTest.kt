package blue.catbird.ui.lightbox

import androidx.activity.BackEventCompat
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
        val request =
            LightboxRequest(
                images = listOf(LightboxImage("https://example.com/image1.jpg", null, "alt 1")),
                initialIndex = 0,
            )
        controller.open(request)
        assertEquals(request, controller.current.value)
    }

    @Test
    fun open_withSourceBounds_preservesTransitionMetadata() {
        val bounds = LightboxSourceBounds(left = 10f, top = 20f, width = 200f, height = 150f)
        controller.open(
            images = listOf(LightboxImage("https://example.com/image1.jpg", null, "alt 1")),
            initialIndex = 0,
            sourceKey = "post:123",
            sourceBounds = bounds,
        )
        assertEquals("post:123", controller.current.value?.sourceKey)
        assertEquals(bounds, controller.current.value?.sourceBounds)
    }

    @Test
    fun open_whileOpen_isIgnored() {
        val req1 =
            LightboxRequest(
                images = listOf(LightboxImage("https://example.com/image1.jpg", null, "alt 1")),
                initialIndex = 0,
            )
        val req2 =
            LightboxRequest(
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
        val req =
            LightboxRequest(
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

    @Test
    fun dismissTransform_scalesAndTranslatesBySwipeEdge() {
        val left =
            computeLightboxDismissTransform(
                predictiveBackProgress = 0.5f,
                swipeEdge = BackEventCompat.EDGE_LEFT,
                verticalDragOffsetPx = 0f,
                dismissDistancePx = 240f,
                densityScale = 2f,
                reduceMotion = false,
            )
        val right =
            computeLightboxDismissTransform(
                predictiveBackProgress = 0.5f,
                swipeEdge = BackEventCompat.EDGE_RIGHT,
                verticalDragOffsetPx = 0f,
                dismissDistancePx = 240f,
                densityScale = 2f,
                reduceMotion = false,
            )

        assertTrue(left.scale < 1f)
        assertTrue(left.translationXPx > 0f)
        assertTrue(right.translationXPx < 0f)
        assertTrue(left.cornerRadiusDp > 0f)
        assertTrue(left.scrimAlpha < 1f)
        assertTrue(left.chromeAlpha < 1f)
    }

    @Test
    fun dismissTransform_honorsReduceMotion() {
        val reduced =
            computeLightboxDismissTransform(
                predictiveBackProgress = 0.8f,
                swipeEdge = BackEventCompat.EDGE_LEFT,
                verticalDragOffsetPx = 180f,
                dismissDistancePx = 240f,
                densityScale = 3f,
                reduceMotion = true,
            )

        assertEquals(1f, reduced.scale, 0.0001f)
        assertEquals(0f, reduced.translationXPx, 0.0001f)
        assertEquals(0f, reduced.translationYPx, 0.0001f)
        assertEquals(0f, reduced.cornerRadiusDp, 0.0001f)
        assertTrue(reduced.scrimAlpha in 0.45f..1f)
    }

    @Test
    fun sharedElementKey_prefersSourceKeyWhenProvided() {
        assertEquals(
            "lightbox:post:abc:1",
            lightboxSharedElementKey(sourceKey = "post:abc", imageUri = "https://example.com/a.jpg", index = 1),
        )
        assertEquals(
            "lightbox:https://example.com/a.jpg:0",
            lightboxSharedElementKey(sourceKey = null, imageUri = "https://example.com/a.jpg", index = 0),
        )
    }
}
