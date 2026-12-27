package blue.catbird.feature.settings.privacy

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.EnhancedEncryption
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.settings.AppLockTimeout
import blue.catbird.data.settings.LockScope
import blue.catbird.feature.settings.EmailFlowState
import blue.catbird.feature.settings.SettingsSectionHeader
import blue.catbird.feature.settings.SettingsSwitchRow
import blue.catbird.security.BiometricPromptHelper
import blue.catbird.security.BiometricStatus
import blue.catbird.security.findFragmentActivity
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import blue.catbird.util.InAppBrowser
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacySecurityScreen(
    onBack: () -> Unit,
    onNavigateToActivityPrivacy: () -> Unit,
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

    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    viewModel.refreshBiometricStatus()
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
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
        topBar = {
            TopAppBar(
                title = { Text("Privacy and Security", style = expressiveTopAppBarTitleStyle()) },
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
        ) {
            item {
                SettingsSectionHeader("Security")
            }

            // Biometric App Lock Card
            item {
                AppLockSettingsCard(
                    isAppLockEnabled = uiState.isAppLockEnabled,
                    biometricStatus = uiState.biometricStatus,
                    lockScope = uiState.lockScope,
                    appLockTimeout = uiState.appLockTimeout,
                    isMlsChatLockEnabled = uiState.isMlsChatLockEnabled,
                    isAuthenticating = isAuthenticatingAppLock,
                    onToggleAppLock = { enable ->
                        if (uiState.biometricStatus != BiometricStatus.Available || isAuthenticatingAppLock) {
                            return@AppLockSettingsCard
                        }
                        val activity = context.findFragmentActivity()
                        if (activity == null) {
                            Toast
                                .makeText(
                                    context,
                                    "Biometric verification requires an active screen-lock activity.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            return@AppLockSettingsCard
                        }
                        isAuthenticatingAppLock = true
                        coroutineScope.launch {
                            try {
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
                                        viewModel.setAppLockEnabled(enable)
                                    }
                                    is BiometricPromptHelper.AuthResult.Error -> {
                                        Toast
                                            .makeText(context, result.errString, Toast.LENGTH_SHORT)
                                            .show()
                                    }
                                    BiometricPromptHelper.AuthResult.Cancelled,
                                    BiometricPromptHelper.AuthResult.Failed,
                                    -> Unit
                                }
                            } finally {
                                isAuthenticatingAppLock = false
                            }
                        }
                    },
                    onLockScopeClick = { showLockScopeDialog = true },
                    onLockTimeoutClick = { showLockTimeoutDialog = true },
                    onToggleMlsChatLock = { viewModel.setMlsChatLockEnabled(it) },
                )
            }

            // Email 2FA Toggle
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
                            headlineContent = { Text("Allow others to be notified of your posts") },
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
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        )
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
                            "AT Protocol is an open and public network. Most settings here are client requests, but public posts, profiles, and blocks remain publicly inspectable on the network.",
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
            title = { Text("Disable Email 2FA") },
            text = {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .imePadding(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Enter the security code sent to your email to disable Two-Factor Authentication:")
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = { Text("Security Code") },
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
                    Text("Confirm")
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
                    Text("Cancel")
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

@Composable
private fun AppLockSettingsCard(
    isAppLockEnabled: Boolean,
    biometricStatus: BiometricStatus,
    lockScope: LockScope,
    appLockTimeout: AppLockTimeout,
    isMlsChatLockEnabled: Boolean,
    isAuthenticating: Boolean,
    onToggleAppLock: (Boolean) -> Unit,
    onLockScopeClick: () -> Unit,
    onLockTimeoutClick: () -> Unit,
    onToggleMlsChatLock: (Boolean) -> Unit,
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
                enabled = isBiometricAvailable && !isAuthenticating,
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

            if (isAppLockEnabled) {
                HorizontalDivider(
                    modifier = Modifier.padding(start = 72.dp, end = 16.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                )
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text("Lock scope") },
                    supportingContent = { Text(lockScope.label) },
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

                HorizontalDivider(
                    modifier = Modifier.padding(start = 72.dp, end = 16.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                )
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text("Auto-lock timeout") },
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

                if (lockScope == LockScope.PRIVATE_CHATS_ONLY) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 72.dp, end = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                    )
                    SettingsSwitchRow(
                        title = "Lock encrypted chats",
                        description = "Require unlock before opening MLS chats",
                        checked = isMlsChatLockEnabled,
                        onCheckedChange = onToggleMlsChatLock,
                        leadingContent = {
                            PrivacyIconBadge(
                                icon = Icons.Filled.EnhancedEncryption,
                                containerColor =
                                    if (isMlsChatLockEnabled) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    },
                                contentColor =
                                    if (isMlsChatLockEnabled) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                            )
                        },
                    )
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
        title = { Text("Lock scope") },
        text = {
            Column(modifier = Modifier.selectableGroup()) {
                LockScope.entries.forEach { scope ->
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
                        Text(
                            text = scope.label,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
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
        title = { Text("Auto-lock timeout") },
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
                Text("Cancel")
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
