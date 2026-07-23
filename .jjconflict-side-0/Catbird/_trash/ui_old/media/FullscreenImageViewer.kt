package blue.catbird.ui.media

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import blue.catbird.ui.media.components.GalleryImage
import blue.catbird.ui.media.components.ImageGalleryPager
import blue.catbird.ui.media.components.PageIndicator
import kotlinx.coroutines.launch

@Composable
fun FullscreenImageViewer(
  images: List<GalleryImage>,
  initialIndex: Int = 0,
  onDismiss: () -> Unit,
  onShare: ((Int) -> Unit)? = null,
  onDownload: ((Int) -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  val scope = rememberCoroutineScope()
  var currentPage by remember { mutableIntStateOf(initialIndex) }

  // Swipe-down-to-dismiss state
  val dismissOffsetY = remember { Animatable(0f) }
  val dismissAlpha = remember { Animatable(1f) }
  var isDismissing by remember { mutableStateOf(false) }

  BackHandler { onDismiss() }

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(Color.Black.copy(alpha = dismissAlpha.value))
      .graphicsLayer {
        translationY = dismissOffsetY.value
        alpha = dismissAlpha.value
      }
      .pointerInput(Unit) {
        detectVerticalDragGestures(
          onDragEnd = {
            scope.launch {
              if (kotlin.math.abs(dismissOffsetY.value) > 200f) {
                isDismissing = true
                dismissAlpha.animateTo(0f, tween(200))
                onDismiss()
              } else {
                dismissOffsetY.animateTo(0f, tween(200))
                dismissAlpha.animateTo(1f, tween(200))
              }
            }
          },
          onVerticalDrag = { _, dragAmount ->
            scope.launch {
              val newOffset = dismissOffsetY.value + dragAmount
              dismissOffsetY.snapTo(newOffset)
              val progress = (kotlin.math.abs(newOffset) / 600f).coerceIn(0f, 1f)
              dismissAlpha.snapTo(1f - progress * 0.5f)
            }
          },
        )
      },
  ) {
    // Gallery pager
    ImageGalleryPager(
      images = images,
      initialPage = initialIndex,
      onPageChanged = { currentPage = it },
      modifier = Modifier.fillMaxSize(),
    )

    // Top bar
    Row(
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .statusBarsPadding()
        .padding(horizontal = 4.dp, vertical = 8.dp)
        .align(Alignment.TopCenter),
    ) {
      IconButton(
        onClick = onDismiss,
        colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.ArrowBack,
          contentDescription = "Close",
        )
      }

      Row {
        if (onShare != null) {
          IconButton(
            onClick = { onShare(currentPage) },
            colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
          ) {
            Icon(
              imageVector = Icons.Default.Share,
              contentDescription = "Share",
            )
          }
        }

        if (onDownload != null) {
          IconButton(
            onClick = { onDownload(currentPage) },
            colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
          ) {
            Icon(
              imageVector = Icons.Default.Download,
              contentDescription = "Save to gallery",
            )
          }
        }
      }
    }

    // Alt text at bottom (if available)
    val currentImage = images.getOrNull(currentPage)
    if (currentImage?.altText?.isNotBlank() == true) {
      Box(
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .fillMaxWidth()
          .navigationBarsPadding()
          .padding(bottom = if (images.size > 1) 48.dp else 16.dp)
          .padding(horizontal = 24.dp),
      ) {
        Text(
          text = currentImage.altText!!,
          style = MaterialTheme.typography.bodySmall,
          color = Color.White,
          textAlign = TextAlign.Center,
          modifier = Modifier
            .fillMaxWidth()
            .background(
              color = Color.Black.copy(alpha = 0.6f),
              shape = MaterialTheme.shapes.small,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        )
      }
    }
  }
}

/** Convenience overload for a single image (non-gallery mode). */
@Composable
fun FullscreenImageViewer(
  bitmap: Bitmap,
  altText: String? = null,
  onDismiss: () -> Unit,
  onShare: (() -> Unit)? = null,
  onDownload: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  FullscreenImageViewer(
    images = listOf(GalleryImage(bitmap = bitmap, altText = altText)),
    initialIndex = 0,
    onDismiss = onDismiss,
    onShare = if (onShare != null) { { _ -> onShare() } } else null,
    onDownload = if (onDownload != null) { { _ -> onDownload() } } else null,
    modifier = modifier,
  )
}
