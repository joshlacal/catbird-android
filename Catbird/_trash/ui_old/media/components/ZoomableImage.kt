package blue.catbird.ui.media.components

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f

class ZoomState {
  val scale = Animatable(1f)
  val offset = Animatable(Offset.Zero, Offset.VectorConverter)

  val isZoomed: Boolean get() = scale.value > 1.01f

  suspend fun resetZoom() {
    launch { scale.animateTo(1f, spring()) }
    launch { offset.animateTo(Offset.Zero, spring()) }
  }

  suspend fun toggleDoubleTapZoom(tapOffset: Offset) {
    if (isZoomed) {
      launch { scale.animateTo(1f, spring()) }
      launch { offset.animateTo(Offset.Zero, spring()) }
    } else {
      val targetScale = DOUBLE_TAP_ZOOM
      val newOffset = calculateDoubleTapOffset(tapOffset, targetScale)
      launch { scale.animateTo(targetScale, spring()) }
      launch { offset.animateTo(newOffset, spring()) }
    }
  }

  private fun calculateDoubleTapOffset(tapOffset: Offset, targetScale: Float): Offset {
    val x = (1 - targetScale) * tapOffset.x
    val y = (1 - targetScale) * tapOffset.y
    return Offset(x, y)
  }

  private suspend fun launch(block: suspend () -> Unit) {
    block()
  }
}

@Composable
fun rememberZoomState(): ZoomState = remember { ZoomState() }

@Composable
fun ZoomableImage(
  bitmap: Bitmap,
  contentDescription: String?,
  modifier: Modifier = Modifier,
  zoomState: ZoomState = rememberZoomState(),
) {
  ZoomableContainer(
    zoomState = zoomState,
    modifier = modifier,
  ) {
    Image(
      bitmap = bitmap.asImageBitmap(),
      contentDescription = contentDescription,
      contentScale = ContentScale.Fit,
      modifier = Modifier.fillMaxSize(),
    )
  }
}

@Composable
fun ZoomableImage(
  model: Any?,
  contentDescription: String?,
  modifier: Modifier = Modifier,
  zoomState: ZoomState = rememberZoomState(),
) {
  ZoomableContainer(
    zoomState = zoomState,
    modifier = modifier,
  ) {
    AsyncImage(
      model = model,
      contentDescription = contentDescription,
      contentScale = ContentScale.Fit,
      modifier = Modifier.fillMaxSize(),
    )
  }
}

@Composable
private fun ZoomableContainer(
  zoomState: ZoomState,
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit,
) {
  val scope = rememberCoroutineScope()

  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier
      .fillMaxSize()
      .graphicsLayer(
        scaleX = zoomState.scale.value,
        scaleY = zoomState.scale.value,
        translationX = zoomState.offset.value.x,
        translationY = zoomState.offset.value.y,
      )
      .pointerInput(Unit) {
        detectTapGestures(
          onDoubleTap = { tapOffset ->
            scope.launch {
              zoomState.toggleDoubleTapZoom(tapOffset)
            }
          }
        )
      }
      .pointerInput(Unit) {
        awaitEachGesture {
          awaitFirstDown(requireUnconsumed = false)
          do {
            val event = awaitPointerEvent()
            val zoom = event.calculateZoom()
            val pan = event.calculatePan()
            val centroid = event.calculateCentroid()

            val newScale = (zoomState.scale.value * zoom).coerceIn(MIN_ZOOM, MAX_ZOOM)

            if (newScale > MIN_ZOOM) {
              val newOffset = zoomState.offset.value + pan
              scope.launch {
                zoomState.scale.snapTo(newScale)
                zoomState.offset.snapTo(newOffset)
              }
            } else {
              scope.launch {
                zoomState.scale.snapTo(MIN_ZOOM)
                zoomState.offset.snapTo(Offset.Zero)
              }
            }

            event.changes.forEach { change ->
              if (change.positionChanged()) {
                change.consume()
              }
            }
          } while (event.changes.any { it.pressed })

          // Snap back if below min
          if (zoomState.scale.value < MIN_ZOOM + 0.01f) {
            scope.launch { zoomState.resetZoom() }
          }
        }
      },
  ) {
    content()
  }
}
