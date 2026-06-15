package blue.catbird.feature.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.Accessibility
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Policy
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.settings.MLSPushTokenTerminalFailureNotice
import blue.catbird.ui.components.AvatarImage
import kotlinx.coroutines.launch

/**
 * Bottom sheet shown when the user taps their avatar in the top trailing corner.
 * Mirrors the iOS Settings sheet surface: account header at the top (tappable
 * once account switching lands), grouped settings rows, destructive Sign Out
 * at the bottom.
 *
 * Each row currently reports clicks to the caller so placeholder destinations
 * can be wired in as full settings screens ship.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountSheet(
    onDismiss: () -> Unit,
    onViewProfile: (String) -> Unit,
    onLoggedOut: () -> Unit,
    onRowSelected: (AccountSheetRow) -> Unit = {},
    viewModel: AccountSheetViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    val close = remember(sheetState, onDismiss) {
        {
            scope.launch {
                sheetState.hide()
                onDismiss()
            }
            Unit
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        tonalElevation = 0.dp,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item {
                AccountHeaderRow(
                    displayName = state.displayName,
                    handle = state.handle,
                    avatarUrl = state.avatarUrl,
                    onClick = {
                        val did = state.did ?: return@AccountHeaderRow
                        close()
                        onViewProfile(did)
                    },
                )
            }

            state.pushTokenTerminalFailureNotice?.let { notice ->
                item { SectionSpacer() }
                item {
                    PushTokenFailureRow(
                        notice = notice,
                        onDismiss = viewModel::dismissPushTokenWarning,
                    )
                }
            }

            item { SectionSpacer() }
            item { SectionTitle("Settings") }
            items(settingsGroup) { row ->
                AccountRow(row = row, onClick = { onRowSelected(row); close() })
            }

            item { SectionSpacer() }
            items(presentationGroup) { row ->
                AccountRow(row = row, onClick = { onRowSelected(row); close() })
            }

            item { SectionSpacer() }
            item { SectionTitle("App & Notifications") }
            items(notificationsGroup) { row ->
                AccountRow(row = row, onClick = { onRowSelected(row); close() })
            }

            item { SectionSpacer() }
            item { SectionTitle("Support & Information") }
            items(supportGroup) { row ->
                AccountRow(row = row, onClick = { onRowSelected(row); close() })
            }

            item { SectionSpacer() }
            item { SectionTitle("Advanced") }
            items(advancedGroup) { row ->
                AccountRow(row = row, onClick = { onRowSelected(row); close() })
            }

            item { SectionSpacer() }
            item {
                LogOutRow(
                    isLoggingOut = state.isLoggingOut,
                    onClick = {
                        viewModel.logout {
                            onDismiss()
                            onLoggedOut()
                        }
                    },
                )
            }
        }
    }
}

enum class AccountSheetRow(
    val title: String,
    val icon: ImageVector,
) {
    Account("Account", Icons.Outlined.Person),
    PrivacySecurity("Privacy & Security", Icons.Outlined.Shield),
    Devices("Devices", Icons.Outlined.Devices),
    Moderation("Moderation", Icons.Outlined.Policy),
    ContentMedia("Content & Media", Icons.Outlined.Tune),
    DataBackup("Data & Backup", Icons.Outlined.CloudSync),
    Appearance("Appearance", Icons.Outlined.Palette),
    Accessibility("Accessibility", Icons.Outlined.Accessibility),
    Notifications("Notifications", Icons.Outlined.Notifications),
    Help("Help", Icons.AutoMirrored.Outlined.HelpOutline),
    About("About", Icons.Outlined.Info),
    Advanced("Advanced", Icons.Outlined.Build),
    Diagnostics("Diagnostics", Icons.Outlined.Code),
}

private val settingsGroup = listOf(
    AccountSheetRow.Account,
    AccountSheetRow.PrivacySecurity,
    AccountSheetRow.Devices,
    AccountSheetRow.Moderation,
    AccountSheetRow.ContentMedia,
    AccountSheetRow.DataBackup,
)

private val presentationGroup = listOf(
    AccountSheetRow.Appearance,
    AccountSheetRow.Accessibility,
)

private val notificationsGroup = listOf(
    AccountSheetRow.Notifications,
)

private val supportGroup = listOf(
    AccountSheetRow.Help,
    AccountSheetRow.About,
)

private val advancedGroup = listOf(
    AccountSheetRow.Advanced,
    AccountSheetRow.Diagnostics,
)

@Composable
private fun PushTokenFailureRow(
    notice: MLSPushTokenTerminalFailureNotice,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Messaging notification delivery failed",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text = pushTokenFailureSummary(notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            Button(onClick = onDismiss) {
                Text("Dismiss")
            }
        }
    }
}

private fun pushTokenFailureSummary(notice: MLSPushTokenTerminalFailureNotice): String {
    val code = notice.responseCode?.let { "HTTP $it, " } ?: ""
    return "${code}${notice.reason}. Attempts: ${notice.attempts}."
}

@Composable
private fun AccountHeaderRow(
    displayName: String?,
    handle: String?,
    avatarUrl: String?,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(20.dp),
        tonalElevation = 2.dp,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AvatarImage(
                avatarUrl = avatarUrl,
                displayName = displayName,
                size = 48.dp,
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName ?: handle?.let { "@$it" } ?: "Catbird",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (!handle.isNullOrBlank()) {
                    Text(
                        text = "@$handle",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Icon(
                imageVector = Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AccountRow(row: AccountSheetRow, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = row.icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = row.title,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LogOutRow(isLoggingOut: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !isLoggingOut, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.Logout,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = "Sign Out",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        if (isLoggingOut) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp),
    )
}

@Composable
private fun SectionSpacer() {
    Column {
        Spacer(Modifier.height(12.dp))
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        )
        Spacer(Modifier.height(4.dp))
    }
}
