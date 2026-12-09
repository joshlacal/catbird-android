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
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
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
    val feedback = rememberCatbirdFeedback()
    val view = LocalView.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Accessibility", style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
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
                SettingsSectionHeader("Media")
            }

            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Column {
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            headlineContent = { Text("Require alt text before posting") },
                            supportingContent = {
                                Text("Warn or block posting images and videos without descriptive alternative text.")
                            },
                            trailingContent = {
                                Switch(
                                    checked = uiState.requireAltText,
                                    onCheckedChange = { viewModel.setRequireAltText(it) },
                                    modifier = Modifier.semantics { role = Role.Switch },
                                )
                            },
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        )
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            headlineContent = { Text("Display larger alt text badges") },
                            supportingContent = {
                                Text("Enlarge the ALT badge indicator displayed on media items.")
                            },
                            trailingContent = {
                                Switch(
                                    checked = uiState.largeAltBadgeEnabled,
                                    onCheckedChange = { viewModel.setLargeAltBadgeEnabled(it) },
                                    modifier = Modifier.semantics { role = Role.Switch },
                                )
                            },
                        )
                    }
                }
            }

            item {
                SettingsSectionHeader("Haptics")
            }

            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        headlineContent = { Text("Disable haptic feedback") },
                        supportingContent = {
                            Text("Turn off vibration feedback for likes, reposts, and navigation actions.")
                        },
                        trailingContent = {
                            Switch(
                                checked = uiState.hapticsDisabled,
                                onCheckedChange = { viewModel.setHapticsDisabled(it) },
                                modifier = Modifier.semantics { role = Role.Switch },
                            )
                        },
                    )
                }
            }

            item {
                SettingsSectionHeader(stringResource(R.string.accessibility_section_sounds))
            }

            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        headlineContent = {
                            Text(stringResource(R.string.accessibility_interface_sounds_title))
                        },
                        supportingContent = {
                            Text(stringResource(R.string.accessibility_interface_sounds_description))
                        },
                        trailingContent = {
                            Switch(
                                checked = uiState.interfaceSoundsEnabled,
                                onCheckedChange = { enabled ->
                                    viewModel.setInterfaceSoundsEnabled(enabled)
                                    // Answer with a soft peep when turning sounds on so the user
                                    // hears what they enabled, matching Catbird iOS.
                                    if (enabled) {
                                        feedback.play(FeedbackMoment.BIRD_POKE, view = view)
                                    }
                                },
                                modifier =
                                    Modifier
                                        .semantics { role = Role.Switch }
                                        .testTag("interface_sounds_switch"),
                            )
                        },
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
private fun AccessibilityLivePreviewCard(
    largeAltBadgeEnabled: Boolean,
    hapticsDisabled: Boolean,
    interfaceSoundsEnabled: Boolean,
) {
    val hapticController = rememberHapticFeedbackController(hapticsDisabled = hapticsDisabled)

    Surface(
        shape = RoundedCornerShape(20.dp),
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
                        text = if (largeAltBadgeEnabled) "Large ALT badge active" else "Standard ALT badge",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text =
                            if (hapticsDisabled) {
                                "Haptics muted for post actions"
                            } else {
                                "Haptics enabled for post actions"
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
                    text = if (hapticsDisabled) "Vibration suppressed" else "Tap to test vibration",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilledTonalButton(
                    onClick = { hapticController.performTap() },
                    enabled = !hapticsDisabled,
                ) {
                    Icon(
                        imageVector = Icons.Filled.TouchApp,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (hapticsDisabled) "Haptics muted" else "Test haptics")
                }
            }
        }
    }
}
