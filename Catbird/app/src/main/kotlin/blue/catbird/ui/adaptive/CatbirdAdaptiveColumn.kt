package blue.catbird.ui.adaptive

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp

/**
 * Shared single-column layout container that applies [Modifier.adaptiveContentWidth]
 * so content centers within [AdaptiveDimensions.MaxContentWidth] (680dp) on wide viewports
 * while remaining full-width on compact screens.
 */
@Composable
fun CatbirdAdaptiveColumn(
    modifier: Modifier = Modifier,
    maxWidth: Dp = AdaptiveDimensions.MaxContentWidth,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.adaptiveContentWidth(maxWidth = maxWidth),
        verticalArrangement = verticalArrangement,
        horizontalAlignment = horizontalAlignment,
        content = content,
    )
}
