package blue.catbird.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.repository.AllowSubscriptions
import blue.catbird.data.repository.NotificationPref
import blue.catbird.domain.model.ProfileSummary
import blue.catbird.feature.profile.SubscribeActivitySheet
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdTopAppBar
import blue.catbird.ui.insets.CatbirdWindowInsets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityNotificationSettingsScreen(
    onBack: () -> Unit,
    onProfileClick: (String) -> Unit = {},
    showBackButton: Boolean = true,
    viewModel: ActivityNotificationSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var editingProfile by remember { mutableStateOf<ProfileSummary?>(null) }

    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            CatbirdTopAppBar(
                title = stringResource(R.string.settings_detail_activity_notifications),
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
    ) { padding ->
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
        ) {
            // Header explainer card
            item {
                Card(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    colors =
                        CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        ),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.NotificationsActive,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp),
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Text(
                            text = stringResource(R.string.settings_detail_get_notified_about_new_posts_and),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            // Subscribed post preference controls
            item {
                val pref = uiState.subscribedPostPref ?: NotificationPref(push = true, list = true)
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_detail_notification_channels),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    SettingsGroupCard {
                        SettingsSwitchRow(
                            title = stringResource(R.string.settings_detail_push_notifications),
                            description = stringResource(R.string.settings_detail_receive_push_alerts_on_this_device),
                            checked = pref.push,
                            onCheckedChange = { checked ->
                                viewModel.updateSubscribedPostPref(pref.copy(push = checked))
                            },
                        )
                        SettingsGroupDivider()
                        SettingsSwitchRow(
                            title = stringResource(R.string.settings_detail_in_app_notifications),
                            description = stringResource(R.string.settings_detail_show_in_your_notifications_feed),
                            checked = pref.list,
                            onCheckedChange = { checked ->
                                viewModel.updateSubscribedPostPref(pref.copy(list = checked))
                            },
                        )
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
            }

            // Subscribed Accounts header
            item {
                Text(
                    text = stringResource(R.string.settings_detail_subscribed_accounts),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            if (uiState.isLoading) {
                item {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            } else if (uiState.subscriptions.isEmpty()) {
                item {
                    Card(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                        colors =
                            CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text =
                                    stringResource(R.string.settings_detail_you_haven_t_subscribed_to_any),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                items(uiState.subscriptions, key = { it.did }) { profile ->
                    val sub = profile.activitySubscription
                    val subText =
                        when {
                            sub?.post == true && sub.reply -> "Posts, Replies"
                            sub?.post == true -> "Posts"
                            sub?.reply == true -> "Replies"
                            else -> "Subscribed"
                        }

                    ListItem(
                        headlineContent = { Text(profile.displayName ?: profile.handle) },
                        supportingContent = {
                            Text("@${profile.handle} · $subText")
                        },
                        leadingContent = {
                            AvatarImage(
                                avatarUrl = profile.avatarUrl,
                                contentDescription = null,
                                size = 40.dp,
                                modifier = Modifier.clip(CircleShape),
                            )
                        },
                        trailingContent = {
                            OutlinedButton(onClick = { editingProfile = profile }) {
                                Text(stringResource(R.string.common_edit))
                            }
                        },
                        modifier = Modifier.clickable { onProfileClick(profile.did) },
                    )
                }

                if (uiState.isLoadingMore) {
                    item {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        }
                    }
                }
            }

            // Declaration (who can subscribe to you) section
            item {
                HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp))
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_detail_who_can_subscribe_to_your_activity),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(R.string.settings_detail_controls_who_is_allowed_to_receive),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                    )

                    Column(modifier = Modifier.selectableGroup()) {
                        val options =
                            listOf(
                                AllowSubscriptions.FOLLOWERS to "Followers",
                                AllowSubscriptions.MUTUALS to "Mutuals only",
                                AllowSubscriptions.NONE to "No one",
                            )
                        options.forEach { (option, label) ->
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .selectable(
                                            selected = uiState.declaration == option,
                                            role = Role.RadioButton,
                                            onClick = { viewModel.updateDeclaration(option) },
                                        ).padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = uiState.declaration == option,
                                    onClick = null,
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }

    editingProfile?.let { profile ->
        SubscribeActivitySheet(
            handle = profile.handle,
            currentSubscription = profile.activitySubscription,
            onDismiss = { editingProfile = null },
            onSave = { sub ->
                viewModel.updateSubscription(profile.did, sub)
                editingProfile = null
            },
        )
    }
}
