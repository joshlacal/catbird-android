package blue.catbird.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.components.AltBadge
import blue.catbird.ui.components.rememberHapticFeedbackController
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccessibilitySettingsScreen(
    onBack: () -> Unit,
    viewModel: AccessibilitySettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val system = LocalAccessibilityPreferences.current
    val feedback = rememberCatbirdFeedback()
    val view = LocalView.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_row_accessibility), style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { paddingValues ->
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item {
                SettingsSectionHeader(stringResource(R.string.accessibility_motion_contrast))
                AccessibilityGroup {
                    SettingsSwitchRow(
                        title = stringResource(R.string.accessibility_reduce_motion),
                        description =
                            stringResource(
                                if (system.systemReduceMotion) {
                                    R.string.accessibility_reduce_motion_system
                                } else {
                                    R.string.accessibility_reduce_motion_description
                                },
                            ),
                        checked = uiState.reduceMotion,
                        onCheckedChange = viewModel::setReduceMotion,
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    SettingsSwitchRow(
                        title = stringResource(R.string.accessibility_increase_contrast),
                        description =
                            stringResource(
                                if (system.systemContrast > 0f) {
                                    R.string.accessibility_increase_contrast_system
                                } else {
                                    R.string.accessibility_increase_contrast_description
                                },
                            ),
                        checked = uiState.increaseContrast,
                        onCheckedChange = viewModel::setIncreaseContrast,
                    )
                }
            }

            item {
                SettingsSectionHeader("Media")
                AccessibilityGroup {
                    SettingsSwitchRow(
                        title = "Require alt text before posting",
                        description = "Warn or block posting images and videos without descriptive alternative text.",
                        checked = uiState.requireAltText,
                        onCheckedChange = viewModel::setRequireAltText,
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    SettingsSwitchRow(
                        title = "Display larger alt text badges",
                        description = "Enlarge the ALT badge indicator displayed on media items.",
                        checked = uiState.largeAltBadgeEnabled,
                        onCheckedChange = viewModel::setLargeAltBadgeEnabled,
                    )
                }
            }

            item {
                SettingsSectionHeader("Haptics")
                AccessibilityGroup {
                    SettingsSwitchRow(
                        title = "Disable haptic feedback",
                        description = "Turn off vibration feedback for likes, reposts, and navigation actions.",
                        checked = uiState.hapticsDisabled,
                        onCheckedChange = viewModel::setHapticsDisabled,
                    )
                }
            }

            item {
                SettingsSectionHeader(stringResource(R.string.accessibility_section_sounds))
                AccessibilityGroup {
                    SettingsSwitchRow(
                        title = stringResource(R.string.accessibility_interface_sounds_title),
                        description = stringResource(R.string.accessibility_interface_sounds_description),
                        checked = uiState.interfaceSoundsEnabled,
                        onCheckedChange = { enabled ->
                            viewModel.setInterfaceSoundsEnabled(enabled)
                            if (enabled) feedback.play(FeedbackMoment.BIRD_POKE, view = view)
                        },
                        modifier = Modifier.testTag("interface_sounds_switch"),
                    )
                }
            }

            item {
                SettingsSectionHeader("Preview")
            }

            item {
                AccessibilityLivePreviewCard(
                    largeAltBadgeEnabled = uiState.largeAltBadgeEnabled,
                    hapticsDisabled = uiState.hapticsDisabled,
                    interfaceSoundsEnabled = uiState.interfaceSoundsEnabled,
                )
            }
        }
    }
}

@Composable
private fun AccessibilityGroup(content: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column { content() }
    }
}

@Composable
private fun AccessibilityLivePreviewCard(
    largeAltBadgeEnabled: Boolean,
    hapticsDisabled: Boolean,
    interfaceSoundsEnabled: Boolean,
) {
    val hapticController = rememberHapticFeedbackController(hapticsDisabled = hapticsDisabled)

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(width = 104.dp, height = 72.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Photo,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier =
                            Modifier
                                .size(28.dp)
                                .align(Alignment.Center),
                    )
                    AltBadge(
                        text = "Sample photo description showing how your ALT badge appears on feed media.",
                        large = largeAltBadgeEnabled,
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text =
                            if (largeAltBadgeEnabled) {
                                stringResource(
                                    R.string.settings_detail_large_alt_badge_active,
                                )
                            } else {
                                stringResource(R.string.settings_detail_standard_alt_badge)
                            },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text =
                            if (hapticsDisabled) {
                                stringResource(R.string.settings_detail_haptics_muted_for_post_actions)
                            } else {
                                stringResource(R.string.settings_detail_haptics_enabled_for_post_actions)
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text =
                            stringResource(
                                if (interfaceSoundsEnabled) {
                                    R.string.accessibility_preview_sounds_on
                                } else {
                                    R.string.accessibility_preview_sounds_off
                                },
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    text =
                        if (hapticsDisabled) {
                            stringResource(
                                R.string.settings_detail_vibration_suppressed,
                            )
                        } else {
                            stringResource(R.string.settings_detail_tap_to_test_vibration)
                        },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilledTonalButton(
                    onClick = { hapticController.performTap() },
                    modifier = Modifier.heightIn(min = 48.dp),
                    enabled = !hapticsDisabled,
                ) {
                    Icon(
                        imageVector = Icons.Filled.TouchApp,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        if (hapticsDisabled) {
                            stringResource(
                                R.string.settings_detail_haptics_muted,
                            )
                        } else {
                            stringResource(R.string.settings_detail_test_haptics)
                        },
                    )
                }
            }
        }
    }
}
