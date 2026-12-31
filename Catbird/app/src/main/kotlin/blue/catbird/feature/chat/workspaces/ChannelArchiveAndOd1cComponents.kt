package blue.catbird.feature.chat.workspaces

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.mls.ChannelAuthOutageState
import blue.catbird.mls.ChannelHistoryVisibilityDto
import blue.catbird.mls.ChannelScrollbackSource
import blue.catbird.mls.MlsChannelArchiveBridge
import blue.catbird.theme.CatbirdMotionTransitions

/**
 * Material 3 Expressive `historyVisibility` picker (`Shared | RollingDays | FromJoin`) shared by
 * both channel creation ([WorkspaceSettingsSheet]) and channel settings ([ChannelMemberDrawerSheet]).
 *
 * Uses single-action accessible `>=56dp` radio rows (`RadioButton(onClick = null)` inside
 * `.selectable(..., Role.RadioButton)`), `>=48dp` rolling-day preset chips (`7d/14d/30d/90d`),
 * and Reduce-Motion-aware [CatbirdMotionTransitions].
 */
@Composable
fun ChannelHistoryVisibilityPicker(
    selectedVisibility: ChannelHistoryVisibilityDto,
    onSelectVisibility: (ChannelHistoryVisibilityDto) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isUpdating: Boolean = false,
    onApply: (() -> Unit)? = null,
) {
    val currentRollingDays =
        (selectedVisibility as? ChannelHistoryVisibilityDto.RollingDays)?.rollingDays
            ?: MlsChannelArchiveBridge.DEFAULT_ROLLING_HISTORY_DAYS
    var rollingDaysInput by remember(currentRollingDays) { mutableStateOf(currentRollingDays.toString()) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth().testTag("channel_history_visibility_picker"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp).selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.workspaces_channel_history_section_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            HistoryVisibilityOptionRow(
                title = stringResource(R.string.workspaces_channel_history_shared_title),
                subtitle = stringResource(R.string.workspaces_channel_history_shared_subtitle),
                icon = Icons.Filled.History,
                selected = selectedVisibility is ChannelHistoryVisibilityDto.Shared,
                enabled = enabled && !isUpdating,
                testTag = "channel_history_option_shared",
                onClick = { onSelectVisibility(ChannelHistoryVisibilityDto.Shared) },
            )
            HistoryVisibilityOptionRow(
                title = stringResource(R.string.workspaces_channel_history_rolling_title),
                subtitle =
                    if (selectedVisibility is ChannelHistoryVisibilityDto.RollingDays) {
                        stringResource(
                            R.string.workspaces_channel_history_rolling_days_summary,
                            selectedVisibility.rollingDays.toInt(),
                        )
                    } else {
                        stringResource(R.string.workspaces_channel_history_rolling_subtitle)
                    },
                icon = Icons.Filled.Schedule,
                selected = selectedVisibility is ChannelHistoryVisibilityDto.RollingDays,
                enabled = enabled && !isUpdating,
                testTag = "channel_history_option_rolling",
                onClick = {
                    val days =
                        rollingDaysInput
                            .toUIntOrNull()
                            ?.let(MlsChannelArchiveBridge::clampRollingDays)
                            ?: currentRollingDays
                    onSelectVisibility(ChannelHistoryVisibilityDto.RollingDays(days))
                },
            )

            AnimatedVisibility(
                visible = selectedVisibility is ChannelHistoryVisibilityDto.RollingDays,
                enter = CatbirdMotionTransitions.expandVerticallyEnter(),
                exit = CatbirdMotionTransitions.shrinkVerticallyExit(),
            ) {
                RollingHistoryDaysSelector(
                    selectedDays = currentRollingDays,
                    daysText = rollingDaysInput,
                    enabled = enabled && !isUpdating,
                    onSelectPreset = { days ->
                        rollingDaysInput = days.toString()
                        onSelectVisibility(ChannelHistoryVisibilityDto.RollingDays(days))
                    },
                    onDaysTextChanged = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(4)
                        rollingDaysInput = digits
                        digits.toUIntOrNull()?.takeIf { it > 0u }?.let { parsed ->
                            onSelectVisibility(
                                ChannelHistoryVisibilityDto.RollingDays(
                                    MlsChannelArchiveBridge.clampRollingDays(parsed),
                                ),
                            )
                        }
                    },
                )
            }

            HistoryVisibilityOptionRow(
                title = stringResource(R.string.workspaces_channel_history_from_join_title),
                subtitle = stringResource(R.string.workspaces_channel_history_from_join_subtitle),
                icon = Icons.Filled.Lock,
                selected = selectedVisibility is ChannelHistoryVisibilityDto.FromJoin,
                enabled = enabled && !isUpdating,
                testTag = "channel_history_option_from_join",
                onClick = { onSelectVisibility(ChannelHistoryVisibilityDto.FromJoin) },
            )

            if (onApply != null) {
                Button(
                    onClick = onApply,
                    enabled = enabled && !isUpdating,
                    shape = CircleShape,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("channel_history_visibility_apply_cta"),
                ) {
                    if (isUpdating) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text(text = stringResource(R.string.workspaces_channel_settings_history_apply))
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryVisibilityOptionRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    selected: Boolean,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    val containerColor =
        if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    val contentColor =
        if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        contentColor = contentColor,
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .heightIn(min = 56.dp)
                .selectable(
                    selected = selected,
                    enabled = enabled,
                    role = Role.RadioButton,
                    onClick = onClick,
                ).testTag(testTag),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color =
                        if (selected) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
            }
            RadioButton(selected = selected, onClick = null, enabled = enabled)
        }
    }
}

