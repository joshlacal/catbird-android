package blue.catbird.feature.settings.privacy

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Shield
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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.feature.settings.EmailFlowState
import blue.catbird.feature.settings.SettingsSectionHeader
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import blue.catbird.util.InAppBrowser

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacySecurityScreen(
    onBack: () -> Unit,
    onNavigateToActivityPrivacy: () -> Unit,
    viewModel: PrivacySecurityViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showDisable2FADialog by remember { mutableStateOf(false) }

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
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            headlineContent = { Text("Email 2FA") },
                            supportingContent = {
                                Text("Require an email confirmation code when signing in to your account.")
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
                            trailingContent = {
                                Switch(
                                    checked = uiState.emailAuthFactor,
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
                                    enabled = uiState.twoFaFlow !is EmailFlowState.Sending,
                                    modifier = Modifier.semantics { role = Role.Switch },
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
                            modifier = Modifier.padding(horizontal = 16.dp),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        )
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            headlineContent = { Text("Logged-out visibility") },
                            supportingContent = {
                                Text(
                                    "Request that your profile and posts be hidden from people who are not signed in. " +
                                        "Other apps may not honor this request.",
                                )
                            },
                            leadingContent = {
                                PrivacyIconBadge(
                                    icon = Icons.Filled.VisibilityOff,
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                            },
                            trailingContent = {
                                Switch(
                                    checked = uiState.pwiOptOut,
                                    onCheckedChange = { viewModel.togglePwiOptOut() },
                                    enabled = !uiState.pwiPending,
                                    modifier = Modifier.semantics { role = Role.Switch },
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
