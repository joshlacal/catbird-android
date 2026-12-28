package blue.catbird.ui.moderation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.domain.model.LabelValue
import blue.catbird.services.moderation.LabelerView
import blue.catbird.services.moderation.ModerationCause
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModerationDetailsSheet(
    causes: List<ModerationCause>,
    labelers: List<LabelerView> = emptyList(),
    onNavigateToLabeler: ((String) -> Unit)? = null,
    onAppeal: ((LabelValue) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState()

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.thread_mod_content_moderation_details),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.thread_mod_the_following_labels_or_moderation_rules),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
            )

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(causes) { cause ->
                    val desc = ModerationCauseStrings.describe(cause, labelers)
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                        ) {
                            Text(
                                text = desc.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = desc.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp),
                            )

                            if (desc.source != null) {
                                Text(
                                    text = stringResource(R.string.thread_mod_source, desc.source),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier =
                                        Modifier
                                            .padding(top = 6.dp)
                                            .then(
                                                if (cause is ModerationCause.Label &&
                                                    cause.labelerDid != null &&
                                                    onNavigateToLabeler != null
                                                ) {
                                                    Modifier.clickable { onNavigateToLabeler(cause.labelerDid) }
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                )
                            }

                            if (cause is ModerationCause.Label && cause.labelerDid != null && onAppeal != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        onAppeal(
                                            LabelValue(
                                                value = cause.label,
                                                src = cause.labelerDid,
                                                uri = "",
                                                cts = "",
                                            ),
                                        )
                                    },
                                    shape = CircleShape,
                                ) {
                                    Text(stringResource(R.string.thread_mod_appeal_label))
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                FilledTonalButton(
                    onClick = onDismiss,
                    shape = CircleShape,
                ) {
                    Text(stringResource(R.string.common_close))
                }
            }
        }
    }
}
