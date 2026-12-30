package blue.catbird.feature.settings

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.repository.NotificationPref
import blue.catbird.data.repository.PrefCategory
import blue.catbird.data.repository.PrefInclude
import blue.catbird.domain.error.UiError
import blue.catbird.theme.expressiveSectionHeaderStyle
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import blue.catbird.ui.components.CatbirdErrorState
import blue.catbird.ui.components.CatbirdInlineErrorBanner
import blue.catbird.ui.components.CatbirdPullToRefreshBox
import blue.catbird.ui.components.CatbirdSurfaceCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationSettingsScreen(
    onBack: () -> Unit,
    onNavigateToActivitySettings: (() -> Unit)? = null,
    showBackButton: Boolean = true,
    viewModel: NotificationSettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val loadError by viewModel.loadError.collectAsStateWithLifecycle()
    val notifyDirectMessages by viewModel.notifyDirectMessages.collectAsStateWithLifecycle()
    val errorMessage by viewModel.error.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(errorMessage) {
        errorMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearError()
        }
    }

    var selectedCategoryForEdit by remember { mutableStateOf<PrefCategory?>(null) }
    var hasSystemPermission by remember {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission(),
        ) { isGranted ->
            hasSystemPermission = isGranted || NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

    SettingsScreenScaffold(
        title = stringResource(R.string.settings_detail_notification_settings),
        onBack = onBack,
        showBackButton = showBackButton,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        CatbirdPullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = viewModel::refresh,
            isInitialLoading = preferences == null && isLoading,
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
            ) {
                // Permission warning banner if disabled
                if (!hasSystemPermission) {
                    item {
                        CatbirdSurfaceCard(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    val intent =
                                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                        }
                                    context.startActivity(intent)
                                }
                            },
                            modifier = Modifier.padding(16.dp),
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.NotificationsOff,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(28.dp),
                                )
                                Spacer(modifier = Modifier.width(16.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.settings_detail_enable_push_notifications),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                    Text(
                                        text = stringResource(R.string.settings_detail_notifications_are_disabled_in_android_system),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    Text(
                        text = stringResource(R.string.inbox_activity),
                        style = expressiveSectionHeaderStyle(),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
                    )
                }

                val categoryList =
                    listOf(
                        PrefCategory.LIKE to ("Likes" to Icons.Filled.Favorite),
                        PrefCategory.REPOST to ("Reposts" to Icons.Filled.Repeat),
                        PrefCategory.FOLLOW to ("New followers" to Icons.Filled.PersonAdd),
                        PrefCategory.MENTION to ("Mentions" to Icons.Filled.AlternateEmail),
                        PrefCategory.REPLY to ("Replies" to Icons.AutoMirrored.Filled.Chat),
                        PrefCategory.QUOTE to ("Quotes" to Icons.Filled.FormatQuote),
                        PrefCategory.LIKE_VIA_REPOST to ("Likes of your reposts" to Icons.Filled.Favorite),
                        PrefCategory.REPOST_VIA_REPOST to ("Reposts of your reposts" to Icons.Filled.Repeat),
                        PrefCategory.SUBSCRIBED_POST to ("Activity from others" to Icons.Filled.NotificationsActive),
                        PrefCategory.STARTER_PACK_JOINED to ("Starter pack signups" to Icons.Filled.GroupAdd),
                        PrefCategory.VERIFIED to ("Account verified" to Icons.Filled.Verified),
                        PrefCategory.UNVERIFIED to ("Verification removed" to Icons.Filled.RemoveCircleOutline),
                    )

                activityPreferencesSection(
                    preferences = preferences,
                    isLoading = isLoading,
                    loadError = loadError,
                    categoryList = categoryList,
                    onRetry = viewModel::retry,
                    onRefresh = viewModel::refresh,
                    onDismissLoadError = viewModel::dismissLoadError,
                    onSelectCategory = { selectedCategoryForEdit = it },
                )

                if (onNavigateToActivitySettings != null) {
                    item {
                        ListItem(
                            headlineContent = { Text(stringResource(R.string.settings_detail_activity_subscription_list)) },
                            supportingContent = {
                                Text(
                                    stringResource(R.string.settings_detail_manage_accounts_you_receive_post_notifications),
                                )
                            },
                            leadingContent = {
                                Icon(imageVector = Icons.Filled.Notifications, contentDescription = null)
                            },
                            trailingContent = {
                                Icon(imageVector = Icons.Filled.ChevronRight, contentDescription = null)
                            },
                            modifier =
                                Modifier.clickable {
                                    onNavigateToActivitySettings()
                                },
                        )
                    }
                }

                item {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    Text(
                        text = stringResource(R.string.settings_detail_messages),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
                    )
                }

                item {
                    ListItem(
                        modifier =
                            Modifier.toggleable(
                                value = notifyDirectMessages,
                                role = Role.Switch,
                                onValueChange = viewModel::setNotifyDirectMessages,
                            ),
                        headlineContent = { Text(stringResource(R.string.settings_detail_direct_messages)) },
                        supportingContent = { Text(stringResource(R.string.settings_detail_notifications_for_incoming_direct_messages)) },
                        leadingContent = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = null,
                            )
                        },
                        trailingContent = {
                            Switch(
                                checked = notifyDirectMessages,
                                onCheckedChange = null,
                            )
                        },
                    )
                }
            }
        }
    }

    selectedCategoryForEdit?.let { category ->
        val currentPref = preferences?.get(category) ?: NotificationPref(push = true, list = true)
        val title = categoryListTitle(category)

        PrefEditBottomSheet(
            title = title,
            category = category,
            pref = currentPref,
            onDismiss = { selectedCategoryForEdit = null },
            onSave = { updated ->
                viewModel.updatePref(category, updated)
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PrefEditBottomSheet(
    title: String,
    category: PrefCategory,
    pref: NotificationPref,
    onDismiss: () -> Unit,
    onSave: (NotificationPref) -> Unit,
) {
    var pushEnabled by remember(pref) { mutableStateOf(pref.push) }
    var listEnabled by remember(pref) { mutableStateOf(pref.list) }
    var include by remember(pref) { mutableStateOf(pref.include ?: PrefInclude.ALL) }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 16.dp),
            )

            // Push notifications toggle
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = pushEnabled,
                            role = Role.Switch,
                            onValueChange = {
                                pushEnabled = it
                                onSave(NotificationPref(push = pushEnabled, list = listEnabled, include = include))
                            },
                        ).heightIn(min = 48.dp)
                        .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = stringResource(R.string.settings_detail_push_notifications), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = stringResource(R.string.settings_detail_receive_notifications_on_this_device),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = pushEnabled,
                    onCheckedChange = null,
                )
            }

            // In-app notifications toggle
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = listEnabled,
                            role = Role.Switch,
                            onValueChange = {
                                listEnabled = it
                                onSave(NotificationPref(push = pushEnabled, list = listEnabled, include = include))
                            },
                        ).heightIn(min = 48.dp)
                        .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = stringResource(R.string.settings_detail_in_app_notifications), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = stringResource(R.string.settings_detail_show_in_your_notifications_feed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = listEnabled,
                    onCheckedChange = null,
                )
            }

            if (category.hasInclude) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                val isFilterEnabled = pushEnabled || listEnabled

                Text(
                    text = stringResource(R.string.settings_detail_from),
                    style = MaterialTheme.typography.labelLarge,
                    color =
                        if (isFilterEnabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(
                                alpha = 0.38f,
                            )
                        },
                    modifier = Modifier.padding(bottom = 8.dp),
                )

                Column(modifier = Modifier.selectableGroup()) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = include == PrefInclude.ALL,
                                    enabled = isFilterEnabled,
                                    role = Role.RadioButton,
                                    onClick = {
                                        include = PrefInclude.ALL
                                        onSave(NotificationPref(push = pushEnabled, list = listEnabled, include = PrefInclude.ALL))
                                    },
                                ).heightIn(min = 48.dp)
                                .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = include == PrefInclude.ALL,
                            onClick = null,
                            enabled = isFilterEnabled,
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.settings_detail_everyone),
                            style = MaterialTheme.typography.bodyLarge,
                            color =
                                if (isFilterEnabled) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurface.copy(
                                        alpha = 0.38f,
                                    )
                                },
                        )
                    }

                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = include == PrefInclude.FOLLOWS,
                                    enabled = isFilterEnabled,
                                    role = Role.RadioButton,
                                    onClick = {
                                        include = PrefInclude.FOLLOWS
                                        onSave(NotificationPref(push = pushEnabled, list = listEnabled, include = PrefInclude.FOLLOWS))
                                    },
                                ).heightIn(min = 48.dp)
                                .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = include == PrefInclude.FOLLOWS,
                            onClick = null,
                            enabled = isFilterEnabled,
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.settings_detail_people_i_follow),
                            style = MaterialTheme.typography.bodyLarge,
                            color =
                                if (isFilterEnabled) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurface.copy(
                                        alpha = 0.38f,
                                    )
                                },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            FilledTonalButton(
                onClick = onDismiss,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
            ) {
                Text(text = stringResource(R.string.common_done))
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

private fun LazyListScope.activityPreferencesSection(
    preferences: Map<PrefCategory, NotificationPref>?,
    isLoading: Boolean,
    loadError: UiError?,
    categoryList: List<Pair<PrefCategory, Pair<String, androidx.compose.ui.graphics.vector.ImageVector>>>,
    onRetry: () -> Unit,
    onRefresh: () -> Unit,
    onDismissLoadError: () -> Unit,
    onSelectCategory: (PrefCategory) -> Unit,
) {
    when {
        preferences == null && isLoading -> {
            item(key = "notification-prefs-loading") {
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
        }
        preferences == null && loadError != null -> {
            item(key = "notification-prefs-error") {
                CatbirdErrorState(
                    error = loadError,
                    onRetry = onRetry,
                )
            }
        }
        preferences != null -> {
            if (loadError != null) {
                item(key = "notification-prefs-refresh-error") {
                    CatbirdInlineErrorBanner(
                        error = loadError,
                        onRetry = onRefresh,
                        onDismiss = onDismissLoadError,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
            items(categoryList.size, key = { categoryList[it].first.name }) { index ->
                val (category, meta) = categoryList[index]
                val (title, icon) = meta
                val subtitle = buildSubtitle(preferences[category], category.hasInclude)

                ListItem(
                    headlineContent = { Text(title) },
                    supportingContent = { Text(subtitle) },
                    leadingContent = {
                        Icon(imageVector = icon, contentDescription = null)
                    },
                    trailingContent = {
                        Icon(imageVector = Icons.Filled.ChevronRight, contentDescription = "Edit")
                    },
                    modifier =
                        Modifier.clickable {
                            onSelectCategory(category)
                        },
                )
            }
        }
    }
}

private fun buildSubtitle(
    pref: NotificationPref?,
    hasInclude: Boolean,
): String {
    if (pref == null) return "Loading..."
    val channels = mutableListOf<String>()
    if (pref.push) channels.add("Push")
    if (pref.list) channels.add("In-app")

    if (channels.isEmpty()) return "Off"

    val channelStr = channels.joinToString(", ")
    return if (hasInclude && pref.include != null) {
        val who = if (pref.include == PrefInclude.FOLLOWS) "People I follow" else "Everyone"
        "$channelStr · $who"
    } else {
        channelStr
    }
}

private fun categoryListTitle(category: PrefCategory): String =
    when (category) {
        PrefCategory.LIKE -> "Likes"
        PrefCategory.REPOST -> "Reposts"
        PrefCategory.FOLLOW -> "New followers"
        PrefCategory.MENTION -> "Mentions"
        PrefCategory.REPLY -> "Replies"
        PrefCategory.QUOTE -> "Quotes"
        PrefCategory.LIKE_VIA_REPOST -> "Likes of your reposts"
        PrefCategory.REPOST_VIA_REPOST -> "Reposts of your reposts"
        PrefCategory.SUBSCRIBED_POST -> "Activity from others"
        PrefCategory.STARTER_PACK_JOINED -> "Starter pack signups"
        PrefCategory.VERIFIED -> "Account verified"
        PrefCategory.UNVERIFIED -> "Verification removed"
    }
