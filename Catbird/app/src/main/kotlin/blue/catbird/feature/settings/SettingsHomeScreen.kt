package blue.catbird.feature.settings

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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.navigation.Routes
import blue.catbird.theme.LocalCatbirdMaterials
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.theme.topBarInlineTitleStyle
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdSurfaceCard
import blue.catbird.ui.insets.CatbirdWindowInsets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsHomeScreen(
    onBack: () -> Unit,
    onNavigate: (String) -> Unit,
    onAddAccount: () -> Unit = { onNavigate(Routes.ADD_ACCOUNT) },
    onSignedOut: () -> Unit = { onNavigate(Routes.LOGIN) },
    selectedRoute: String? = null,
    viewModel: SettingsHomeViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsHomeContent(
        uiState = uiState,
        onBack = onBack,
        onNavigate = onNavigate,
        onAddAccount = onAddAccount,
        onSignedOut = onSignedOut,
        onSignOutAll = viewModel::signOutAll,
        selectedRoute = selectedRoute,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsHomeContent(
    uiState: SettingsHomeUiState,
    onBack: () -> Unit,
    onNavigate: (String) -> Unit,
    onSignOutAll: (onDone: () -> Unit) -> Unit,
    onAddAccount: () -> Unit = { onNavigate(Routes.ADD_ACCOUNT) },
    onSignedOut: () -> Unit = { onNavigate(Routes.LOGIN) },
    selectedRoute: String? = null,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    var showAccountSwitcher by remember { mutableStateOf(false) }
    var showSignOutAllDialog by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            val isScrolled = scrollBehavior.state.overlappedFraction > 0.01f
            TopAppBar(
                windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
                title = {
                    Text(
                        text = stringResource(R.string.settings_title),
                        style =
                            if (isScrolled) {
                                topBarInlineTitleStyle()
                            } else {
                                expressiveTopAppBarTitleStyle()
                            },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.settings_back))
                    }
                },
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                scrollBehavior = scrollBehavior,
            )
        },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding ->
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "current_account") {
                val profile = uiState.currentProfile
                CatbirdSurfaceCard(
                    onClick = { onNavigate(Routes.SETTINGS_ACCOUNT) },
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 60.dp, bottomEnd = 12.dp, bottomStart = 28.dp),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier.clearAndSetSemantics {},
                            contentAlignment = Alignment.Center,
                        ) {
                            AvatarImage(
                                avatarUrl = profile?.avatarUrl,
                                displayName = profile?.displayName ?: profile?.handle,
                                size = 60.dp,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text =
                                    profile?.displayName?.takeIf { it.isNotBlank() } ?: profile?.handle
                                        ?: stringResource(R.string.settings_row_account),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (profile != null && !profile.displayName.isNullOrBlank()) {
                                Text(
                                    text = profile.displayHandle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                }
            }

            // Account Switcher or Add account
            item(key = "account_switcher") {
                SettingsGroupCard {
                    if (uiState.accounts.size > 1) {
                        SettingsRow(
                            title = stringResource(R.string.settings_switch_account),
                            icon = Icons.Outlined.SwapHoriz,
                            iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                            iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            onClick = { showAccountSwitcher = true },
                        )
                    } else {
                        SettingsRow(
                            title = stringResource(R.string.settings_add_another_account),
                            icon = Icons.Outlined.PersonAdd,
                            iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                            iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            onClick = { showAccountSwitcher = true },
                        )
                    }
                }
            }

            // Section 1: Account & Security
            item {
                SettingsGroup(
                    title = stringResource(R.string.settings_group_account_privacy),
                    labelColor = MaterialTheme.colorScheme.primary,
                ) {
                    SettingsRow(
                        title = stringResource(R.string.settings_row_account),
                        icon = Icons.Outlined.Person,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_ACCOUNT) },
                        isSelected = selectedRoute == Routes.SETTINGS_ACCOUNT,
                    )
                    SettingsGroupDivider()
                    SettingsRow(
                        title = stringResource(R.string.settings_row_privacy_security),
                        icon = Icons.Outlined.Lock,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_PRIVACY) },
                        isSelected = selectedRoute == Routes.SETTINGS_PRIVACY || selectedRoute == Routes.SETTINGS_PRIVACY_ACTIVITY,
                    )
                    SettingsGroupDivider()
                    SettingsRow(
                        title = stringResource(R.string.settings_row_moderation),
                        icon = Icons.Outlined.Policy,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_MODERATION) },
                        isSelected =
                            selectedRoute == Routes.SETTINGS_MODERATION ||
                                selectedRoute == Routes.MODERATION ||
                                selectedRoute == Routes.MODERATION_MUTED ||
                                selectedRoute == Routes.MODERATION_BLOCKED ||
                                selectedRoute == Routes.MODERATION_LISTS ||
                                selectedRoute == Routes.MODERATION_INTERACTION_SETTINGS ||
                                selectedRoute == Routes.MODERATION_VERIFICATION_SETTINGS,
                    )
                    SettingsGroupDivider()
                    SettingsRow(
                        title = stringResource(R.string.settings_row_notifications),
                        supportingText = uiState.notificationsSummary,
                        icon = Icons.Outlined.Notifications,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_NOTIFICATIONS) },
                        isSelected =
                            selectedRoute == Routes.SETTINGS_NOTIFICATIONS || selectedRoute == Routes.SETTINGS_NOTIFICATIONS_ACTIVITY,
                    )
                }
            }

            // Section 2: Preferences & Media
            item {
                SettingsGroup(
                    title = stringResource(R.string.settings_group_preferences),
                    labelColor = MaterialTheme.colorScheme.secondary,
                ) {
                    SettingsRow(
                        title = stringResource(R.string.settings_row_content_media),
                        icon = Icons.Outlined.Tune,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_CONTENT) },
                        isSelected =
                            selectedRoute == Routes.SETTINGS_CONTENT ||
                                selectedRoute == Routes.SETTINGS_EXTERNAL_MEDIA ||
                                selectedRoute == Routes.SETTINGS_FOLLOWING_FEED_PREFS ||
                                selectedRoute == Routes.SETTINGS_THREAD_PREFS,
                    )
                    SettingsGroupDivider()
                    SettingsRow(
                        title = stringResource(R.string.settings_row_appearance),
                        supportingText = uiState.appearanceSummary,
                        icon = Icons.Outlined.Palette,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_APPEARANCE) },
                        isSelected = selectedRoute == Routes.SETTINGS_APPEARANCE,
                    )
                    SettingsGroupDivider()
                    SettingsRow(
                        title = stringResource(R.string.settings_row_accessibility),
                        supportingText = uiState.accessibilitySummary,
                        icon = Icons.Outlined.Accessibility,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_ACCESSIBILITY) },
                        isSelected = selectedRoute == Routes.SETTINGS_ACCESSIBILITY,
                    )
                    SettingsGroupDivider()
                    SettingsRow(
                        title = stringResource(R.string.settings_row_languages),
                        supportingText = uiState.languagesSummary,
                        icon = Icons.Outlined.Language,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_LANGUAGES) },
                        isSelected = selectedRoute == Routes.SETTINGS_LANGUAGES,
                    )
                    SettingsGroupDivider()
                    SettingsRow(
                        title = stringResource(R.string.settings_row_app_icon),
                        supportingText = uiState.appIconSummary,
                        icon = Icons.Outlined.Image,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_APP_ICON) },
                        isSelected = selectedRoute == Routes.SETTINGS_APP_ICON,
                    )
                    SettingsGroupDivider()
                    SettingsRow(
                        title = stringResource(R.string.settings_row_automation_label),
                        icon = Icons.Outlined.SmartToy,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_AUTOMATION_LABEL) },
                        isSelected = selectedRoute == Routes.SETTINGS_AUTOMATION_LABEL,
                    )
                    if (uiState.betaFeaturesAvailable) {
                        SettingsGroupDivider()
                        SettingsRow(
                            title = stringResource(R.string.settings_row_beta_features),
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
                    title = stringResource(R.string.settings_group_communication_devices),
                    labelColor = MaterialTheme.colorScheme.tertiary,
                ) {
                    SettingsRow(
                        title = stringResource(R.string.settings_row_chat),
                        icon = Icons.Outlined.ChatBubbleOutline,
                        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconContentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        onClick = { onNavigate(Routes.SETTINGS_CHAT) },
                        isSelected = selectedRoute == Routes.SETTINGS_CHAT,
                    )
                    SettingsGroupDivider()
                    SettingsRow(
                        title = stringResource(R.string.settings_row_devices_mls),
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
                    title = stringResource(R.string.settings_group_about),
                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    SettingsRow(
                        title = stringResource(R.string.settings_row_about),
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
                val material = LocalCatbirdMaterials.current.glassSubtle
                val signOutContainerColor =
                    if (material.isOpaqueFallback) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
                    }
                val signOutTextColor =
                    if (material.isOpaqueFallback) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.error
                    }
                CatbirdSurfaceCard(
                    onClick = { showSignOutAllDialog = true },
                    containerColor = signOutContainerColor,
                    contentColor = signOutTextColor,
                    shape = MaterialTheme.shapes.large,
                ) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.settings_sign_out_all),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = signOutTextColor,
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
                onAddAccount()
            },
        )
    }

    if (showSignOutAllDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!uiState.isSigningOut) showSignOutAllDialog = false
            },
            title = { Text(stringResource(R.string.settings_sign_out_all)) },
            text = {
                if (uiState.isSigningOut) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        Text(
                            text = stringResource(R.string.settings_detail_signing_out),
                            modifier = Modifier.padding(start = 16.dp),
                        )
                    }
                } else {
                    Text(stringResource(R.string.settings_detail_you_will_be_signed_out_of))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSignOutAll {
                            showSignOutAllDialog = false
                            onSignedOut()
                        }
                    },
                    enabled = !uiState.isSigningOut,
                ) {
                    Text(stringResource(R.string.settings_detail_sign_out_all), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showSignOutAllDialog = false },
                    enabled = !uiState.isSigningOut,
                ) {
                    Text(stringResource(R.string.common_cancel))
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
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = labelColor,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp).semantics { heading() },
        )
        SettingsGroupCard {
            content()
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
    supportingText: String? = null,
    isSelected: Boolean = false,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().semantics { if (isSelected) selected = true },
        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        shape = MaterialTheme.shapes.small,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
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
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                )
                if (!supportingText.isNullOrBlank()) {
                    Text(
                        text = supportingText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
