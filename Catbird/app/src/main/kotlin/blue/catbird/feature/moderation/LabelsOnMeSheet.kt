package blue.catbird.feature.moderation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.ui.adaptive.AdaptiveDimensions
import blue.catbird.ui.adaptive.adaptiveSheetWidth
import blue.catbird.domain.model.LabelValue
import blue.catbird.services.moderation.BSKY_MODERATION_DID
import blue.catbird.services.moderation.GlobalLabels
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.services.moderation.LabelTarget
import blue.catbird.services.moderation.ModerationCause
import blue.catbird.ui.moderation.ModerationCauseStrings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabelsOnMeSheet(
    labels: List<LabelValue>,
    onDismiss: () -> Unit,
    userDid: String? = null,
    onNavigateToLabeler: ((String) -> Unit)? = null,
    appealViewModel: AppealViewModel = hiltViewModel()
) {
    val appealState by appealViewModel.uiState.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = AdaptiveDimensions.MaxSheetWidth,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .adaptiveSheetWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (appealState.selectedLabel != null && !appealState.success) {
                    IconButton(onClick = { appealViewModel.clear() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                } else {
                    Spacer(modifier = Modifier.size(48.dp))
                }

                Text(
                    text = if (appealState.selectedLabel != null) "Appeal Label" else "Labels on this content",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            val selectedLabel = appealState.selectedLabel
            if (selectedLabel != null) {
                // Appeal Form
                if (appealState.success) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "Appeal submitted",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Your appeal has been submitted to the moderation service for review.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp)
                            )
                            Button(
                                onClick = {
                                    appealViewModel.clear()
                                    onDismiss()
                                },
                                shape = androidx.compose.foundation.shape.CircleShape,
                            ) {
                                Text("Done")
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Appealing: ${selectedLabel.value}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Explain why this label should be removed from your content.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp, bottom = 12.dp)
                    )

                    OutlinedTextField(
                        value = appealState.reasonText,
                        onValueChange = { appealViewModel.setReasonText(it) },
                        label = { Text("Reason for appeal") },
                        placeholder = { Text("Provide context or explanation...") },
                        supportingText = { Text("${appealState.reasonText.length} / 300") },
                        minLines = 4,
                        maxLines = 6,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (appealState.error != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = appealState.error ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = { appealViewModel.clear() },
                            shape = androidx.compose.foundation.shape.CircleShape,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Back")
                        }
                        Button(
                            onClick = { appealViewModel.submitAppeal() },
                            enabled = appealState.reasonText.isNotBlank() && !appealState.isSubmitting,
                            shape = androidx.compose.foundation.shape.CircleShape,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (appealState.isSubmitting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Text("Submit Appeal")
                            }
                        }
                    }
                }
            } else {
                // Label List
                if (labels.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No labels applied.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        labels.forEach { label ->
                            LabelOnMeCard(
                                label = label,
                                isSelfLabel = label.src == userDid,
                                onAppeal = { appealViewModel.selectLabel(label) },
                                onNavigateToLabeler = onNavigateToLabeler
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun LabelOnMeCard(
    label: LabelValue,
    isSelfLabel: Boolean,
    onAppeal: () -> Unit,
    onNavigateToLabeler: ((String) -> Unit)? = null
) {
    val def = GlobalLabels.DEFS[label.value]
    val displayName = when (label.value) {
        "porn", "sexual" -> "Adult Content"
        "graphic-media", "gore" -> "Graphic Media"
        "nudity" -> "Non-sexual Nudity"
        else -> def?.localizedName ?: label.value
    }
    val description = def?.localizedDescription ?: "Label applied to this content."

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (isSelfLabel) {
                    Text(
                        text = "Self-labeled",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
            )

            if (!isSelfLabel && label.src.isNotBlank()) {
                val sourceText = if (label.src == BSKY_MODERATION_DID) {
                    "@bsky.app"
                } else {
                    label.src
                }
                Text(
                    text = "Applied by: $sourceText",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(bottom = 6.dp)
                        .then(
                            if (onNavigateToLabeler != null) Modifier.clickable { onNavigateToLabeler(label.src) }
                            else Modifier
                        )
                )

                OutlinedButton(
                    onClick = onAppeal,
                    shape = androidx.compose.foundation.shape.CircleShape,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("Appeal")
                }
            } else if (isSelfLabel) {
                Text(
                    text = "This label was applied by you.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
    }
}
