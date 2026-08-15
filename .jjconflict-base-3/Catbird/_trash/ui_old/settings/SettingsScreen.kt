package blue.catbird.ui.settings

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.BuildConfig
import blue.catbird.ui.components.CatbirdScreenScaffold
import blue.catbird.ui.theme.CatbirdTheme

/**
 * Main settings hub screen.
 *
 * Displays sections that navigate to dedicated sub-screens:
 * Account, Appearance, Content, Notifications, Privacy, About,
 * and account-level actions (sign out, delete account).
 */
@Composable
fun SettingsScreen(
  onNavigateBack: () -> Unit = {},
  onNavigateToAppearance: () -> Unit = {},
  onNavigateToContent: () -> Unit = {},
  onNavigateToNotifications: () -> Unit = {},
  onNavigateToAccount: () -> Unit = {},
  onNavigateToMutedAccounts: () -> Unit = {},
  onNavigateToBlockedAccounts: () -> Unit = {},
  onNavigateToAuth: () -> Unit = {},
  viewModel: SettingsViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val signOutComplete by viewModel.signOutComplete.collectAsStateWithLifecycle()

  LaunchedEffect(signOutComplete) {
    if (signOutComplete) onNavigateToAuth()
  }

  SettingsScreenScaffold(
    title = "Settings",
    onNavigateBack = onNavigateBack,
  ) {
      // -- Account ----------------------------------------------------------
      SettingsSection(title = "Account") {
        ClickablePreference(
          title = "Account Settings",
          subtitle = "Handle, email, two-factor auth",
          icon = Icons.Default.Person,
          onClick = onNavigateToAccount,
        )
      }

      HorizontalDivider()

      // -- Appearance -------------------------------------------------------
      SettingsSection(title = "Appearance") {
        ClickablePreference(
          title = "Appearance",
          subtitle = "Theme, text size",
          icon = Icons.Default.Face,
          onClick = onNavigateToAppearance,
        )
      }

      HorizontalDivider()

      // -- Content ----------------------------------------------------------
      SettingsSection(title = "Content") {
        ClickablePreference(
          title = "Content Preferences",
          subtitle = "Content filters, thread sorting",
          icon = Icons.Default.Settings,
          onClick = onNavigateToContent,
        )
      }

      HorizontalDivider()

      // -- Notifications ----------------------------------------------------
      SettingsSection(title = "Notifications") {
        ClickablePreference(
          title = "Notification Preferences",
          subtitle = "Choose which notifications you receive",
          icon = Icons.Default.Notifications,
          onClick = onNavigateToNotifications,
        )
      }

      HorizontalDivider()

      // -- Privacy ----------------------------------------------------------
      SettingsSection(title = "Privacy") {
        SwitchPreference(
          title = "Hide Read Receipts",
          subtitle = "Don't let others know when you've read their messages",
          checked = uiState.hideReadReceipts,
          onCheckedChange = { viewModel.onEvent(SettingsEvent.SetHideReadReceipts(it)) },
          icon = Icons.Default.CheckCircle,
        )

        ClickablePreference(
          title = "Muted Accounts",
          subtitle = "Manage muted accounts",
          icon = Icons.Default.Face,
          onClick = onNavigateToMutedAccounts,
        )

        ClickablePreference(
          title = "Blocked Accounts",
          subtitle = "Manage blocked accounts",
          icon = Icons.Default.Lock,
          onClick = onNavigateToBlockedAccounts,
        )
      }

      HorizontalDivider()

      // -- About ------------------------------------------------------------
      SettingsSection(title = "About") {
        InfoPreference(
          title = "App Version",
          value = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
          icon = Icons.Default.Info,
        )
        InfoPreference(
          title = "Build Type",
          value = if (BuildConfig.DEBUG) "Debug" else "Release",
          icon = Icons.Default.Info,
        )
        InfoPreference(
          title = "Android Version",
          value = "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
          icon = Icons.Default.Phone,
        )
        ClickablePreference(
          title = "Privacy Policy",
          subtitle = "View our privacy policy",
          icon = Icons.Default.Info,
          onClick = { /* TODO: open URL */ },
        )
        ClickablePreference(
          title = "Terms of Service",
          subtitle = "View our terms of service",
          icon = Icons.Default.Info,
          onClick = { /* TODO: open URL */ },
        )
        ClickablePreference(
          title = "Open Source Licenses",
          subtitle = "View licenses for open source software",
          icon = Icons.Default.Info,
          onClick = { /* TODO: open licenses */ },
        )
      }

      HorizontalDivider()

      // -- Account actions --------------------------------------------------
      SettingsSection(title = "Account Actions") {
        ClickablePreference(
          title = "Sign Out",
          subtitle = if (uiState.isSigningOut) "Signing out…" else "Sign out of your account",
          icon = Icons.AutoMirrored.Filled.ExitToApp,
          onClick = { viewModel.onEvent(SettingsEvent.ConfirmSignOut) },
          tintColor = MaterialTheme.colorScheme.error,
        )
        ClickablePreference(
          title = "Delete Account",
          subtitle = "Permanently delete your account",
          icon = Icons.Default.Delete,
          onClick = { viewModel.onEvent(SettingsEvent.ShowDeleteConfirmation) },
          tintColor = MaterialTheme.colorScheme.error,
        )
      }
  }

  // -- Dialogs --------------------------------------------------------------

  if (uiState.showSignOutConfirmation) {
    AlertDialog(
      onDismissRequest = { viewModel.onEvent(SettingsEvent.DismissSignOut) },
      title = { Text("Sign Out?") },
      text = { Text("Are you sure you want to sign out? You will need to sign in again.") },
      confirmButton = {
        TextButton(onClick = { viewModel.onEvent(SettingsEvent.SignOut) }) {
          Text("Sign Out", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { viewModel.onEvent(SettingsEvent.DismissSignOut) }) {
          Text("Cancel")
        }
      },
    )
  }

  if (uiState.showDeleteConfirmation) {
    AlertDialog(
      onDismissRequest = { viewModel.onEvent(SettingsEvent.DismissDeleteConfirmation) },
      title = { Text("Delete Account?") },
      text = {
        Text(
          "This will permanently delete your account and all associated data. " +
            "This action cannot be undone."
        )
      },
      confirmButton = {
        TextButton(onClick = { viewModel.onEvent(SettingsEvent.DismissDeleteConfirmation) }) {
          Text("Delete", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { viewModel.onEvent(SettingsEvent.DismissDeleteConfirmation) }) {
          Text("Cancel")
        }
      },
    )
  }
}

// ===========================================================================
// Reusable preference composables (shared across sub-screens)
// ===========================================================================

@Composable
internal fun SettingsSection(
  title: String,
  content: @Composable ColumnScope.() -> Unit,
) {
  val spacing = CatbirdTheme.spacing
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = spacing.small),
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.titleSmall,
      color = MaterialTheme.colorScheme.primary,
      modifier = Modifier.padding(
        horizontal = spacing.screenHorizontal,
        vertical = spacing.small,
      ),
    )
    content()
  }
}

