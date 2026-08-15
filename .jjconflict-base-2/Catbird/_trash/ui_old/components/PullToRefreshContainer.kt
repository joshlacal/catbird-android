package blue.catbird.ui.components

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import blue.catbird.ui.theme.CatbirdThemePreview

/**
 * Convenience wrapper around Material 3 [PullToRefreshBox].
 *
 * @param isRefreshing Whether a refresh is currently in progress.
 * @param onRefresh Callback invoked when the user triggers a refresh.
 * @param modifier Modifier applied to the outer container.
 * @param content Scrollable content (e.g. a [LazyColumn]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullToRefreshContainer(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val state = rememberPullToRefreshState()

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
        state = state,
    ) {
        content()
    }
}

// ---------------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------------

@Preview(showBackground = true)
@Composable
private fun PullToRefreshContainerPreview() {
    CatbirdThemePreview {
        PullToRefreshContainer(
            isRefreshing = false,
            onRefresh = {},
        ) {
            LazyColumn {
                items(5) { index ->
                    ListItem(headlineContent = { Text("Item $index") })
                }
            }
        }
    }
}

@Preview(showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PullToRefreshContainerDarkPreview() {
    CatbirdThemePreview(darkTheme = true) {
        PullToRefreshContainer(
            isRefreshing = true,
            onRefresh = {},
        ) {
            LazyColumn {
                items(5) { index ->
                    ListItem(headlineContent = { Text("Item $index") })
                }
            }
        }
    }
}
