package blue.catbird.theme

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.dp

internal object PostSpacing {
    val Margin = 16.dp
    val Top = 20.dp
    val Bottom = 16.dp
    val Avatar = 40.dp
    val AvatarTarget = 48.dp
    val AvatarInset = (AvatarTarget - Avatar) / 2
    val AvatarGap = 12.dp
    val TextStart = Margin + AvatarTarget + AvatarGap
    val ConnectorWidth = 2.dp
    val ConnectorStart = Margin + (AvatarTarget - ConnectorWidth) / 2
    val ContextGap = 8.dp
    val ContextIcon = 16.dp
    val ContextStart = TextStart - ContextIcon - ContextGap
    val Divider = 0.5.dp

    // The 56dp compose button and both 16dp gutters.
    val ComposeClearance = PaddingValues(bottom = 88.dp)
    val ActionsGap = 12.dp
}
