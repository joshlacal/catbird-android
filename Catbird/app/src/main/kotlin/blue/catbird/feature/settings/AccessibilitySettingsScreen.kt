package blue.catbird.feature.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.components.AltBadge
import blue.catbird.ui.components.rememberHapticFeedbackController
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback
import blue.catbird.ui.insets.CatbirdWindowInsets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccessibilitySettingsScreen(
    onBack: () -> Unit,
    showBackButton: Boolean = true,
    viewModel: AccessibilitySettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val system = LocalAccessibilityPreferences.current
    val feedback = rememberCatbirdFeedback()
    val view = LocalView.current

    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            TopAppBar(
                windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
                title = { Text(stringResource(R.string.settings_row_accessibility), style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                            )
                        }
                    }
                },
            )
        },
    ) { paddingValues ->
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .consumeWindowInsets(paddingValues),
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
                    SettingsGroupDivider()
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
                    SettingsGroupDivider()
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
                    reduceMotion = system.reduceMotion || uiState.reduceMotion,
                )
            }
        }
    }
}

@Composable
private fun AccessibilityGroup(content: @Composable () -> Unit) {
    SettingsGroupCard(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        content()
    }
}

@Composable
internal fun AccessibilityLivePreviewCard(
    largeAltBadgeEnabled: Boolean,
    hapticsDisabled: Boolean,
    interfaceSoundsEnabled: Boolean,
    reduceMotion: Boolean = LocalAccessibilityPreferences.current.reduceMotion,
) {
    val hapticController = rememberHapticFeedbackController(hapticsDisabled = hapticsDisabled)
    val effectiveReduceMotion = reduceMotion || LocalAccessibilityPreferences.current.reduceMotion
    var transitionActive by remember { mutableStateOf(false) }
    val previewScale by animateFloatAsState(
        targetValue = if (transitionActive) 0.92f else 1f,
        animationSpec = CatbirdMotion.spatialFast(),
        label = "accessibility_preview_transition_scale",
    )
    val previewCorner by animateDpAsState(
        targetValue = if (transitionActive) 20.dp else 12.dp,
        animationSpec = CatbirdMotion.spatialFast(),
        label = "accessibility_preview_transition_corner",
    )

    SettingsGroupCard(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(96.dp)
                            .testTag("accessibility_preview_thumbnail")
                            .semantics {
                                stateDescription =
                                    if (transitionActive) {
                                        "Transition preview active"
                                    } else {
                                        "Transition preview resting"
                                    }
                            }.graphicsLayer {
                                scaleX = previewScale
                                scaleY = previewScale
                            }.clip(RoundedCornerShape(previewCorner))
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
                            if (effectiveReduceMotion) {
                                stringResource(R.string.settings_detail_instant_snap_motion_active)
                            } else {
                                stringResource(R.string.settings_detail_expressive_motion_active)
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("accessibility_preview_motion_status"),
                    )
                    Text(
                        text =
                            if (hapticsDisabled) {
                                stringResource(R.string.settings_detail_haptics_muted)
                            } else {
                                stringResource(R.string.settings_detail_haptics_enabled)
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
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FilledTonalButton(
                    onClick = { transitionActive = !transitionActive },
                    modifier =
                        Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("test_transition_button"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_detail_test_transition),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FilledTonalButton(
                    onClick = { hapticController.performTap() },
                    modifier =
                        Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("test_haptics_button"),
                    enabled = !hapticsDisabled,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text =
                            if (hapticsDisabled) {
                                stringResource(R.string.settings_detail_haptics_muted)
                            } else {
                                stringResource(R.string.settings_detail_test_haptics)
                            },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
