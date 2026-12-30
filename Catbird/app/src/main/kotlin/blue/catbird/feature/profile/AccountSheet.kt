package blue.catbird.feature.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Policy
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.settings.MLSPushTokenTerminalFailureNotice
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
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

    val close =
        remember(sheetState, onDismiss) {
            {
                scope.launch {
                    sheetState.hide()
                    onDismiss()
                }
                Unit
            }
        }

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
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
                item {
                    PushTokenFailureRow(
                        notice = notice,
                        onDismiss = viewModel::dismissPushTokenWarning,
                    )
                }
            }

            item {
                AccountSectionGroup(
                    title = "Settings",
                    rows = settingsGroup,
                    onRowClick = { row ->
                        onRowSelected(row)
                        close()
                    },
                )
            }

            item {
                AccountSectionGroup(
                    title = "Personalization & Alerts",
                    rows = presentationGroup + notificationsGroup,
                    onRowClick = { row ->
                        onRowSelected(row)
                        close()
                    },
                )
            }

            item {
                AccountSectionGroup(
                    title = "Support & Information",
                    rows = supportGroup,
                    onRowClick = { row ->
                        onRowSelected(row)
                        close()
                    },
                )
            }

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
    Settings("Settings", Icons.Outlined.Settings),
    Account("Account", Icons.Outlined.Person),
    PrivacySecurity("Privacy & Security", Icons.Outlined.Shield),
    Devices("Devices", Icons.Outlined.Devices),
    Moderation("Moderation", Icons.Outlined.Policy),
    ContentMedia("Content & Media", Icons.Outlined.Tune),
    Appearance("Appearance", Icons.Outlined.Palette),
    Notifications("Notifications", Icons.Outlined.Notifications),
    Help("Help & About", Icons.AutoMirrored.Outlined.HelpOutline),
    About("About", Icons.Outlined.Info),
    Lists("Lists", Icons.AutoMirrored.Outlined.List),
    Bookmarks("Bookmarks", Icons.Outlined.BookmarkBorder),
}

private val settingsGroup =
    listOf(
        AccountSheetRow.Settings,
        AccountSheetRow.Account,
        AccountSheetRow.PrivacySecurity,
        AccountSheetRow.Devices,
        AccountSheetRow.Moderation,
        AccountSheetRow.ContentMedia,
        AccountSheetRow.Lists,
        AccountSheetRow.Bookmarks,
    )

private val presentationGroup =
    listOf(
        AccountSheetRow.Appearance,
    )

private val notificationsGroup =
    listOf(
        AccountSheetRow.Notifications,
    )

private val supportGroup =
    listOf(
        AccountSheetRow.Help,
    )

@Composable
private fun AccountSectionGroup(
    title: String,
    rows: List<AccountSheetRow>,
    onRowClick: (AccountSheetRow) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionTitle(title)
        Surface(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column {
                rows.forEachIndexed { index, row ->
                    AccountRow(row = row, onClick = { onRowClick(row) })
                    if (index < rows.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 68.dp, end = 16.dp),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PushTokenFailureRow(
    notice: MLSPushTokenTerminalFailureNotice,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(
            modifier =
                Modifier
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
                    text = stringResource(R.string.profile_messaging_notification_delivery_failed),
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
            Button(
                onClick = onDismiss,
                shape = androidx.compose.foundation.shape.CircleShape,
            ) {
                Text(stringResource(R.string.entry_dismiss_notice))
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
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier =
                Modifier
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
                    text = displayName ?: handle?.let { "@$it" } ?: stringResource(R.string.profile_catbird),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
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
private fun AccountRow(
    row: AccountSheetRow,
    onClick: () -> Unit,
) {
    val (badgeBg, badgeTint) =
        when (row) {
            AccountSheetRow.Appearance,
            AccountSheetRow.Notifications,
            -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
            AccountSheetRow.PrivacySecurity,
            AccountSheetRow.Moderation,
            AccountSheetRow.Devices,
            -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
            else -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = badgeBg,
            modifier = Modifier.size(36.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = row.icon,
                    contentDescription = null,
                    tint = badgeTint,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Text(
            text = row.title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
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
private fun LogOutRow(
    isLoggingOut: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isLoggingOut, onClick = onClick)
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Logout,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Text(
                text = stringResource(R.string.profile_sign_out),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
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
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, end = 20.dp, top = 4.dp, bottom = 6.dp),
    )
}
