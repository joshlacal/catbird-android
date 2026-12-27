package blue.catbird.ui.insets

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable

/**
 * Shared single-owner edge-to-edge [WindowInsets] definitions for Catbird screens.
 *
 * - Scaffolds own `systemBars` plus horizontal `displayCutout` so landscape camera cutouts never
 *   overlap content, while leaving IME insets to explicit keyboard handlers.
 * - Top app bars own `systemBars` plus top and horizontal `displayCutout` internally so bar
 *   surfaces paint continuously behind the status bar and cutout area.
 * - Top and bottom media overlays union `statusBars`/`navigationBars` with edge-scoped
 *   `displayCutout` so portrait top cutouts never introduce dead space above bottom bars and
 *   top/bottom bars never double-pad cutouts.
 */
internal object CatbirdWindowInsets {
    @Composable
    fun scaffoldContentWindowInsets(): WindowInsets =
        ScaffoldDefaults.contentWindowInsets.union(
            WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal),
        )

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun topAppBarWindowInsets(): WindowInsets =
        TopAppBarDefaults.windowInsets.union(
            WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
        )

    @Composable
    fun bottomOverlayInsets(): WindowInsets =
        WindowInsets.navigationBars
            .union(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)

    @Composable
    fun topOverlayInsets(): WindowInsets =
        WindowInsets.statusBars
            .union(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
}
