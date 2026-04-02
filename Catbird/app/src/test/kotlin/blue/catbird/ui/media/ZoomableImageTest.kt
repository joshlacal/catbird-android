package blue.catbird.ui.media

import blue.catbird.ui.media.components.ZoomState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoomableImageTest {

  @Test
  fun `initial zoom state is not zoomed`() {
    val state = ZoomState()
    assertFalse(state.isZoomed)
    assertEquals(1f, state.scale.value, 0.001f)
  }

  @Test
  fun `initial offset is zero`() {
    val state = ZoomState()
    assertEquals(0f, state.offset.value.x, 0.001f)
    assertEquals(0f, state.offset.value.y, 0.001f)
  }

  @Test
  fun `isZoomed returns true when scale above threshold`() = runTest {
    val state = ZoomState()
    state.scale.snapTo(2.0f)
    assertTrue(state.isZoomed)
  }

  @Test
  fun `isZoomed returns false at exactly 1x`() {
    val state = ZoomState()
    assertFalse(state.isZoomed)
  }

  @Test
  fun `resetZoom restores default state`() = runTest {
    val state = ZoomState()
    state.scale.snapTo(3.0f)
    state.offset.snapTo(androidx.compose.ui.geometry.Offset(100f, 200f))

    assertTrue(state.isZoomed)

    state.resetZoom()

    assertEquals(1f, state.scale.value, 0.001f)
    assertEquals(0f, state.offset.value.x, 0.001f)
    assertEquals(0f, state.offset.value.y, 0.001f)
  }

  @Test
  fun `toggleDoubleTapZoom zooms in from 1x`() = runTest {
    val state = ZoomState()
    assertFalse(state.isZoomed)

    state.toggleDoubleTapZoom(androidx.compose.ui.geometry.Offset(200f, 300f))

    assertTrue(state.isZoomed)
    assertEquals(2.5f, state.scale.value, 0.01f)
  }

  @Test
  fun `toggleDoubleTapZoom zooms out when already zoomed`() = runTest {
    val state = ZoomState()
    // First zoom in
    state.toggleDoubleTapZoom(androidx.compose.ui.geometry.Offset(200f, 300f))
    assertTrue(state.isZoomed)

    // Then zoom out
    state.toggleDoubleTapZoom(androidx.compose.ui.geometry.Offset(200f, 300f))
    assertFalse(state.isZoomed)
    assertEquals(1f, state.scale.value, 0.01f)
  }

  @Test
  fun `scale can be snapped to value within bounds`() = runTest {
    val state = ZoomState()
    state.scale.snapTo(3.5f)
    assertEquals(3.5f, state.scale.value, 0.001f)
  }

  @Test
  fun `offset can be updated when zoomed`() = runTest {
    val state = ZoomState()
    state.scale.snapTo(2.0f)
    state.offset.snapTo(androidx.compose.ui.geometry.Offset(50f, -30f))
    assertEquals(50f, state.offset.value.x, 0.001f)
    assertEquals(-30f, state.offset.value.y, 0.001f)
  }
}
