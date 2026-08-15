package blue.catbird.ui.feed.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun ThreadConnectorLine(modifier: Modifier = Modifier) {
  Box(
    modifier = modifier
      .width(2.dp)
      .fillMaxHeight()
      .background(MaterialTheme.colorScheme.outlineVariant)
  )
}
