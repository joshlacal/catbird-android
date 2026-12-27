package blue.catbird.feature.settings

import android.content.ClipData
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.feature.settings.account.BirthDateDialog
import blue.catbird.feature.settings.account.ChangeHandleDialog
import blue.catbird.feature.settings.account.ChangeHandleViewModel
import blue.catbird.feature.settings.account.ChangePasswordDialog
import blue.catbird.feature.settings.account.ChangePasswordViewModel
import blue.catbird.feature.settings.account.DangerZoneViewModel
import blue.catbird.feature.settings.account.DeactivateAccountDialog
import blue.catbird.feature.settings.account.DeleteAccountDialog
import blue.catbird.feature.settings.account.ExportDataDialog
import blue.catbird.feature.settings.account.UpdateEmailDialog
import blue.catbird.feature.settings.account.VerifyEmailDialog
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import blue.catbird.ui.insets.CatbirdWindowInsets
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountSettingsScreen(
    onBack: () -> Unit,
    onSignedOut: () -> Unit = {},
    onBrowseRepository: () -> Unit,
    showBackButton: Boolean = true,
    viewModel: AccountSettingsViewModel = hiltViewModel(),
    changePasswordViewModel: ChangePasswordViewModel = hiltViewModel(),
    changeHandleViewModel: ChangeHandleViewModel = hiltViewModel(),
    dangerZoneViewModel: DangerZoneViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val changePasswordState by changePasswordViewModel.uiState.collectAsStateWithLifecycle()
    val changeHandleState by changeHandleViewModel.uiState.collectAsStateWithLifecycle()
    val dangerZoneState by dangerZoneViewModel.uiState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()

    var showSignOutDialog by rememberSaveable { mutableStateOf(false) }
    var showVerifyEmailDialog by rememberSaveable { mutableStateOf(false) }
    var showUpdateEmailDialog by rememberSaveable { mutableStateOf(false) }
    var showChangePasswordDialog by rememberSaveable { mutableStateOf(false) }
    var showChangeHandleDialog by rememberSaveable { mutableStateOf(false) }
    var showBirthDateDialog by rememberSaveable { mutableStateOf(false) }
    var showExportDialog by rememberSaveable { mutableStateOf(false) }
    var showDeactivateDialog by rememberSaveable { mutableStateOf(false) }
    var showDeleteDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.toastEvents.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            TopAppBar(
                windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
                title = { Text("Account", style = expressiveTopAppBarTitleStyle()) },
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
                SettingsSectionHeader(
                    title = "Account Details",
                    padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                )
            }

            // Handle
            item {
                ListItem(
                    headlineContent = { Text("Handle") },
                    supportingContent = {
                        Text(
                            text = uiState.handle?.let { "@$it" } ?: "Not set",
                            fontWeight = FontWeight.Medium,
                        )
                    },
                    trailingContent = {
                        IconButton(onClick = {
                            changeHandleViewModel.reset()
                            showChangeHandleDialog = true
                        }) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Change handle")
                        }
                    },
                    modifier =
                        Modifier.clickable {
                            changeHandleViewModel.reset()
                            showChangeHandleDialog = true
                        },
                )
            }

            // Email
            item {
                ListItem(
                    headlineContent = { Text("Email") },
                    supportingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(uiState.email ?: "(no email)")
                            if (uiState.emailConfirmed) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = "Verified email",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier =
                                        Modifier
                                            .padding(start = 4.dp)
                                            .size(16.dp),
                                )
                            }
                        }
                    },
                    trailingContent = {
                        TextButton(onClick = {
                            viewModel.dismissEmailDialog()
                            showUpdateEmailDialog = true
                        }) {
                            Text("Update")
                        }
                    },
                )
            }

            // Verify email banner if unconfirmed
            if (!uiState.email.isNullOrBlank() && !uiState.emailConfirmed) {
                item {
                    ListItem(
                        headlineContent = {
                            Text(
                                "Verify your email",
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.SemiBold,
                            )
                        },
                        supportingContent = {
                            Text("Confirm ownership of your email address to enable security features.")
                        },
                        leadingContent = {
                            Icon(
                                Icons.Filled.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        },
                        colors =
                            ListItemDefaults.colors(
                                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f),
                            ),
                        modifier =
                            Modifier.clickable {
                                viewModel.dismissEmailDialog()
                                showVerifyEmailDialog = true
                            },
                    )
                }
            }

            // Password
            item {
                ListItem(
                    headlineContent = { Text("Password") },
                    supportingContent = { Text("Change your account password") },
                    modifier =
                        Modifier.clickable {
                            changePasswordViewModel.reset()
                            showChangePasswordDialog = true
                        },
                )
            }

            // Birthday
            item {
                val formattedBirthDate =
                    uiState.birthDate?.format(
                        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM),
                    ) ?: "Not set"

                ListItem(
                    headlineContent = { Text("Birthday") },
                    supportingContent = { Text(formattedBirthDate) },
                    trailingContent = {
                        IconButton(onClick = { showBirthDateDialog = true }) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Edit birthday")
                        }
                    },
                    modifier = Modifier.clickable { showBirthDateDialog = true },
                )
            }

            // DID
            item {
                val did = uiState.did ?: "Loading..."
                ListItem(
                    headlineContent = { Text("DID") },
                    supportingContent = {
                        Text(
                            text = did,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    trailingContent = {
                        IconButton(onClick = {
                            uiState.did?.let { didValue ->
                                coroutineScope.launch {
                                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("DID", didValue)))
                                    Toast.makeText(context, "DID copied to clipboard", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = "Copy DID",
                            )
                        }
                    },
                )
            }

            // PDS Host
            item {
                ListItem(
                    headlineContent = { Text("PDS Host") },
                    supportingContent = {
                        Text(
                            text = uiState.serviceHost ?: "Unknown",
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            // Data Export
            item {
                SettingsSectionHeader(
                    title = "Data & Export",
                    padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Export my data") },
                    supportingContent = { Text("Download your AT Protocol repository archive (.car)") },
                    modifier = Modifier.clickable { showExportDialog = true },
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Browse a repository backup") },
                    supportingContent = { Text("Open a local .car archive to inspect its records") },
                    modifier = Modifier.clickable(onClick = onBrowseRepository),
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            // Danger Zone
            item {
                SettingsSectionHeader(
                    title = "Danger Zone",
                    padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                )
            }

            item {
                ListItem(
                    headlineContent = {
                        Text(
                            "Deactivate account",
                            color = MaterialTheme.colorScheme.error,
                        )
                    },
                    supportingContent = { Text("Temporarily hide your profile and posts") },
                    modifier = Modifier.clickable { showDeactivateDialog = true },
                )
            }

            item {
                ListItem(
                    headlineContent = {
                        Text(
                            "Delete account",
                            color = MaterialTheme.colorScheme.error,
                        )
                    },
                    supportingContent = { Text("Permanently delete your account and all data") },
                    modifier =
                        Modifier.clickable {
                            dangerZoneViewModel.resetDelete()
                            showDeleteDialog = true
                        },
                )
            }

            item {
                ListItem(
                    headlineContent = {
                        Text(
                            "Sign out",
                            color = MaterialTheme.colorScheme.error,
                        )
                    },
                    modifier = Modifier.clickable { showSignOutDialog = true },
                )
            }
        }
    }

    // Dialogs
    if (showVerifyEmailDialog) {
        VerifyEmailDialog(
            currentEmail = uiState.email,
            flowState = uiState.emailFlow,
            onDismiss = {
                showVerifyEmailDialog = false
                viewModel.dismissEmailDialog()
            },
            onSendCode = { viewModel.startVerifyEmail() },
            onSubmitCode = { token -> viewModel.submitVerifyCode(token) },
        )
    }

    if (showUpdateEmailDialog) {
        UpdateEmailDialog(
            flowState = uiState.emailFlow,
            onDismiss = {
                showUpdateEmailDialog = false
                viewModel.dismissEmailDialog()
            },
            onStartUpdate = { viewModel.startUpdateEmail() },
            onSubmitUpdate = { newEmail, token -> viewModel.submitUpdateEmail(newEmail, token) },
        )
    }

    if (showChangePasswordDialog) {
        ChangePasswordDialog(
            uiState = changePasswordState,
            onDismiss = {
                showChangePasswordDialog = false
                changePasswordViewModel.reset()
            },
            onRequestCode = { changePasswordViewModel.requestCode() },
            onSkipToCode = { changePasswordViewModel.skipToCodeEntry() },
            onChangePassword = { code, password -> changePasswordViewModel.changePassword(code, password) },
            onBack = { changePasswordViewModel.back() },
        )
    }

    if (showChangeHandleDialog) {
        ChangeHandleDialog(
            uiState = changeHandleState,
            onDismiss = {
                showChangeHandleDialog = false
                changeHandleViewModel.reset()
            },
            onSubdomainChanged = { changeHandleViewModel.onSubdomainChanged(it) },
            onSaveProvidedHandle = { changeHandleViewModel.saveProvidedHandle() },
            onDomainChanged = { changeHandleViewModel.onDomainChanged(it) },
            onVerifyDomain = { changeHandleViewModel.verifyDomain(it) },
            onSaveOwnDomain = { changeHandleViewModel.saveOwnDomainHandle() },
            onSwitchPage = { changeHandleViewModel.switchPage(it) },
        )
    }

    if (showBirthDateDialog) {
        BirthDateDialog(
            currentBirthDate = uiState.birthDate,
            onDismiss = { showBirthDateDialog = false },
            onSave = { date ->
                viewModel.saveBirthDate(date)
                showBirthDateDialog = false
            },
        )
    }

    if (showExportDialog) {
        ExportDataDialog(
            isExporting = uiState.isExporting,
            onDismiss = { showExportDialog = false },
            onExportRepo = { viewModel.exportRepo(context) },
        )
    }

    if (showDeactivateDialog) {
        DeactivateAccountDialog(
            isPending = dangerZoneState.deactivatePending,
            error = dangerZoneState.error,
            onDismiss = { showDeactivateDialog = false },
            onConfirmDeactivate = {
                dangerZoneViewModel.deactivate(onDone = {
                    showDeactivateDialog = false
                    onSignedOut()
                })
            },
        )
    }

    if (showDeleteDialog) {
        DeleteAccountDialog(
            uiState = dangerZoneState,
            onDismiss = { showDeleteDialog = false },
            onSendCode = { dangerZoneViewModel.sendDeleteCode() },
            onAdvanceToConfirm = { code, pass -> dangerZoneViewModel.advanceToConfirm(code, pass) },
            onConfirmDelete = { code, pass ->
                dangerZoneViewModel.confirmDelete(code, pass, onDone = {
                    showDeleteDialog = false
                    onSignedOut()
                })
            },
            onSwitchToDeactivate = {
                showDeleteDialog = false
                showDeactivateDialog = true
            },
        )
    }

    if (showSignOutDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!uiState.isLoggingOut) showSignOutDialog = false
            },
            modifier = Modifier.adaptiveDialogWidth(),
            title = { Text("Sign out") },
            text = {
                if (uiState.isLoggingOut) {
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
                    Text("Are you sure you want to sign out of this account?")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.logout {
                            showSignOutDialog = false
                            onSignedOut()
                        }
                    },
                    enabled = !uiState.isLoggingOut,
                ) {
                    Text("Sign out", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showSignOutDialog = false },
                    enabled = !uiState.isLoggingOut,
                ) {
                    Text("Cancel")
                }
            },
        )
    }
}