@Composable
private fun RollingHistoryDaysSelector(
    selectedDays: UInt,
    daysText: String,
    enabled: Boolean,
    onSelectPreset: (UInt) -> Unit,
    onDaysTextChanged: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.workspaces_channel_history_rolling_days_label),
            style = MaterialTheme.typography.labelLarge,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MlsChannelArchiveBridge.ROLLING_HISTORY_DAYS_PRESETS.forEach { preset ->
                FilterChip(
                    selected = selectedDays == preset,
                    onClick = { onSelectPreset(preset) },
                    enabled = enabled,
                    label = {
                        Text(
                            text = stringResource(R.string.workspaces_channel_history_rolling_days_chip, preset.toInt()),
                        )
                    },
                    modifier =
                        Modifier
                            .heightIn(min = 48.dp)
                            .testTag("channel_history_rolling_days_chip_${preset.toInt()}"),
                )
            }
        }
        OutlinedTextField(
            value = daysText,
            onValueChange = onDaysTextChanged,
            enabled = enabled,
            singleLine = true,
            label = { Text(text = stringResource(R.string.workspaces_channel_history_rolling_days_label)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().testTag("channel_history_rolling_days_input"),
        )
    }
}

/**
 * Top-of-transcript Wave 3 Partridge v2 archive scrollback bar displaying:
 * - Current scrollback source (`ARCHIVE_INDEXER`, `INDEXER_WITH_SHARD_FALLBACK`, `PER_ERA_OWNER_SHARDS`)
 * - Active era metadata & `eraArchiveUnavailable` roll-era CTA
 * - Witness recovery note (`witnessRecoveredCount > 0`)
 * - Accessible `>=48dp` Load Older Archive History trigger.
 */
