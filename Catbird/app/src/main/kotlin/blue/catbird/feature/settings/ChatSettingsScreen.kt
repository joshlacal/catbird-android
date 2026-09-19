package blue.catbird.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.repository.AllowIncoming

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatSettingsScreen(
    onBack: () -> Unit,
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
                title = { Text("Chat Settings") },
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
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("Encrypted message requests", style = MaterialTheme.typography.titleMedium)
                Text(when (uiState.encryptedRequestDelivery) {
                    true -> "Enabled on this device"
                    false -> "Disabled on this device"
                    null -> "Preference not yet confirmed"
                })
                Text("Allow people to send an encrypted first message before you accept their conversation.",
                    style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { viewModel.setEncryptedRequestDelivery(true) },
                        enabled = !uiState.isSavingEncryptedRequests) { Text("Enable") }
                    OutlinedButton(onClick = { viewModel.setEncryptedRequestDelivery(false) },
                        enabled = !uiState.isSavingEncryptedRequests) { Text("Disable") }
                }
                uiState.encryptedRequestError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                HorizontalDivider()
                Text(
                    text = "Allow new messages from",
                    style = MaterialTheme.typography.titleMedium,
                )

                Text(
                    text = "You can continue ongoing conversations regardless of which setting you choose.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Column(modifier = Modifier.selectableGroup()) {
                    RadioOptionRow(
                        title = "Everybody",
                        selected = uiState.allowIncoming == AllowIncoming.ALL,
                        onClick = { viewModel.setAllowIncoming(AllowIncoming.ALL) },
                    )
                    RadioOptionRow(
                        title = "People I follow",
                        selected = uiState.allowIncoming == AllowIncoming.FOLLOWING,
                        onClick = { viewModel.setAllowIncoming(AllowIncoming.FOLLOWING) },
                    )
                    RadioOptionRow(
                        title = "No one",
                        selected = uiState.allowIncoming == AllowIncoming.NONE,
                        onClick = { viewModel.setAllowIncoming(AllowIncoming.NONE) },
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                Text(
                    text = "Notifications",
                    style = MaterialTheme.typography.titleMedium,
                )

                ToggleSettingRow(
                    title = "New messages (push notifications)",
                    checked = uiState.notificationPrefs.newMessagesPush,
                    onCheckedChange = { checked ->
                        viewModel.updateNotificationPrefs(
                            uiState.notificationPrefs.copy(newMessagesPush = checked)
                        )
                    },
                )

                ToggleSettingRow(
                    title = "New requests (push notifications)",
                    checked = uiState.notificationPrefs.requestsPush,
                    onCheckedChange = { checked ->
                        viewModel.updateNotificationPrefs(
                            uiState.notificationPrefs.copy(requestsPush = checked)
                        )
                    },
                )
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
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.RadioButton,
            )
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}

@Composable
private fun ToggleSettingRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}
