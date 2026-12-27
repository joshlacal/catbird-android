package blue.catbird.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.theme.LocalCatbirdMaterials

private val SETTINGS_GROUP_CARD_SHAPE = RoundedCornerShape(20.dp)

/**
 * Shared grouped-preference card for Settings and Moderation screens.
 *
 * Reads [LocalCatbirdMaterials.current.glassSubtle] so grouped panels use tonal elevation on
 * Light and Dim surfaces and render a crisp 1 dp opaque border on True Black (OLED) and when
 * Increase Contrast is enabled.
 */
@Composable
internal fun SettingsGroupCard(
    modifier: Modifier = Modifier,
    shape: Shape = SETTINGS_GROUP_CARD_SHAPE,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    columnModifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val material = LocalCatbirdMaterials.current.glassSubtle
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = material.containerColor,
        tonalElevation = material.tonalElevation,
        border = if (material.isOpaqueFallback) material.borderStroke() else null,
    ) {
        Column(
            modifier = columnModifier.fillMaxWidth().padding(contentPadding),
            content = content,
        )
    }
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
    val material = LocalCatbirdMaterials.current.glassSubtle
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = material.containerColor,
        tonalElevation = material.tonalElevation,
        border = if (material.isOpaqueFallback) material.borderStroke() else null,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(contentPadding),
            content = content,
        )
    }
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
    HorizontalDivider(
        modifier = modifier.padding(start = startIndent, end = endIndent, top = verticalPadding, bottom = verticalPadding),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
    )
}
