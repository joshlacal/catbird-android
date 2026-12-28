package blue.catbird.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.repository.AllowIncoming
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.insets.CatbirdWindowInsets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatSettingsScreen(
    onBack: () -> Unit,
    onOpenLabyrinthSettings: (() -> Unit)? = null,
    showBackButton: Boolean = true,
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
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
                title = { Text(stringResource(R.string.settings_detail_chat_settings), style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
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
                        .padding(padding)
                        .consumeWindowInsets(padding),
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
                        .consumeWindowInsets(padding)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_detail_bluesky_direct_messages),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )

                Text(
                    text =
                        stringResource(R.string.settings_detail_allow_new_bluesky_direct_messages_from),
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
                    text = stringResource(R.string.settings_detail_encrypted_chat),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )

                Text(
                    text =
                        if (uiState.hasEncryptedDeclaration) {
                            stringResource(R.string.settings_detail_allow_new_encrypted_chat_requests_and)
                        } else {
                            val recommendedLabel =
                                if (uiState.recommendedEncryptedDefault == AllowIncoming.NONE) {
                                    stringResource(R.string.settings_detail_no_one)
                                } else {
                                    stringResource(R.string.settings_detail_people_i_follow)
                                }
                            stringResource(R.string.settings_detail_encrypted_chat_is_not_set_up, recommendedLabel)
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                SettingsGroupCard(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    columnModifier = Modifier.selectableGroup(),
                ) {
                    val effectiveEncrypted = uiState.encryptedAllowIncoming
                    RadioOptionRow(
                        title = "Everybody",
                        selected = effectiveEncrypted == AllowIncoming.ALL,
                        enabled = uiState.hasEncryptedDeclaration,
                        onClick = { viewModel.setEncryptedAllowIncoming(AllowIncoming.ALL) },
                    )
                    SettingsGroupDivider(startIndent = 0.dp, endIndent = 0.dp, verticalPadding = 0.dp)
                    RadioOptionRow(
                        title = "People I follow",
                        selected = effectiveEncrypted == AllowIncoming.FOLLOWING,
                        enabled = uiState.hasEncryptedDeclaration,
                        onClick = { viewModel.setEncryptedAllowIncoming(AllowIncoming.FOLLOWING) },
                    )
                    SettingsGroupDivider(startIndent = 0.dp, endIndent = 0.dp, verticalPadding = 0.dp)
                    RadioOptionRow(
                        title = "No one",
                        selected = effectiveEncrypted == AllowIncoming.NONE,
                        enabled = uiState.hasEncryptedDeclaration,
                        onClick = { viewModel.setEncryptedAllowIncoming(AllowIncoming.NONE) },
                    )
                }

                uiState.encryptedError?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = stringResource(R.string.settings_row_notifications),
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
                        text = stringResource(R.string.settings_detail_encrypted_chat_backup),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    SettingsGroupCard(
                        onClick = openLabyrinth,
                        contentPadding = PaddingValues(16.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_detail_encrypted_chat_backup),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = stringResource(R.string.settings_detail_turn_on_encrypted_chat_manage_message),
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
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .selectable(
                    selected = selected,
                    enabled = enabled,
                    onClick = onClick,
                    role = Role.RadioButton,
                ).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            enabled = enabled,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color =
                if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}
