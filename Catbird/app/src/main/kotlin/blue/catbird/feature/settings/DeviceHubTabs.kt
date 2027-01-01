package blue.catbird.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import blue.catbird.R

private data class HubOption(
    val tab: EncryptedDevicesHubTab,
    val label: String,
    val tag: String,
)

@Composable
internal fun DeviceHubTabs(
    selected: EncryptedDevicesHubTab,
    onSelect: (EncryptedDevicesHubTab) -> Unit,
) {
    val options =
        listOf(
            HubOption(EncryptedDevicesHubTab.DEVICES, stringResource(R.string.settings_row_devices_mls), "hub_tab_devices"),
            HubOption(EncryptedDevicesHubTab.PAIR_DEVICE, stringResource(R.string.settings_detail_pair_device), "hub_tab_pair"),
            HubOption(EncryptedDevicesHubTab.RECOVERY_BACKUP, stringResource(R.string.settings_detail_recovery), "hub_tab_recovery"),
        )
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    // Reserve space for the selected icon and both insets even on inactive segments.
    val chrome = with(LocalDensity.current) { 48.dp.roundToPx() }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = constraints.maxWidth / options.size - chrome
        if (options.all { measurer.measure(it.label, style).size.width <= available }) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                options.forEachIndexed { index, item ->
                    SegmentedButton(
                        selected = item.tab == selected,
                        onClick = { onSelect(item.tab) },
                        shape = SegmentedButtonDefaults.itemShape(index, options.size),
                        modifier = Modifier.testTag(item.tag),
                    ) {
                        Text(item.label)
                    }
                }
            }
        } else {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { item ->
                    val active = item.tab == selected
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag(item.tag)
                                .selectable(active, role = Role.RadioButton, onClick = { onSelect(item.tab) }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = active, onClick = null, modifier = Modifier.width(48.dp))
                        Text(item.label, style = style)
                    }
                }
            }
        }
    }
}
