package blue.catbird.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.theme.topBarInlineTitleStyle
import blue.catbird.ui.insets.CatbirdWindowInsets

private const val LARGE_TEXT_WRAP_THRESHOLD = 1.3f
private const val MAX_BAR_HEIGHT_SCALE = 1.5f
private val MIN_TOUCH_TARGET_SIZE = 48.dp

/**
 * Computes an adaptive [TopAppBar] expanded height that preserves the standard 64 dp
 * height at normal text scales and expands smoothly up to 96 dp when `fontScale > 1.3f`
 * so wrapped 2-line titles do not clip vertically.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun catbirdTopAppBarExpandedHeight(): Dp {
    val fontScale = LocalDensity.current.fontScale
    return if (fontScale > LARGE_TEXT_WRAP_THRESHOLD) {
        TopAppBarDefaults.TopAppBarExpandedHeight * fontScale.coerceIn(1f, MAX_BAR_HEIGHT_SCALE)
    } else {
        TopAppBarDefaults.TopAppBarExpandedHeight
    }
}

/**
 * Shared Catbird Material 3 top app bar wrapper with theme-aware editorial or system title
 * typography, multi-line title wrapping at enlarged font scales (`fontScale > 1.3f`), and
 * guaranteed 48 dp minimum touch targets on navigation and action icons.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatbirdTopAppBar(
    title: String,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    expandedHeight: Dp = catbirdTopAppBarExpandedHeight(),
    windowInsets: WindowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(),
    scrollBehavior: TopAppBarScrollBehavior? = null,
    expressive: Boolean = false,
) {
    val fontScale = LocalDensity.current.fontScale
    val titleStyle = if (expressive) expressiveTopAppBarTitleStyle() else topBarInlineTitleStyle()
    val maxTitleLines = if (fontScale > LARGE_TEXT_WRAP_THRESHOLD) 2 else 1

    CatbirdTopAppBar(
        title = {
            Text(
                text = title,
                style = titleStyle,
                maxLines = maxTitleLines,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier,
        navigationIcon = navigationIcon,
        actions = actions,
        expandedHeight = expandedHeight,
        windowInsets = windowInsets,
        colors = colors,
        scrollBehavior = scrollBehavior,
        expressive = expressive,
    )
}

/**
 * Composable-title overload of [CatbirdTopAppBar] for screens with custom title slots
 * (such as inline search inputs or title + subtitle stacks). Provides the active Catbird
 * top bar title [androidx.compose.ui.text.TextStyle] via [ProvideTextStyle] and enforces
 * 48 dp minimum touch targets on interactive navigation and action controls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatbirdTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    expandedHeight: Dp = catbirdTopAppBarExpandedHeight(),
    windowInsets: WindowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(),
    scrollBehavior: TopAppBarScrollBehavior? = null,
    expressive: Boolean = false,
) {
    val titleStyle = if (expressive) expressiveTopAppBarTitleStyle() else topBarInlineTitleStyle()

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides MIN_TOUCH_TARGET_SIZE) {
        TopAppBar(
            title = {
                ProvideTextStyle(value = titleStyle) {
                    title()
                }
            },
            modifier = modifier,
            navigationIcon = navigationIcon,
            actions = actions,
            expandedHeight = expandedHeight,
            windowInsets = windowInsets,
            colors = colors,
            scrollBehavior = scrollBehavior,
        )
    }
}
