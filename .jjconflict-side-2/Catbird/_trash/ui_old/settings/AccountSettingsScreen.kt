package blue.catbird.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import blue.catbird.ui.components.CatbirdTextField
import blue.catbird.ui.theme.CatbirdTheme

/**
 * Account settings sub-screen.
 *
 * Manages handle, email, two-factor authentication,
 * data export, and account deletion.
 *
 * Note: Actual AT Protocol mutations (change handle, delete account)
 * require server-side calls which are stubbed for now.
 */
@Composable
fun AccountSettingsScreen(
  onNavigateBack: () -> Unit = {},
) {
  var showChangeHandleDialog by remember { mutableStateOf(false) }
  var showExportConfirmation by remember { mutableStateOf(false) }
  var twoFactorEnabled by remember { mutableStateOf(false) }
  val spacing = CatbirdTheme.spacing

  SettingsScreenScaffold(
    title = "Account",
    onNavigateBack = onNavigateBack,
  ) {
      // -- Identity ---------------------------------------------------------
      SettingsSection(title = "Identity") {
        ClickablePreference(
          title = "Change Handle",
          subtitle = "Update your @handle",
          icon = Icons.Default.AlternateEmail,
          onClick = { showChangeHandleDialog = true },
        )
        ClickablePreference(
          title = "Email",
          subtitle = "Manage your email address",
          icon = Icons.Default.Email,
          onClick = { /* TODO: navigate to email settings */ },
        )
        ClickablePreference(
          title = "Change Password",
          subtitle = "Update your account password",
          icon = Icons.Default.Lock,
          onClick = { /* TODO: navigate to password change */ },
        )
      }

      HorizontalDivider()

      // -- Security ---------------------------------------------------------
      SettingsSection(title = "Security") {
        SwitchPreference(
          title = "Two-Factor Authentication",
          subtitle = if (twoFactorEnabled) "Enabled — extra security on sign-in"
          else "Add an extra layer of security",
          checked = twoFactorEnabled,
          onCheckedChange = { twoFactorEnabled = it },
          icon = Icons.Default.Shield,
        )
      }

      HorizontalDivider()

      // -- Data -------------------------------------------------------------
      SettingsSection(title = "Your Data") {
        ClickablePreference(
          title = "Export Account Data",
          subtitle = "Download a copy of your data (CAR file)",
          icon = Icons.Default.Download,
          onClick = { showExportConfirmation = true },
        )
      }
  }

  // -- Dialogs --------------------------------------------------------------

  if (showChangeHandleDialog) {
    var newHandle by remember { mutableStateOf("") }
    AlertDialog(
      onDismissRequest = { showChangeHandleDialog = false },
      title = { Text("Change Handle") },
      text = {
        Column {
          Text("Enter your new handle:")
          Spacer(modifier = Modifier.height(spacing.small))
          CatbirdTextField(
            value = newHandle,
            onValueChange = { newHandle = it },
            label = { Text("Handle") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            showChangeHandleDialog = false
            // TODO: call Petrel SDK to update handle
          },
          enabled = newHandle.isNotBlank(),
        ) {
          Text("Update")
        }
      },
      dismissButton = {
        TextButton(onClick = { showChangeHandleDialog = false }) { Text("Cancel") }
      },
    )
  }

  if (showExportConfirmation) {
    AlertDialog(
      onDismissRequest = { showExportConfirmation = false },
      title = { Text("Export Account Data") },
      text = {
        Text("This will request a copy of your account data. The download may take a few minutes.")
      },
      confirmButton = {
        TextButton(onClick = {
          showExportConfirmation = false
          // TODO: initiate account export via Petrel SDK
        }) {
          Text("Export")
        }
      },
      dismissButton = {
        TextButton(onClick = { showExportConfirmation = false }) { Text("Cancel") }
      },
    )
  }
}

@Preview(showBackground = true)
@Composable
private fun AccountSettingsPreview() {
  CatbirdTheme {
    SettingsScreenScaffold(title = "Account") {
      SettingsSection("Identity") {
        ClickablePreference("Change Handle", "@yourhandle", Icons.Default.AlternateEmail, {})
        ClickablePreference("Email", "Manage your email", Icons.Default.Email, {})
      }
      HorizontalDivider()
      SettingsSection("Security") {
        SwitchPreference("Two-Factor Auth", "Extra security", false, {})
      }
    }
  }
}