@Composable
fun ChannelArchiveScrollbackBar(
    scrollbackState: ChannelArchiveScrollbackState,
    canRollEra: Boolean,
    onLoadOlderArchive: () -> Unit,
    onRequestEraRoll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("channel_archive_scrollback_bar"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        scrollbackState.eraState?.let { era ->
            Text(
                text =
                    stringResource(
                        R.string.workspaces_channel_era_status,
                        era.eraId.toInt(),
                        era.openingEpoch.toInt(),
                    ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("channel_era_status_label"),
            )
        }

        scrollbackState.lastSource?.let { source ->
            ChannelScrollbackSourceBadge(source = source)
        }

        if (scrollbackState.witnessRecoveredCount > 0) {
            Text(
                text =
                    stringResource(
                        R.string.workspaces_channel_scrollback_witness_note,
                        scrollbackState.witnessRecoveredCount,
                    ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("channel_scrollback_witness_note"),
            )
        }

        if (scrollbackState.isEraArchiveUnavailable) {
            ChannelEraUnavailableCard(
                canRollEra = canRollEra,
                isRolling = scrollbackState.isRollingEra,
                onRequestEraRoll = onRequestEraRoll,
            )
        }

        if (!scrollbackState.errorMessage.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.fillMaxWidth().testTag("channel_scrollback_error"),
            ) {
                Text(
                    text = scrollbackState.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }

        if (scrollbackState.hasMore) {
            OutlinedButton(
                onClick = onLoadOlderArchive,
                enabled = !scrollbackState.isLoadingScrollback,
                shape = CircleShape,
                modifier = Modifier.heightIn(min = 48.dp).testTag("channel_scrollback_load_older_cta"),
            ) {
                if (scrollbackState.isLoadingScrollback) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(text = stringResource(R.string.workspaces_channel_scrollback_loading))
                } else {
                    Icon(imageVector = Icons.Filled.History, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(text = stringResource(R.string.workspaces_channel_scrollback_load_older))
                }
            }
        } else if (scrollbackState.hasFetchedAnyPage) {
            Text(
                text = stringResource(R.string.workspaces_channel_scrollback_end),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("channel_scrollback_end_label"),
            )
        }
    }
}

@Composable
private fun ChannelScrollbackSourceBadge(source: ChannelScrollbackSource) {
    val (icon, label, containerColor, contentColor) =
        when (source) {
            ChannelScrollbackSource.ARCHIVE_INDEXER ->
                ScrollbackBadgeStyle(
                    icon = Icons.Filled.CloudDone,
                    label = stringResource(R.string.workspaces_channel_scrollback_source_indexer),
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            ChannelScrollbackSource.INDEXER_WITH_SHARD_FALLBACK ->
                ScrollbackBadgeStyle(
                    icon = Icons.Filled.Security,
                    label = stringResource(R.string.workspaces_channel_scrollback_source_fallback),
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            ChannelScrollbackSource.PER_ERA_OWNER_SHARDS ->
                ScrollbackBadgeStyle(
                    icon = Icons.Filled.VerifiedUser,
                    label = stringResource(R.string.workspaces_channel_scrollback_source_shards),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
        }
    Surface(
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier.testTag("channel_scrollback_source_badge"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(14.dp))
            Text(text = label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
        }
    }
}

private data class ScrollbackBadgeStyle(
    val icon: ImageVector,
    val label: String,
    val containerColor: androidx.compose.ui.graphics.Color,
    val contentColor: androidx.compose.ui.graphics.Color,
)

@Composable
internal fun ChannelEraUnavailableCard(
    canRollEra: Boolean,
    isRolling: Boolean,
    onRequestEraRoll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = modifier.fillMaxWidth().testTag("channel_era_unavailable_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(imageVector = Icons.Filled.Warning, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    text = stringResource(R.string.workspaces_channel_era_unavailable_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = stringResource(R.string.workspaces_channel_era_unavailable_body),
                style = MaterialTheme.typography.bodySmall,
            )
            if (canRollEra) {
                Button(
                    onClick = onRequestEraRoll,
                    enabled = !isRolling,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("channel_era_roll_cta"),
                ) {
                    if (isRolling) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(text = stringResource(R.string.workspaces_channel_era_rolling))
                    } else {
                        Icon(imageVector = Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(text = stringResource(R.string.workspaces_channel_era_roll_cta))
                    }
                }
            }
        }
    }
}

/**
 * Non-blocking Wave 4 Policy B bounded stale-allow outage banner (`Task W4-2`).
 *
 * Displayed at the top of the channel transcript while `outageState.active == true`.
 * Explicitly does NOT block the composer; shows remaining grace minutes and auto-clears as soon
 * as `outageState.active` returns to `false` on host recovery.
 */
@Composable
fun ChannelAuthOutageBanner(
    outageState: ChannelAuthOutageState,
    modifier: Modifier = Modifier,
    onRefreshStatus: (() -> Unit)? = null,
    nowMs: Long = System.currentTimeMillis(),
) {
    if (!outageState.active) return
    val graceMinutes = remainingOutageGraceMinutes(outageState.staleGraceExpiresAt, nowMs = nowMs)

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = modifier.fillMaxWidth().testTag("channel_auth_outage_banner"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(imageVector = Icons.Filled.CloudOff, contentDescription = null, modifier = Modifier.size(20.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.workspaces_od1c_outage_banner_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text =
                        outageState.message?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.workspaces_od1c_outage_banner_body),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (graceMinutes != null) {
                    Text(
                        text = stringResource(R.string.workspaces_od1c_outage_grace_remaining, graceMinutes),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("channel_auth_outage_grace_label"),
                    )
                }
            }
            if (onRefreshStatus != null) {
                OutlinedButton(
                    onClick = onRefreshStatus,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("channel_auth_outage_refresh_cta"),
                ) {
                    Text(text = stringResource(R.string.workspaces_od1c_outage_refresh_cta))
                }
            }
        }
    }
}

/**
 * Wave 4 `429 RateLimitExceeded` / `RateLimited` backoff notice shown ONLY when `active == false`
 * and `retryAfterSeconds > 0`, ensuring 429 rate limits never falsely trigger Policy B stale-allow.
 */
@Composable
fun ChannelAuthRateLimitedBanner(
    retryAfterSeconds: Int,
    modifier: Modifier = Modifier,
) {
    if (retryAfterSeconds <= 0) return
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.fillMaxWidth().testTag("channel_auth_rate_limited_banner"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Schedule,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.workspaces_od1c_rate_limit_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.workspaces_od1c_rate_limit_body, retryAfterSeconds),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Clear user-facing error banner for legacy third-party PDSes lacking
 * `com.atproto.space.getDelegationToken` (`SpacesUnsupportedByPds`).
 */
@Composable
fun SpacesUnsupportedByPdsBanner(
    modifier: Modifier = Modifier,
    detailMessage: String? = null,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = modifier.fillMaxWidth().testTag("channel_spaces_unsupported_banner"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(imageVector = Icons.Filled.Warning, contentDescription = null, modifier = Modifier.size(20.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.workspaces_od1c_spaces_unsupported_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text =
                        detailMessage?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.workspaces_od1c_spaces_unsupported_body),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/**
 * Admin toggle card in [WorkspaceSettingsSheet] controlling global Wave 4 OD-1C delegation-token
 * enforcement and static `inviteSecret` stripping.
 */
@Composable
internal fun ChannelOd1cEnforcementCard(
    enabled: Boolean,
    isUpdating: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth().testTag("workspace_od1c_enforcement_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.VerifiedUser,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.workspaces_od1c_section_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .toggleable(
                            value = enabled,
                            enabled = !isUpdating,
                            role = Role.Switch,
                            onValueChange = onToggle,
                        ).padding(vertical = 4.dp)
                        .testTag("workspace_od1c_enforcement_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.workspaces_od1c_toggle_title),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.workspaces_od1c_toggle_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = enabled, onCheckedChange = null, enabled = !isUpdating)
            }
        }
    }
}
