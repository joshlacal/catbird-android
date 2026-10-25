package blue.catbird.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.Accessibility
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Policy
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.navigation.Routes
import coil3.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsHomeScreen(
    onBack: () -> Unit,
    onNavigate: (String) -> Unit,
    selectedRoute: String? = null,
    viewModel: SettingsHomeViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    var showAccountSwitcher by remember { mutableStateOf(false) }
    var showSignOutAllDialog by remember { mutableStateOf(false) }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Settings",
                        style = blue.catbird.theme.expressiveTopAppBarTitleStyle(),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
                scrollBehavior = scrollBehavior,
            )
        },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Profile preview header
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { onNavigate(Routes.SETTINGS_ACCOUNT) },
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val avatar = uiState.currentProfile?.avatarUrl
                        if (avatar != null) {
                            AsyncImage(
                                model = avatar,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape),
                            )
                        } else {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(64.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = uiState.currentProfile?.displayName?.take(1) ?: "@",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.width(16.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = uiState.currentProfile?.displayName?.ifBlank { null } ?: uiState.currentProfile?.handle ?: "Account",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "@${uiState.currentProfile?.handle ?: "..."}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        Icon(
                            imageVector = Icons.Filled.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Account Switcher or Add account
            item {
                if (uiState.accounts.size > 1) {
                    SettingsRow(
                        title = "Switch account",
                        icon = Icons.Outlined.SwapHoriz,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = { showAccountSwitcher = true },
                    )
                } else {
                    SettingsRow(
                        title = "Add another account",
                        icon = Icons.Outlined.PersonAdd,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = { showAccountSwitcher = true },
                    )
                }
            }

            // Section 1: Account & Security
            item {
                SettingsGroup(
                    title = "Account & Privacy",
                    labelColor = MaterialTheme.colorScheme.primary,
                ) {
                    SettingsRow(
                        title = "Account",
                        icon = Icons.Outlined.Person,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_ACCOUNT) },
                        isSelected = selectedRoute == Routes.SETTINGS_ACCOUNT,
                    )
                    SettingsRow(
                        title = "Privacy and security",
                        icon = Icons.Outlined.Lock,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_PRIVACY) },
                        isSelected = selectedRoute == Routes.SETTINGS_PRIVACY || selectedRoute == Routes.SETTINGS_PRIVACY_ACTIVITY,
                    )
                    SettingsRow(
                        title = "Moderation",
                        icon = Icons.Outlined.Policy,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_MODERATION) },
                        isSelected = selectedRoute == Routes.SETTINGS_MODERATION || selectedRoute == Routes.MODERATION ||
                            selectedRoute == Routes.MODERATION_MUTED || selectedRoute == Routes.MODERATION_BLOCKED ||
                            selectedRoute == Routes.MODERATION_LISTS || selectedRoute == Routes.MODERATION_INTERACTION_SETTINGS ||
                            selectedRoute == Routes.MODERATION_VERIFICATION_SETTINGS,
                    )
                    SettingsRow(
                        title = "Notifications",
                        icon = Icons.Outlined.Notifications,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_NOTIFICATIONS) },
                        isSelected = selectedRoute == Routes.SETTINGS_NOTIFICATIONS || selectedRoute == Routes.SETTINGS_NOTIFICATIONS_ACTIVITY,
                    )
                }
            }

            // Section 2: Preferences & Media
            item {
                SettingsGroup(
                    title = "Preferences",
                    labelColor = MaterialTheme.colorScheme.secondary,
                ) {
                    SettingsRow(
                        title = "Content and media",
                        icon = Icons.Outlined.Tune,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_CONTENT) },
                        isSelected = selectedRoute == Routes.SETTINGS_CONTENT || selectedRoute == Routes.SETTINGS_EXTERNAL_MEDIA ||
                            selectedRoute == Routes.SETTINGS_FOLLOWING_FEED_PREFS || selectedRoute == Routes.SETTINGS_THREAD_PREFS,
                    )
                    SettingsRow(
                        title = "Appearance",
                        icon = Icons.Outlined.Palette,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_APPEARANCE) },
                        isSelected = selectedRoute == Routes.SETTINGS_APPEARANCE,
                    )
                    SettingsRow(
                        title = "Accessibility",
                        icon = Icons.Outlined.Accessibility,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_ACCESSIBILITY) },
                        isSelected = selectedRoute == Routes.SETTINGS_ACCESSIBILITY,
                    )
                    SettingsRow(
                        title = "Languages",
                        icon = Icons.Outlined.Language,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_LANGUAGES) },
                        isSelected = selectedRoute == Routes.SETTINGS_LANGUAGES,
                    )
                    SettingsRow(
                        title = "App icon",
                        icon = Icons.Outlined.Image,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_APP_ICON) },
                        isSelected = selectedRoute == Routes.SETTINGS_APP_ICON,
                    )
                    SettingsRow(
                        title = "Automation label",
                        icon = Icons.Outlined.SmartToy,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_AUTOMATION_LABEL) },
                        isSelected = selectedRoute == Routes.SETTINGS_AUTOMATION_LABEL,
                    )
                    if (uiState.betaFeaturesAvailable) {
                        SettingsRow(
                            title = "Beta features",
                            icon = Icons.Outlined.Science,
                            iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                            iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            onClick = { onNavigate(Routes.SETTINGS_BETA_FEATURES) },
                            isSelected = selectedRoute == Routes.SETTINGS_BETA_FEATURES,
                        )
                    }
                }
            }

            // Section 3: Messages & Devices
            item {
                SettingsGroup(
                    title = "Communication & Devices",
                    labelColor = MaterialTheme.colorScheme.tertiary,
                ) {
                    SettingsRow(
                        title = "Chat",
                        icon = Icons.Outlined.ChatBubbleOutline,
                        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_CHAT) },
                        isSelected = selectedRoute == Routes.SETTINGS_CHAT,
                    )
                    SettingsRow(
                        title = "Devices (MLS)",
                        icon = Icons.Outlined.Devices,
                        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        onClick = { onNavigate(Routes.DEVICE_MANAGEMENT) },
                        isSelected = selectedRoute == Routes.DEVICE_MANAGEMENT,
                    )
                }
            }

            // Section 4: About & Sign Out
            item {
                SettingsGroup(
                    title = "About",
                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    SettingsRow(
                        title = "About",
                        icon = Icons.Outlined.Info,
                        iconContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        iconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        onClick = { onNavigate(Routes.SETTINGS_ABOUT) },
                        isSelected = selectedRoute == Routes.SETTINGS_ABOUT,
                    )
                }
            }

            // Sign out
            item {
                Surface(
                    onClick = { showSignOutAllDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f),
                    shape = MaterialTheme.shapes.large,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = "Sign out of all accounts",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }

    if (showAccountSwitcher) {
        AccountSwitcherSheet(
            onDismiss = { showAccountSwitcher = false },
            onAddAccount = {
                showAccountSwitcher = false
                onNavigate(Routes.LOGIN)
            },
        )
    }

    if (showSignOutAllDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!uiState.isSigningOut) showSignOutAllDialog = false
            },
            title = { Text("Sign out of all accounts") },
            text = {
                if (uiState.isSigningOut) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        Text(
                            text = "Signing out...",
                            modifier = Modifier.padding(start = 16.dp),
                        )
                    }
                } else {
                    Text("You will be signed out of all your accounts on this device.")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.signOutAll {
                            showSignOutAllDialog = false
                            onNavigate(Routes.LOGIN)
                        }
                    },
                    enabled = !uiState.isSigningOut,
                ) {
                    Text("Sign out all", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showSignOutAllDialog = false },
                    enabled = !uiState.isSigningOut,
                ) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun SettingsGroup(
    title: String,
    labelColor: Color,
    content: @Composable () -> Unit,
) {
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = labelColor,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
        )
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.extraLarge,
        ) {
            Column(
                modifier = Modifier.padding(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun SettingsRow(
    title: String,
    icon: ImageVector,
    iconContainerColor: Color,
    iconContentColor: Color,
    onClick: () -> Unit,
    isSelected: Boolean = false,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        color = if (isSelected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        shape = MaterialTheme.shapes.large,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                modifier = Modifier.size(40.dp),
                color = iconContainerColor,
                shape = MaterialTheme.shapes.medium,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = iconContentColor,
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Filled.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
