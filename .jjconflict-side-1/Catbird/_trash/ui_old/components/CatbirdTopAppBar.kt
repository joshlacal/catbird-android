package blue.catbird.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import blue.catbird.ui.theme.CatbirdThemePreview

/**
 * Consistent top app bar used across Catbird screens.
 *
 * @param title Title text.
 * @param modifier Modifier applied to the app bar.
 * @param navigationIcon Optional navigation icon composable (e.g. back arrow or avatar).
 * @param actions Optional trailing action icons.
 * @param scrollBehavior Optional scroll behavior for collapsing / elevating on scroll.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatbirdTopAppBar(
    title: String,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable (() -> Unit) = {},
    actions: @Composable RowScope.() -> Unit = {},
    scrollBehavior: TopAppBarScrollBehavior? = null,
    centerAligned: Boolean = true,
    titleContent: (@Composable () -> Unit)? = null,
) {
    val resolvedTitleContent: @Composable () -> Unit = titleContent ?: {
        Text(
            text = title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleLarge,
        )
    }

    if (centerAligned) {
        CenterAlignedTopAppBar(
            title = resolvedTitleContent,
            modifier = modifier,
            navigationIcon = navigationIcon,
            actions = actions,
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
            scrollBehavior = scrollBehavior,
        )
    } else {
        TopAppBar(
            title = resolvedTitleContent,
            modifier = modifier,
            navigationIcon = navigationIcon,
            actions = actions,
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
            scrollBehavior = scrollBehavior,
        )
    }
}

// ---------------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Preview
@Composable
private fun CatbirdTopAppBarPreview() {
    CatbirdThemePreview {
        CatbirdTopAppBar(
            title = "Conversations",
            navigationIcon = {
                IconButton(onClick = {}) {
                    AvatarImage(avatarUrl = null, displayName = "Me", size = 32.dp)
                }
            },
            actions = {
                IconButton(onClick = {}) {
                    Icon(Icons.Default.Settings, contentDescription = "Settings")
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Preview(uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CatbirdTopAppBarDarkPreview() {
    CatbirdThemePreview(darkTheme = true) {
        CatbirdTopAppBar(
            title = "Chat",
            navigationIcon = {
                IconButton(onClick = {}) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            },
        )
    }
}
