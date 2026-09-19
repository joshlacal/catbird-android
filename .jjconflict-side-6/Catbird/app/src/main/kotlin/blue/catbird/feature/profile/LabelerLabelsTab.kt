package blue.catbird.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import blue.catbird.data.prefs.model.LabelPreference

@Composable
fun LabelerLabelsTab(
    handle: String,
    isSubscribed: Boolean,
    labelRows: List<LabelerLabelRow>,
    onSetLabelPref: (String, LabelPreference) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (!isSubscribed) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "Subscribe to @$handle to use these labels.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        }

        if (labelRows.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "This labeler hasn't declared what labels it publishes, and may not be active.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(labelRows, key = { it.def.identifier }) { row ->
                LabelerLabelRowItem(
                    row = row,
                    onSetPref = { pref -> onSetLabelPref(row.def.identifier, pref) }
                )
                HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
            }
        }

        item {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Blocking does not prevent this labeler from placing labels on your account.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
            )
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LabelerLabelRowItem(
    row: LabelerLabelRow,
    onSetPref: (LabelPreference) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        Text(
            text = row.name,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = row.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 6.dp)
        )

        when (row.lockedReason) {
            LockedReason.ADULT_DISABLED -> {
                Text(
                    text = "Adult content is disabled in your settings.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
            LockedReason.GLOBAL_LABEL -> {
                Text(
                    text = "Configured in moderation settings.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
            LockedReason.NOT_SUBSCRIBED -> {
                // Dimmed controls below
            }
            null -> {}
        }

        val isEnabled = row.lockedReason == null

        val availableOptions = if (row.canWarn) {
            listOf(
                LabelPreference.IGNORE to "Show",
                LabelPreference.WARN to "Warn",
                LabelPreference.HIDE to "Hide"
            )
        } else {
            listOf(
                LabelPreference.IGNORE to "Show",
                LabelPreference.HIDE to "Hide"
            )
        }

        val selectedIndex = availableOptions.indexOfFirst { it.first == row.current }.coerceAtLeast(0)

        SingleChoiceSegmentedButtonRow(
            modifier = Modifier.fillMaxWidth()
        ) {
            availableOptions.forEachIndexed { index, (pref, label) ->
                SegmentedButton(
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = availableOptions.size),
                    onClick = { if (isEnabled) onSetPref(pref) },
                    selected = index == selectedIndex,
                    enabled = isEnabled
                ) {
                    Text(label)
                }
            }
        }
    }
}
