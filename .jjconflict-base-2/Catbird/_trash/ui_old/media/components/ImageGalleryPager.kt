package blue.catbird.ui.media.components

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

data class GalleryImage(
  val bitmap: Bitmap?,
  val url: String? = null,
  val altText: String? = null,
)

@Composable
fun ImageGalleryPager(
  images: List<GalleryImage>,
  modifier: Modifier = Modifier,
  initialPage: Int = 0,
  onPageChanged: (Int) -> Unit = {},
) {
  val pagerState = rememberPagerState(
    initialPage = initialPage,
    pageCount = { images.size },
  )

  Box(modifier = modifier.fillMaxSize()) {
    HorizontalPager(
      state = pagerState,
      modifier = Modifier.fillMaxSize(),
    ) { page ->
      val image = images[page]
      val zoomState = rememberZoomState()

      if (image.bitmap != null) {
        ZoomableImage(
          bitmap = image.bitmap,
          contentDescription = image.altText,
          zoomState = zoomState,
          modifier = Modifier.fillMaxSize(),
        )
      } else if (image.url != null) {
        ZoomableImage(
          model = image.url,
          contentDescription = image.altText,
          zoomState = zoomState,
          modifier = Modifier.fillMaxSize(),
        )
      }
    }

    if (images.size > 1) {
      PageIndicator(
        pageCount = images.size,
        currentPage = pagerState.currentPage,
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .padding(bottom = 24.dp),
      )
    }
  }
}

@Composable
fun PageIndicator(
  pageCount: Int,
  currentPage: Int,
  modifier: Modifier = Modifier,
  activeColor: Color = Color.White,
  inactiveColor: Color = Color.White.copy(alpha = 0.4f),
) {
  Row(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = modifier
      .background(
        color = Color.Black.copy(alpha = 0.3f),
        shape = CircleShape,
      )
      .padding(horizontal = 12.dp, vertical = 6.dp),
  ) {
    repeat(pageCount) { index ->
      Box(
        modifier = Modifier
          .size(if (index == currentPage) 8.dp else 6.dp)
          .clip(CircleShape)
          .background(if (index == currentPage) activeColor else inactiveColor),
      )
    }
  }
}
