package blue.catbird.feature.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.insets.CatbirdWindowInsets

/**
 * Shared scaffold for Settings screens with expressive top app bar defaults,
 * edge-to-edge window insets, and optional back navigation. Screens with bespoke
 * typography, scrolling behavior, actions, or snackbar hosts pass explicit overrides.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreenScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    showBackButton: Boolean = true,
    titleStyle: TextStyle? = expressiveTopAppBarTitleStyle(),
    scrolledTitleStyle: TextStyle? = null,
    titleMaxLines: Int = Int.MAX_VALUE,
    titleOverflow: TextOverflow = TextOverflow.Clip,
    backContentDescription: String = "Back",
    actions: @Composable RowScope.() -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    scrollBehavior: TopAppBarScrollBehavior? = null,
    topBarColors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(),
    containerColor: Color = MaterialTheme.colorScheme.background,
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        modifier = modifier,
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        snackbarHost = snackbarHost,
        containerColor = containerColor,
        topBar = {
            val isScrolled = scrollBehavior != null && scrollBehavior.state.overlappedFraction > 0.01f
            val activeTitleStyle =
                if (isScrolled && scrolledTitleStyle != null) {
                    scrolledTitleStyle
                } else {
                    titleStyle
                }
            TopAppBar(
                windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
                title = {
                    if (activeTitleStyle != null) {
                        Text(
                            text = title,
                            style = activeTitleStyle,
                            maxLines = titleMaxLines,
                            overflow = titleOverflow,
                        )
                    } else {
                        Text(
                            text = title,
                            maxLines = titleMaxLines,
                            overflow = titleOverflow,
                        )
                    }
                },
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = backContentDescription,
                            )
                        }
                    }
                },
                actions = actions,
                colors = topBarColors,
                scrollBehavior = scrollBehavior,
            )
        },
        content = content,
    )
}
