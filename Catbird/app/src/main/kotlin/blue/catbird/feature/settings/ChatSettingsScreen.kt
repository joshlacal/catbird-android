package blue.catbird.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.repository.AllowIncoming
import blue.catbird.theme.expressiveTopAppBarTitleStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatSettingsScreen(
    onBack: () -> Unit,
    onOpenLabyrinthSettings: (() -> Unit)? = null,
    viewModel: ChatSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Chat Settings", style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        if (uiState.isLoading) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = "Allow new messages from",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )

                Text(
                    text = "You can continue ongoing conversations regardless of which setting you choose.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                SettingsGroupCard(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    columnModifier = Modifier.selectableGroup(),
                ) {
                    RadioOptionRow(
                        title = "Everybody",
                        selected = uiState.allowIncoming == AllowIncoming.ALL,
                        onClick = { viewModel.setAllowIncoming(AllowIncoming.ALL) },
                    )
                    SettingsGroupDivider(startIndent = 0.dp, endIndent = 0.dp, verticalPadding = 0.dp)
                    RadioOptionRow(
                        title = "People I follow",
                        selected = uiState.allowIncoming == AllowIncoming.FOLLOWING,
                        onClick = { viewModel.setAllowIncoming(AllowIncoming.FOLLOWING) },
                    )
                    SettingsGroupDivider(startIndent = 0.dp, endIndent = 0.dp, verticalPadding = 0.dp)
                    RadioOptionRow(
                        title = "No one",
                        selected = uiState.allowIncoming == AllowIncoming.NONE,
                        onClick = { viewModel.setAllowIncoming(AllowIncoming.NONE) },
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "Notifications",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )

                SettingsGroupCard {
                    SettingsSwitchRow(
                        title = "New messages (push notifications)",
                        checked = uiState.notificationPrefs.newMessagesPush,
                        onCheckedChange = { checked ->
                            viewModel.updateNotificationPrefs(
                                uiState.notificationPrefs.copy(newMessagesPush = checked),
                            )
                        },
                    )
                    SettingsGroupDivider()
                    SettingsSwitchRow(
                        title = "New requests (push notifications)",
                        checked = uiState.notificationPrefs.requestsPush,
                        onCheckedChange = { checked ->
                            viewModel.updateNotificationPrefs(
                                uiState.notificationPrefs.copy(requestsPush = checked),
                            )
                        },
                    )
                }

                onOpenLabyrinthSettings?.let { openLabyrinth ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Encrypted Chat & Backup",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    SettingsGroupCard(
                        onClick = openLabyrinth,
                        contentPadding = PaddingValues(16.dp),
                    ) {
                        Text(
                            text = "Encrypted Chat & Backup",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Turn on encrypted chat, manage message backups, recovery codes, and linked devices.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RadioOptionRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .selectable(
                    selected = selected,
                    onClick = onClick,
                    role = Role.RadioButton,
                ).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}
