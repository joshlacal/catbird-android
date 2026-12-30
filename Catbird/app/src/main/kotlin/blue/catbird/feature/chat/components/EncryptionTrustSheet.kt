package blue.catbird.feature.chat.components

import android.content.ClipData
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.mls.PeerRepinProposalInfo
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Formats a raw safety number string into 5-character tabular groups (for example, 12 groups of
 * 5 digits displayed in a 3x4 grid). Preserves pre-grouped tokens when already 5-character blocks;
 * otherwise strips separators and chunks every 5 characters.
 */
internal fun formatSafetyNumberGroups(raw: String): List<String> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return emptyList()
    val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val compact = trimmed.filter { it.isLetterOrDigit() }
    return if (tokens.size > 1 && tokens.all { it.length == 5 }) {
        tokens
    } else if (compact.isNotEmpty()) {
        compact.chunked(5)
    } else {
        tokens
    }
}

/**
 * Unified modal bottom sheet for inspecting MLS end-to-end encryption state, directory integrity
 * warnings, grouped 5-digit tabular safety numbers with one-tap copy, hold-timer status, and
 * Verify & Re-pin confirmation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EncryptionTrustSheet(
    proposal: PeerRepinProposalInfo?,
    witnessAnomaly: String?,
    isLoadingProposal: Boolean,
    isConfirmingRepin: Boolean,
    onConfirmRepin: ((did: String, offeredHeadHex: String) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
    var copiedSafetyNumber by remember(proposal?.safetyNumber) { mutableStateOf(false) }

    LaunchedEffect(copiedSafetyNumber) {
        if (copiedSafetyNumber) {
            delay(1_500L)
            copiedSafetyNumber = false
        }
    }

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp)
                    .testTag("encryption_trust_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.chat_encryption_and_safety_number),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 4.dp),
            )

            EncryptionStatusAndSafetyCard(
                proposal = proposal,
                witnessAnomaly = witnessAnomaly,
                isLoadingProposal = isLoadingProposal,
                reduceMotion = reduceMotion,
                copiedSafetyNumber = copiedSafetyNumber,
                onCopySafetyNumber = { safetyNumber ->
                    coroutineScope.launch {
                        clipboard.setClipEntry(
                            ClipEntry(ClipData.newPlainText("Safety number", safetyNumber)),
                        )
                        copiedSafetyNumber = true
                    }
                },
            )

            EncryptionTrustActionCard(
                proposal = proposal,
                isConfirmingRepin = isConfirmingRepin,
                reduceMotion = reduceMotion,
                onConfirmRepin = onConfirmRepin,
                onDismiss = onDismiss,
            )
        }
    }
}

@Composable
private fun EncryptionStatusAndSafetyCard(
    proposal: PeerRepinProposalInfo?,
    witnessAnomaly: String?,
    isLoadingProposal: Boolean,
    reduceMotion: Boolean,
    copiedSafetyNumber: Boolean,
    onCopySafetyNumber: (String) -> Unit,
) {
    val semanticColors = LocalCatbirdSemanticColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.VerifiedUser,
                    contentDescription = null,
                    tint = semanticColors.encryptionShield,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    text = stringResource(R.string.chat_end_to_end_encrypted),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            if (witnessAnomaly != null) {
                WitnessAnomalyDetailBlock(witnessAnomaly = witnessAnomaly)
            }

            when {
                isLoadingProposal -> {
                    SafetyNumberLoadingRow(reduceMotion = reduceMotion)
                }
                proposal != null -> {
                    SafetyNumberProposalSection(
                        proposal = proposal,
                        copiedSafetyNumber = copiedSafetyNumber,
                        onCopySafetyNumber = onCopySafetyNumber,
                    )
                }
                else -> {
                    Text(
                        text = stringResource(R.string.chat_e2e_summary_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun WitnessAnomalyDetailBlock(witnessAnomaly: String) {
    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("encryption_sheet_witness_warning"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(18.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.chat_directory_integrity_warning),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text = stringResource(R.string.chat_a_mismatch_was_detected_between_the),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                if (witnessAnomaly.isNotBlank()) {
                    Text(
                        text = witnessAnomaly,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                    )
                }
            }
        }
    }
}

@Composable
private fun SafetyNumberLoadingRow(reduceMotion: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!reduceMotion) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
            )
        }
        Text(
            text = stringResource(R.string.chat_loading_safety_number),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SafetyNumberProposalSection(
    proposal: PeerRepinProposalInfo,
    copiedSafetyNumber: Boolean,
    onCopySafetyNumber: (String) -> Unit,
) {
    val groups = remember(proposal.safetyNumber) { formatSafetyNumberGroups(proposal.safetyNumber) }
    val holdActive = proposal.holdRemainingMs > 0L
    val holdHours = ((proposal.holdRemainingMs + 3_599_999L) / 3_600_000L).coerceAtLeast(1L)

    Text(
        text = stringResource(R.string.chat_verify_new_safety_number),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )

    Text(
        text = stringResource(R.string.chat_compare_this_safety_number_out_of),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    proposal.oldSafetyNumber?.takeIf { it.isNotBlank() }?.let { oldNumber ->
        Text(
            text = stringResource(R.string.chat_previous_safety_number),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = formatSafetyNumberGroups(oldNumber).joinToString(" "),
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Text(
        text = stringResource(R.string.chat_new_safety_number),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    SafetyNumberGrid(
        groups = groups,
        modifier = Modifier.testTag("peer_repin_safety_number"),
    )

    FilledTonalButton(
        onClick = { onCopySafetyNumber(groups.joinToString(" ")) },
        shape = CircleShape,
        colors =
            ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("copy_safety_number_button"),
    ) {
        Icon(
            imageVector = if (copiedSafetyNumber) Icons.Default.Check else Icons.Default.ContentCopy,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text =
                if (copiedSafetyNumber) {
                    stringResource(R.string.chat_safety_number_copied)
                } else {
                    stringResource(R.string.chat_copy_safety_number)
                },
        )
    }

    if (holdActive) {
        Text(
            text = stringResource(R.string.chat_safety_hold_active_re_pinning_unlocks, holdHours),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.testTag("peer_repin_hold_notice"),
        )
    }
}

@Composable
private fun SafetyNumberGrid(
    groups: List<String>,
    modifier: Modifier = Modifier,
) {
    val rows = remember(groups) { groups.chunked(4) }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            rows.forEach { rowGroups ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowGroups.forEach { block ->
                        Text(
                            text = block,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(4 - rowGroups.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun EncryptionTrustActionCard(
    proposal: PeerRepinProposalInfo?,
    isConfirmingRepin: Boolean,
    reduceMotion: Boolean,
    onConfirmRepin: ((did: String, offeredHeadHex: String) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val holdActive = (proposal?.holdRemainingMs ?: 0L) > 0L
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (proposal != null && onConfirmRepin != null) {
                Button(
                    onClick = { onConfirmRepin(proposal.did, proposal.offeredHeadHex) },
                    enabled = !holdActive && !isConfirmingRepin,
                    shape = CircleShape,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("peer_repin_confirm_button"),
                ) {
                    if (isConfirmingRepin && !reduceMotion) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.chat_verify_re_pin))
                }
            }

            TextButton(
                onClick = onDismiss,
                shape = CircleShape,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("encryption_trust_sheet_close_button"),
            ) {
                Text(stringResource(R.string.common_close))
            }
        }
    }
}