@Composable
internal fun SwitchPreference(
  title: String,
  subtitle: String? = null,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  icon: ImageVector? = null,
  enabled: Boolean = true,
) {
  val spacing = CatbirdTheme.spacing
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(enabled = enabled) { onCheckedChange(!checked) }
      .padding(horizontal = spacing.screenHorizontal, vertical = spacing.medium),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (icon != null) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(24.dp),
        tint = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant
        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
      )
      Spacer(modifier = Modifier.width(spacing.large))
    }

    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.bodyLarge,
        color = if (enabled) MaterialTheme.colorScheme.onSurface
        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
      )
      if (subtitle != null) {
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant
          else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        )
      }
    }

    Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
  }
}

@Composable
internal fun ClickablePreference(
  title: String,
  subtitle: String? = null,
  icon: ImageVector? = null,
  onClick: () -> Unit,
  tintColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
  val spacing = CatbirdTheme.spacing
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .padding(horizontal = spacing.screenHorizontal, vertical = spacing.medium),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (icon != null) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(24.dp),
        tint = tintColor,
      )
      Spacer(modifier = Modifier.width(spacing.large))
    }

    Column(modifier = Modifier.weight(1f)) {
      Text(text = title, style = MaterialTheme.typography.bodyLarge)
      if (subtitle != null) {
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    Icon(
      imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
internal fun RadioPreference(
  title: String,
  selected: Boolean,
  onClick: () -> Unit,
  subtitle: String? = null,
  enabled: Boolean = true,
) {
  val spacing = CatbirdTheme.spacing
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(enabled = enabled, onClick = onClick)
      .padding(horizontal = spacing.screenHorizontal, vertical = spacing.medium),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(
      selected = selected,
      onClick = onClick,
      enabled = enabled,
    )
    Spacer(modifier = Modifier.width(spacing.medium))

    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.bodyLarge,
        color = if (enabled) MaterialTheme.colorScheme.onSurface
        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
      )
      if (subtitle != null) {
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant
          else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        )
      }
    }
  }
}

@Composable
internal fun InfoPreference(
  title: String,
  value: String,
  icon: ImageVector? = null,
) {
  val spacing = CatbirdTheme.spacing
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = spacing.screenHorizontal, vertical = spacing.medium),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (icon != null) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(24.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(modifier = Modifier.width(spacing.large))
    }

    Column(modifier = Modifier.weight(1f)) {
      Text(text = title, style = MaterialTheme.typography.bodyLarge)
      Text(
        text = value,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
internal fun SettingsScreenScaffold(
  title: String,
  onNavigateBack: (() -> Unit)? = null,
  content: @Composable ColumnScope.() -> Unit,
) {
  val spacing = CatbirdTheme.spacing

  CatbirdScreenScaffold(
    title = title,
    onNavigateBack = onNavigateBack,
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState()),
    ) {
      content()
      Spacer(modifier = Modifier.height(spacing.large))
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun SettingsScreenPreview() {
  CatbirdTheme {
    // Cannot preview with hiltViewModel; show placeholder structure
    SettingsScreenScaffold(title = "Settings") {
      SettingsSection("Account") {
        ClickablePreference("Account Settings", "Handle, email", Icons.Default.Person, {})
      }
      HorizontalDivider()
      SettingsSection("Appearance") {
        ClickablePreference("Appearance", "Theme, text size", Icons.Default.Face, {})
      }
    }
  }
}
