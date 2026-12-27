package blue.catbird.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.FilledTonalToggleButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.LocalUiPreferences

/**
 * Native Material 3 Expressive connected button group for mutually exclusive options.
 *
 * Uses Material 3 1.5.0 [ButtonGroupDefaults] connected shapes and [FilledTonalToggleButton]
 * segments with `selectableGroup` and `Role.RadioButton` accessibility semantics, 48dp minimum
 * touch height, clean multi-line wrapping at large font scales, High Contrast border support,
 * and Reduce Motion shape-morph suppression.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun <T> ExpressiveConnectedButtonGroup(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    equalWidth: Boolean = false,
) {
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
    val isHighContrast =
        LocalUiPreferences.current.increaseContrast ||
            LocalAccessibilityPreferences.current.systemContrast > 0f
    val scheme = MaterialTheme.colorScheme
    val colors =
        FilledTonalToggleButtonDefaults.colors(
            containerColor = scheme.surfaceContainerHigh,
            contentColor = scheme.onSurfaceVariant,
            checkedContainerColor = scheme.primaryContainer,
            checkedContentColor = scheme.onPrimaryContainer,
        )
    val border =
        if (isHighContrast) {
            BorderStroke(1.dp, scheme.outline)
        } else {
            null
        }

    Row(
        modifier = modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, option ->
            val isSelected = option == selected
            val expressiveShapes =
                when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                }
            val shapes =
                if (reduceMotion) {
                    val staticShape =
                        if (isSelected) {
                            expressiveShapes.checkedShape
                        } else {
                            expressiveShapes.shape
                        }
                    ToggleButtonShapes(
                        shape = staticShape,
                        pressedShape = staticShape,
                        checkedShape = staticShape,
                    )
                } else {
                    expressiveShapes
                }

            val segmentModifier =
                Modifier
                    .then(if (equalWidth) Modifier.weight(1f) else Modifier)
                    .heightIn(min = 48.dp)
                    .semantics { role = Role.RadioButton }

            FilledTonalToggleButton(
                checked = isSelected,
                onCheckedChange = { onSelect(option) },
                modifier = segmentModifier,
                shapes = shapes,
                colors = colors,
                border = border,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    text = label(option),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    softWrap = true,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
