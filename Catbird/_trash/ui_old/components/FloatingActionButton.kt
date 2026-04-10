package blue.catbird.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import blue.catbird.ui.theme.CatbirdThemePreview

/**
 * Branded floating action button for primary actions (compose, new conversation).
 *
 * @param onClick Callback invoked when the FAB is tapped.
 * @param modifier Modifier applied to the FAB.
 * @param icon Icon displayed inside the FAB.
 * @param contentDescription Accessibility label.
 */
@Composable
fun CatbirdFloatingActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Default.Edit,
    contentDescription: String = "Compose",
) {
    FloatingActionButton(
        onClick = onClick,
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
        )
    }
}

// ---------------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------------

@Preview
@Composable
private fun CatbirdFabPreview() {
    CatbirdThemePreview {
        CatbirdFloatingActionButton(onClick = {})
    }
}

@Preview(uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CatbirdFabDarkPreview() {
    CatbirdThemePreview(darkTheme = true) {
        CatbirdFloatingActionButton(onClick = {})
    }
}
