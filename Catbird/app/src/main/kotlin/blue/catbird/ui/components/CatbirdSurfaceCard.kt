package blue.catbird.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import blue.catbird.theme.CatbirdMaterialSurface
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.LocalCatbirdMaterials
import blue.catbird.ui.delight.LocalReduceMotionOverride

internal val CATBIRD_SURFACE_CARD_SHAPE: Shape = RoundedCornerShape(20.dp)

/**
 * Shared elevated/bordered surface card backed by [LocalCatbirdMaterials].
 *
 * On Light and Dim themes, applies Material 3 tonal elevation (`1.dp` / `3.dp` / `6.dp`)
 * with no extra border. On True Black (OLED) and Increase Contrast modes
 * ([CatbirdMaterialSurface.isOpaqueFallback] == true), drops tonal elevation to `0.dp`
 * and renders a crisp `1.dp` opaque [CatbirdMaterialSurface.borderStroke].
 */
@Composable
fun CatbirdSurfaceCard(
    modifier: Modifier = Modifier,
    shape: Shape = CATBIRD_SURFACE_CARD_SHAPE,
    material: CatbirdMaterialSurface = LocalCatbirdMaterials.current.glassSubtle,
    containerColor: Color = material.containerColor,
    contentColor: Color = contentColorFor(containerColor),
    border: BorderStroke? = if (material.isOpaqueFallback) material.borderStroke() else null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    columnModifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = if (material.isOpaqueFallback) 0.dp else material.tonalElevation,
        border = border,
    ) {
        Column(
            modifier = columnModifier.fillMaxWidth().padding(contentPadding),
            content = content,
        )
    }
}

/**
 * Clickable overload of [CatbirdSurfaceCard] backed by [LocalCatbirdMaterials].
 */
@Composable
fun CatbirdSurfaceCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = CATBIRD_SURFACE_CARD_SHAPE,
    material: CatbirdMaterialSurface = LocalCatbirdMaterials.current.glassSubtle,
    containerColor: Color = material.containerColor,
    contentColor: Color = contentColorFor(containerColor),
    border: BorderStroke? = if (material.isOpaqueFallback) material.borderStroke() else null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    columnModifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = if (material.isOpaqueFallback) 0.dp else material.tonalElevation,
        border = border,
    ) {
        Column(
            modifier = columnModifier.fillMaxWidth().padding(contentPadding),
            content = content,
        )
    }
}

/**
 * Expressive circular wavy progress indicator that honors both system Reduce Motion
 * and Catbird's Reduce Motion preference by flattening wave amplitude and speed
 * when motion is disabled.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CatbirdWavyProgressIndicator(modifier: Modifier = Modifier) {
    val reduceMotion =
        LocalReduceMotionOverride.current ?: LocalAccessibilityPreferences.current.reduceMotion
    if (reduceMotion) {
        CircularWavyProgressIndicator(
            modifier = modifier,
            amplitude = 0f,
            waveSpeed = 0.dp,
        )
    } else {
        CircularWavyProgressIndicator(modifier = modifier)
    }
}
