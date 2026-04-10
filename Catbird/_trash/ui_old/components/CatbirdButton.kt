package blue.catbird.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import blue.catbird.ui.theme.CatbirdTheme

enum class CatbirdButtonStyle {
    Primary,
    Secondary,
    Tonal,
    Text,
}

@Composable
fun CatbirdButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: CatbirdButtonStyle = CatbirdButtonStyle.Primary,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val buttonModifier = modifier.defaultMinSize(minHeight = 48.dp)
    val content: @Composable RowScope.() -> Unit = {
        if (leadingIcon != null) {
            leadingIcon()
            Spacer(modifier = Modifier.width(CatbirdTheme.spacing.small))
        }
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }

    when (style) {
        CatbirdButtonStyle.Primary -> Button(
            onClick = onClick,
            modifier = buttonModifier,
            enabled = enabled,
            shape = MaterialTheme.shapes.large,
            content = content,
        )
        CatbirdButtonStyle.Secondary -> OutlinedButton(
            onClick = onClick,
            modifier = buttonModifier,
            enabled = enabled,
            shape = MaterialTheme.shapes.large,
            content = content,
        )
        CatbirdButtonStyle.Tonal -> FilledTonalButton(
            onClick = onClick,
            modifier = buttonModifier,
            enabled = enabled,
            shape = MaterialTheme.shapes.large,
            content = content,
        )
        CatbirdButtonStyle.Text -> TextButton(
            onClick = onClick,
            modifier = buttonModifier,
            enabled = enabled,
            content = content,
        )
    }
}
