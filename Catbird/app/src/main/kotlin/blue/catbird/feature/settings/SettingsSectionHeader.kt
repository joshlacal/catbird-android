package blue.catbird.feature.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import blue.catbird.theme.expressiveSectionHeaderStyle

/**
 * Shared section header for Settings screens with expressive defaults and
 * heading accessibility semantics. Screens with bespoke density or typography
 * pass explicit [style], [color], or [padding] overrides.
 */
@Composable
internal fun SettingsSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    style: TextStyle = expressiveSectionHeaderStyle(),
    color: Color = MaterialTheme.colorScheme.primary,
    padding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
) {
    Text(
        text = title,
        style = style,
        color = color,
        modifier = modifier
            .padding(padding)
            .semantics { heading() },
    )
}
