package blue.catbird.feature.settings.privacy

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Shield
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.feature.settings.EmailFlowState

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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Privacy and Security") },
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
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        ) {
            item {
                SectionHeader("Security")
            }

            // Email 2FA Toggle
            item {
                ListItem(
                    headlineContent = { Text("Email 2FA") },
                    supportingContent = {
                        Text("Require an email confirmation code when signing in to your account.")
                    },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Filled.Shield,
                            contentDescription = null,
                            tint = if (uiState.emailAuthFactor) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = uiState.emailAuthFactor,
                            onCheckedChange = { enable ->
                                if (!enable) {
                                    viewModel.toggle2FA(false)
                                    showDisable2FADialog = true
                                } else {
                                    viewModel.toggle2FA(true)
                                }
                            },
                            modifier = Modifier.semantics { role = Role.Switch },
                        )
                    },
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            item {
                SectionHeader("Privacy")
            }

            // Activity Privacy (Notification Declaration)
            item {
                val subscriptionSubtitle = when (uiState.allowSubscriptions) {
                    "followers" -> "Anyone who follows me"
                    "mutuals" -> "Only followers who I follow"
                    "none" -> "No one"
                    null -> "Loading..."
                    else -> uiState.allowSubscriptions ?: "Anyone who follows me"
                }

                ListItem(
                    headlineContent = { Text("Allow others to be notified of your posts") },
                    supportingContent = { Text(subscriptionSubtitle) },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier.clickable { onNavigateToActivityPrivacy() },
                )
            }

            // Logged-out Visibility (PWI Opt Out)
            item {
                ListItem(
                    headlineContent = { Text("Logged-out visibility") },
                    supportingContent = {
                        Text("Request that your profile and posts be hidden from people who are not signed in. Other apps may not honor this request.")
                    },
                    trailingContent = {
                        Switch(
                            checked = !uiState.pwiOptOut,
                            onCheckedChange = { viewModel.togglePwiOptOut() },
                            enabled = !uiState.pwiPending,
                            modifier = Modifier.semantics { role = Role.Switch },
                        )
                    },
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            // Public content info card
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Filled.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            "AT Protocol is an open and public network. Most settings here are client requests, but public posts, profiles, and blocks remain publicly inspectable on the network.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }

    if (showDisable2FADialog) {
        var token by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = {
                showDisable2FADialog = false
                viewModel.dismiss2FADialog()
            },
            modifier = Modifier.adaptiveDialogWidth(),
            title = { Text("Disable Email 2FA") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .imePadding(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Enter the security code sent to your email to disable Two-Factor Authentication:")
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = { Text("Security Code") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (uiState.twoFaFlow is EmailFlowState.Error) {
                        Text(
                            text = (uiState.twoFaFlow as EmailFlowState.Error).message,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (uiState.twoFaFlow is EmailFlowState.Sending) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.submitDisable2FA(token)
                        showDisable2FADialog = false
                    },
                    enabled = token.isNotBlank() && uiState.twoFaFlow !is EmailFlowState.Sending,
                ) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showDisable2FADialog = false
                    viewModel.dismiss2FADialog()
                }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}
