package blue.catbird.ui.thread.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.ui.theme.CatbirdTheme
import blue.catbird.ui.theme.CatbirdThemePreview

/**
 * Vertical connector line drawn between parent and child posts in a thread.
 *
 * @param modifier Modifier applied to the canvas.
 * @param lineWidth Width of the connecting line stroke.
 * @param isAncestor Whether this connector is for the ancestor chain (dimmer style).
 * @param color Optional override for the line color.
 */
@Composable
fun ThreadConnector(
  modifier: Modifier = Modifier,
  lineWidth: Dp = 2.dp,
  isAncestor: Boolean = false,
  color: Color = if (isAncestor) {
    MaterialTheme.colorScheme.outlineVariant
  } else {
    CatbirdTheme.extendedColors.divider
  },
) {
  Canvas(
    modifier = modifier
      .width(lineWidth + 8.dp)
      .fillMaxHeight(),
  ) {
    val strokeWidth = lineWidth.toPx()
    val centerX = size.width / 2

    drawLine(
      color = color,
      start = Offset(centerX, 0f),
      end = Offset(centerX, size.height),
      strokeWidth = strokeWidth,
      cap = StrokeCap.Round,
    )
  }
}

// ---------------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------------

@Preview(showBackground = true, heightDp = 120)
@Composable
private fun ThreadConnectorAncestorPreview() {
  CatbirdThemePreview {
    ThreadConnector(isAncestor = true)
  }
}

@Preview(showBackground = true, heightDp = 120)
@Composable
private fun ThreadConnectorReplyPreview() {
  CatbirdThemePreview {
    ThreadConnector(isAncestor = false)
  }
}
