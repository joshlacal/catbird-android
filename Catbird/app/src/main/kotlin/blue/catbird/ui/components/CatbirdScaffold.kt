package blue.catbird.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FabPosition
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import blue.catbird.ui.insets.CatbirdWindowInsets

/**
 * Shared Catbird Material 3 [Scaffold] wrapper enforcing Catbird's single-owner edge-to-edge
 * window inset contract.
 *
 * Defaults [contentWindowInsets] to [CatbirdWindowInsets.scaffoldContentWindowInsets] (system bars
 * plus horizontal display cutouts, leaving IME insets to explicit keyboard handlers) and wraps
 * [content] in a [Box] that applies and consumes the scaffold [PaddingValues] so descendant
 * composables never double-pad system bars or cutouts.
 *
 * Full-bleed media screens can pass [applyContentPadding] = `false` to receive raw [PaddingValues]
 * without automatic container padding.
 */
@Composable
fun CatbirdScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    floatingActionButtonPosition: FabPosition = FabPosition.End,
    containerColor: Color = MaterialTheme.colorScheme.background,
    contentColor: Color = contentColorFor(containerColor),
    contentWindowInsets: WindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
    applyContentPadding: Boolean = true,
    content: @Composable BoxScope.(PaddingValues) -> Unit,
) {
    Scaffold(
        modifier = modifier,
        topBar = topBar,
        bottomBar = bottomBar,
        snackbarHost = snackbarHost,
        floatingActionButton = floatingActionButton,
        floatingActionButtonPosition = floatingActionButtonPosition,
        containerColor = containerColor,
        contentColor = contentColor,
        contentWindowInsets = contentWindowInsets,
    ) { padding ->
        if (applyContentPadding) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .consumeWindowInsets(padding),
            ) {
                content(PaddingValues(0.dp))
            }
        } else {
            Box(modifier = Modifier.fillMaxSize()) {
                content(padding)
            }
        }
    }
}
