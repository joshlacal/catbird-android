package blue.catbird.feature.settings

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.theme.LocalCatbirdMaterials
import blue.catbird.ui.components.CatbirdSurfaceCard

private val SETTINGS_GROUP_CARD_SHAPE = RoundedCornerShape(20.dp)

/**
 * Shared grouped-preference card for Settings and Moderation screens.
 *
 * Delegates to [CatbirdSurfaceCard] backed by [LocalCatbirdMaterials.current.glassSubtle]
 * so grouped panels use tonal elevation on Light and Dim surfaces and render a crisp 1 dp
 * opaque border on True Black (OLED) and when Increase Contrast is enabled.
 */
@Composable
internal fun SettingsGroupCard(
    modifier: Modifier = Modifier,
    shape: Shape = SETTINGS_GROUP_CARD_SHAPE,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    columnModifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    CatbirdSurfaceCard(
        modifier = modifier,
        shape = shape,
        material = LocalCatbirdMaterials.current.glassSubtle,
        contentPadding = contentPadding,
        columnModifier = columnModifier,
        content = content,
    )
}

/**
 * Clickable overload of [SettingsGroupCard] for single-action grouped cards.
 */
@Composable
internal fun SettingsGroupCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = SETTINGS_GROUP_CARD_SHAPE,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    CatbirdSurfaceCard(
        onClick = onClick,
        modifier = modifier,
        shape = shape,
        material = LocalCatbirdMaterials.current.glassSubtle,
        contentPadding = contentPadding,
        content = content,
    )
}

/**
 * Shared inset divider placed between sibling rows inside a [SettingsGroupCard].
 * Default vertical padding (`4.dp` top/bottom) preserves an `>= 8 dp` gutter between adjacent
 * interactive targets.
 */
@Composable
internal fun SettingsGroupDivider(
    modifier: Modifier = Modifier,
    startIndent: Dp = 16.dp,
    endIndent: Dp = 16.dp,
    verticalPadding: Dp = 4.dp,
) {
    val isOpaqueFallback = LocalCatbirdMaterials.current.glassSubtle.isOpaqueFallback
    HorizontalDivider(
        modifier = modifier.padding(start = startIndent, end = endIndent, top = verticalPadding, bottom = verticalPadding),
        thickness = if (isOpaqueFallback) 1.dp else 0.5.dp,
        color =
            if (isOpaqueFallback) {
                MaterialTheme.colorScheme.outlineVariant
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            },
    )
}
