package blue.catbird.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.theme.LocalCatbirdMaterials

private val STACKED_SWITCH_ROW_MAX_WIDTH = 360.dp
private const val STACKED_SWITCH_ROW_MIN_FONT_SCALE = 1.5f

/**
 * The row owns the action and checked state so TalkBack encounters just one switch.
 *
 * When a narrow row (`< 360dp`) carries both a leading icon and supporting description at large
 * text scale (`>= 1.5x`), the description stacks full-width below the header row so long words
 * (for example "confirmation" in Email 2FA at 320dp/2x) do not break mid-word.
 */
@Composable
internal fun SettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    headlineContent: @Composable () -> Unit = { Text(title) },
    leadingContent: (@Composable () -> Unit)? = null,
    containerColor: Color = Color.Transparent,
) {
    val largeFont = LocalDensity.current.fontScale >= STACKED_SWITCH_ROW_MIN_FONT_SCALE
    if (description != null && leadingContent != null && largeFont) {
        BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
            if (maxWidth < STACKED_SWITCH_ROW_MAX_WIDTH) {
                StackedSettingsSwitchRow(
                    description = description,
                    checked = checked,
                    onCheckedChange = onCheckedChange,
                    enabled = enabled,
                    isLoading = isLoading,
                    headlineContent = headlineContent,
                    leadingContent = leadingContent,
                    containerColor = containerColor,
                )
                return@BoxWithConstraints
            }
            StandardSettingsSwitchRow(
                description = description,
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
                isLoading = isLoading,
                headlineContent = headlineContent,
                leadingContent = leadingContent,
                containerColor = containerColor,
            )
        }
    } else {
        StandardSettingsSwitchRow(
            description = description,
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
            isLoading = isLoading,
            headlineContent = headlineContent,
            leadingContent = leadingContent,
            containerColor = containerColor,
        )
    }
}

@Composable
private fun StandardSettingsSwitchRow(
    description: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    headlineContent: @Composable () -> Unit,
    leadingContent: (@Composable () -> Unit)?,
    containerColor: Color,
) {
    ListItem(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .toggleable(
                    value = checked,
                    enabled = enabled && !isLoading,
                    role = Role.Switch,
                    onValueChange = onCheckedChange,
                ),
        colors = ListItemDefaults.colors(containerColor = containerColor),
        headlineContent = headlineContent,
        supportingContent =
            description?.let { text ->
                { Text(text, style = LocalTextStyle.current.copy(textDirection = TextDirection.Content)) }
            },
        leadingContent = leadingContent,
        trailingContent = { SettingsSwitchTrailing(checked = checked, enabled = enabled, isLoading = isLoading) },
    )
}

@Composable
private fun StackedSettingsSwitchRow(
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean,
    isLoading: Boolean,
    headlineContent: @Composable () -> Unit,
    leadingContent: @Composable () -> Unit,
    containerColor: Color,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .background(containerColor)
                .toggleable(
                    value = checked,
                    enabled = enabled && !isLoading,
                    role = Role.Switch,
                    onValueChange = onCheckedChange,
                ).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            leadingContent()
            Box(modifier = Modifier.weight(1f)) {
                ProvideTextStyle(MaterialTheme.typography.bodyLarge) {
                    headlineContent()
                }
            }
            SettingsSwitchTrailing(checked = checked, enabled = enabled, isLoading = isLoading)
        }
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SettingsSwitchTrailing(
    checked: Boolean,
    enabled: Boolean,
    isLoading: Boolean,
) {
    if (isLoading) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp))
    } else {
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
    }
}

@Composable
internal fun EncryptedChatOptInCard(
    mlsEnabled: Boolean,
    cardShape: RoundedCornerShape,
    onSetMlsOptIn: (Boolean) -> Unit,
) {
    val material = LocalCatbirdMaterials.current.glassSubtle
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = material.containerColor),
        border = if (material.isOpaqueFallback) material.borderStroke() else null,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .toggleable(
                        value = mlsEnabled,
                        role = Role.Switch,
                        onValueChange = onSetMlsOptIn,
                    ).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_detail_encrypted_chat_2), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.settings_detail_off_by_default_standard_bluesky_dms),
                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                )
            }
            Switch(
                checked = mlsEnabled,
                onCheckedChange = null,
            )
        }
    }
}
