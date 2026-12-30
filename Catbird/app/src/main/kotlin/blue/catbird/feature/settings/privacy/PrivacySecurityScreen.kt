package blue.catbird.feature.settings.privacy

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.settings.AppLockTimeout
import blue.catbird.data.settings.LockScope
import blue.catbird.feature.settings.EmailFlowState
import blue.catbird.feature.settings.SettingsGroupCard
import blue.catbird.feature.settings.SettingsGroupDivider
import blue.catbird.feature.settings.SettingsSectionHeader
import blue.catbird.feature.settings.SettingsSwitchRow
import blue.catbird.security.AppLockErrorUi
import blue.catbird.security.BiometricPromptHelper
import blue.catbird.security.BiometricStatus
import blue.catbird.security.findFragmentActivity
import blue.catbird.security.mapBiometricAuthError
import blue.catbird.security.mapBiometricStatusToRecoveryError
import blue.catbird.security.openDeviceSecuritySettings
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import blue.catbird.ui.insets.CatbirdWindowInsets
import blue.catbird.util.InAppBrowser
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacySecurityScreen(
    onBack: () -> Unit,
    onNavigateToActivityPrivacy: () -> Unit,
    showBackButton: Boolean = true,
    viewModel: PrivacySecurityViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    var showDisable2FADialog by remember { mutableStateOf(false) }
    var showLockScopeDialog by remember { mutableStateOf(false) }
    var showLockTimeoutDialog by remember { mutableStateOf(false) }
    var isAuthenticatingAppLock by remember { mutableStateOf(false) }
    var appLockError by remember { mutableStateOf<AppLockErrorUi?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    viewModel.refreshBiometricStatus()
                    if (viewModel.uiState.value.biometricStatus == BiometricStatus.Available) {
                        appLockError = null
                    }
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(uiState.biometricStatus) {
        if (uiState.biometricStatus == BiometricStatus.Available) {
            appLockError = null
        }
    }

    LaunchedEffect(Unit) {
        viewModel.toastEvents.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(uiState.twoFaFlow, showDisable2FADialog) {
        if (showDisable2FADialog && uiState.twoFaFlow is EmailFlowState.Done) {
            showDisable2FADialog = false
            viewModel.dismiss2FADialog()
        }
    }

    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            TopAppBar(
                windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
                title = { Text(stringResource(R.string.settings_detail_privacy_and_security), style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack) {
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
        ) {
            item {
                SettingsSectionHeader("Security")
            }

            // Biometric App Lock Card
            item {
                val recoveryError =
                    if (uiState.isAppLockEnabled) {
                        mapBiometricStatusToRecoveryError(context, uiState.biometricStatus)
                    } else {
                        null
                    }
                val displayedAppLockError = recoveryError ?: appLockError
                AppLockSettingsCard(
                    isAppLockEnabled = uiState.isAppLockEnabled,
                    biometricStatus = uiState.biometricStatus,
                    lockScope = uiState.lockScope,
                    appLockTimeout = uiState.appLockTimeout,
                    isAuthenticating = isAuthenticatingAppLock,
                    recoveryError = displayedAppLockError,
                    onOpenDeviceSettings = { openDeviceSecuritySettings(context) },
                    onToggleAppLock = { enable ->
                        if (!isAuthenticatingAppLock) {
                            viewModel.refreshBiometricStatus()
                            val currentStatus = viewModel.uiState.value.biometricStatus
                            if (currentStatus != BiometricStatus.Available) {
                                appLockError = mapBiometricStatusToRecoveryError(context, currentStatus)
                            } else {
                                val activity = context.findFragmentActivity()
                                if (activity == null) {
                                    Toast
                                        .makeText(
                                            context,
                                            "Biometric verification requires an active screen-lock activity.",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                } else {
                                    isAuthenticatingAppLock = true
                                    appLockError = null
                                    coroutineScope.launch {
                                        try {
                                            authenticateAppLockToggle(
                                                context = context,
                                                activity = activity,
                                                enable = enable,
                                                viewModel = viewModel,
                                                onError = { appLockError = it },
                                            )
                                        } finally {
                                            isAuthenticatingAppLock = false
                                        }
                                    }
                                }
                            }
                        }
                    },
                    onLockScopeClick = { showLockScopeDialog = true },
                    onLockTimeoutClick = { showLockTimeoutDialog = true },
                )
            }

            // Email 2FA Toggle
            item {
                SettingsGroupCard(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    SettingsSwitchRow(
                        title = "Email 2FA",
                        description = "Require an email confirmation code when signing in to your account.",
                        checked = uiState.emailAuthFactor,
                        enabled = uiState.twoFaFlow !is EmailFlowState.Sending,
                        onCheckedChange = { enable ->
                            if (!enable) {
                                viewModel.toggle2FA(false)
                                if (!uiState.email.isNullOrBlank()) {
                                    showDisable2FADialog = true
                                }
                            } else {
                                viewModel.toggle2FA(true)
                            }
                        },
                        leadingContent = {
                            PrivacyIconBadge(
                                icon = Icons.Filled.Shield,
                                containerColor =
                                    if (uiState.emailAuthFactor) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    },
                                contentColor =
                                    if (uiState.emailAuthFactor) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                            )
                        },
                    )
                    val inlineTwoFaError = (uiState.twoFaFlow as? EmailFlowState.Error)?.message
                    if (!showDisable2FADialog && inlineTwoFaError != null) {
                        Text(
                            text = inlineTwoFaError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier =
                                Modifier
                                    .padding(start = 72.dp, end = 16.dp, bottom = 12.dp)
                                    .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            }

            item {
                AppPasswordsInfoRow(
                    onOpenManagePage = {
                        InAppBrowser.openUrl(context, AppPasswordLinks.MANAGE_URL, useInApp = true)
                    },
                )
            }

            item {
                SettingsSectionHeader("Privacy")
            }

            // Activity Privacy + Logged-out Visibility grouped card
            item {
                val subscriptionSubtitle =
                    when (uiState.allowSubscriptions) {
                        "followers" -> "Anyone who follows me"
                        "mutuals" -> "Only followers who I follow"
                        "none" -> "No one"
                        null -> "Loading..."
                        else -> uiState.allowSubscriptions ?: "Anyone who follows me"
                    }

                SettingsGroupCard(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        headlineContent = { Text(stringResource(R.string.settings_detail_allow_others_to_be_notified_of)) },
                        supportingContent = { Text(subscriptionSubtitle) },
                        leadingContent = {
                            PrivacyIconBadge(
                                icon = Icons.Filled.NotificationsActive,
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        },
                        trailingContent = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        modifier = Modifier.clickable { onNavigateToActivityPrivacy() },
                    )
                    SettingsGroupDivider()
                    SettingsSwitchRow(
                        title = "Logged-out visibility",
                        description =
                            "Request that your profile and posts be hidden from people who are not signed in. " +
                                "Other apps may not honor this request.",
                        checked = uiState.pwiOptOut,
                        enabled = !uiState.pwiPending,
                        onCheckedChange = { viewModel.togglePwiOptOut() },
                        leadingContent = {
                            PrivacyIconBadge(
                                icon = Icons.Filled.VisibilityOff,
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        },
                    )
                }
            }

            // Public content info card
            item {
                Card(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors =
                        CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                        ),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Filled.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Text(
                            stringResource(R.string.settings_detail_at_protocol_is_an_open_and),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }
        }
    }

    if (showDisable2FADialog) {
        var token by remember { mutableStateOf("") }
        val isSending = uiState.twoFaFlow is EmailFlowState.Sending
        AlertDialog(
            onDismissRequest = {
                if (!isSending) {
                    showDisable2FADialog = false
                    viewModel.dismiss2FADialog()
                }
            },
            modifier = Modifier.adaptiveDialogWidth(),
            title = { Text(stringResource(R.string.settings_detail_disable_email_2fa)) },
            text = {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .imePadding(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(stringResource(R.string.settings_detail_enter_the_security_code_sent_to))
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = { Text(stringResource(R.string.settings_detail_security_code)) },
                        singleLine = true,
                        enabled = !isSending,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (uiState.twoFaFlow is EmailFlowState.Error) {
                        Text(
                            text = (uiState.twoFaFlow as EmailFlowState.Error).message,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    if (isSending) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.submitDisable2FA(token)
                    },
                    enabled = token.isNotBlank() && !isSending,
                ) {
                    Text(stringResource(R.string.settings_detail_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showDisable2FADialog = false
                        viewModel.dismiss2FADialog()
                    },
                    enabled = !isSending,
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    if (showLockScopeDialog) {
        LockScopeSelectionDialog(
            selectedScope = uiState.lockScope,
            onSelectScope = { scope ->
                viewModel.setLockScope(scope)
                showLockScopeDialog = false
            },
            onDismiss = { showLockScopeDialog = false },
        )
    }

    if (showLockTimeoutDialog) {
        AppLockTimeoutSelectionDialog(
            selectedTimeout = uiState.appLockTimeout,
            onSelectTimeout = { timeout ->
                viewModel.setAppLockTimeout(timeout)
                showLockTimeoutDialog = false
            },
            onDismiss = { showLockTimeoutDialog = false },
        )
    }
}

private suspend fun authenticateAppLockToggle(
    context: Context,
    activity: FragmentActivity,
    enable: Boolean,
    viewModel: PrivacySecurityViewModel,
    onError: (AppLockErrorUi?) -> Unit,
) {
    val result =
        BiometricPromptHelper.authenticate(
            activity = activity,
            title = if (enable) "Enable App Lock" else "Disable App Lock",
            subtitle =
                if (enable) {
                    "Verify your identity to enable App Lock"
                } else {
                    "Verify your identity to disable App Lock"
                },
        )
    when (result) {
        BiometricPromptHelper.AuthResult.Success -> {
            onError(null)
            viewModel.setAppLockEnabled(enable)
        }
        is BiometricPromptHelper.AuthResult.Error -> {
            viewModel.refreshBiometricStatus()
            onError(mapBiometricAuthError(context, result.errorCode, result.errString))
            Toast
                .makeText(context, result.errString, Toast.LENGTH_SHORT)
                .show()
        }
        BiometricPromptHelper.AuthResult.Cancelled,
        BiometricPromptHelper.AuthResult.Failed,
        -> Unit
    }
}

@Composable
private fun AppLockSettingsCard(
    isAppLockEnabled: Boolean,
    biometricStatus: BiometricStatus,
    lockScope: LockScope,
    appLockTimeout: AppLockTimeout,
    isAuthenticating: Boolean,
    recoveryError: AppLockErrorUi?,
    onOpenDeviceSettings: () -> Unit,
    onToggleAppLock: (Boolean) -> Unit,
    onLockScopeClick: () -> Unit,
    onLockTimeoutClick: () -> Unit,
) {
    val isBiometricAvailable = biometricStatus == BiometricStatus.Available
    val appLockSubtitle =
        when (biometricStatus) {
            BiometricStatus.Available -> "Require biometric or device credential to unlock"
            BiometricStatus.NotEnrolled ->
                "Set up a fingerprint, face unlock, or screen lock in device settings to enable."
            BiometricStatus.NoHardware ->
                "This device does not support biometric or screen lock authentication."
            BiometricStatus.HardwareUnavailable ->
                "Biometric hardware is currently unavailable."
            BiometricStatus.SecurityUpdateRequired ->
                "A security update is required to use biometric unlock."
        }
    val lockScopeSummary =
        when (lockScope) {
            LockScope.ENTIRE_APP -> stringResource(R.string.settings_detail_lock_scope_entire_app_summary)
            LockScope.PRIVATE_CHATS_ONLY -> stringResource(R.string.settings_detail_lock_scope_private_chats_summary)
        }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column {
            SettingsSwitchRow(
                title = "App Lock",
                description = appLockSubtitle,
                checked = isAppLockEnabled,
                enabled = (isBiometricAvailable || isAppLockEnabled) && !isAuthenticating,
                onCheckedChange = onToggleAppLock,
                leadingContent = {
                    PrivacyIconBadge(
                        icon = Icons.Filled.Fingerprint,
                        containerColor =
                            if (isAppLockEnabled) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            },
                        contentColor =
                            if (isAppLockEnabled) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                    )
                },
            )

            if (recoveryError != null) {
                AppLockSettingsRecoveryBanner(
                    error = recoveryError,
                    onOpenDeviceSettings = onOpenDeviceSettings,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                )
            }

            if (isAppLockEnabled) {
                SettingsGroupDivider(startIndent = 72.dp, endIndent = 16.dp, verticalPadding = 0.dp)
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text(stringResource(R.string.settings_detail_lock_scope)) },
                    supportingContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(lockScope.label)
                            Text(
                                text = lockScopeSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    leadingContent = {
                        PrivacyIconBadge(
                            icon = Icons.Filled.Tune,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier.clickable(onClick = onLockScopeClick),
                )

                SettingsGroupDivider(startIndent = 72.dp, endIndent = 16.dp, verticalPadding = 0.dp)
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text(stringResource(R.string.settings_detail_auto_lock_timeout)) },
                    supportingContent = { Text(appLockTimeout.label) },
                    leadingContent = {
                        PrivacyIconBadge(
                            icon = Icons.Filled.Timer,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier.clickable(onClick = onLockTimeoutClick),
                )
            }
        }
    }
}

@Composable
private fun AppLockSettingsRecoveryBanner(
    error: AppLockErrorUi,
    onOpenDeviceSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier =
            modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag("privacy_app_lock_recovery_card"),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = error.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            if (error.showDeviceSettingsAction) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    TextButton(
                        onClick = onOpenDeviceSettings,
                        modifier =
                            Modifier
                                .heightIn(min = 48.dp)
                                .testTag("privacy_app_lock_device_settings_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.misc_device_settings),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LockScopeSelectionDialog(
    selectedScope: LockScope,
    onSelectScope: (LockScope) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.adaptiveDialogWidth(),
        title = { Text(stringResource(R.string.settings_detail_lock_scope)) },
        text = {
            Column(modifier = Modifier.selectableGroup()) {
                LockScope.entries.forEach { scope ->
                    val scopeDescription =
                        when (scope) {
                            LockScope.ENTIRE_APP ->
                                stringResource(R.string.settings_detail_lock_scope_entire_app_summary)
                            LockScope.PRIVATE_CHATS_ONLY ->
                                stringResource(R.string.settings_detail_lock_scope_private_chats_summary)
                        }
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .selectable(
                                    selected = scope == selectedScope,
                                    role = Role.RadioButton,
                                    onClick = { onSelectScope(scope) },
                                ).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = scope == selectedScope,
                            onClick = null,
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = scope.label,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = scopeDescription,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
private fun AppLockTimeoutSelectionDialog(
    selectedTimeout: AppLockTimeout,
    onSelectTimeout: (AppLockTimeout) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.adaptiveDialogWidth(),
        title = { Text(stringResource(R.string.settings_detail_auto_lock_timeout)) },
        text = {
            Column(modifier = Modifier.selectableGroup()) {
                AppLockTimeout.entries.forEach { timeout ->
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .selectable(
                                    selected = timeout == selectedTimeout,
                                    role = Role.RadioButton,
                                    onClick = { onSelectTimeout(timeout) },
                                ).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = timeout == selectedTimeout,
                            onClick = null,
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = timeout.label,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
internal fun PrivacyIconBadge(
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        modifier = Modifier.size(40.dp),
        color = containerColor,
        shape = MaterialTheme.shapes.medium,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = contentColor,
            )
        }
    }
}
