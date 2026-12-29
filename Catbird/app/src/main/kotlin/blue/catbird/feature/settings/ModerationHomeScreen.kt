package blue.catbird.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.services.moderation.LabelerView
import blue.catbird.theme.LocalCatbirdMaterials
import blue.catbird.theme.expressiveSectionHeaderStyle
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.components.CatbirdSurfaceCard
import blue.catbird.ui.insets.CatbirdWindowInsets
import coil3.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModerationHomeScreen(
    onNavigateBack: () -> Unit,
    onNavigateToModerationInbox: () -> Unit,
    onNavigateToInteractionSettings: () -> Unit = {},
    onNavigateToModLists: () -> Unit = {},
    onNavigateToMutedAccounts: () -> Unit = {},
    onNavigateToBlockedAccounts: () -> Unit = {},
    onNavigateToVerificationSettings: () -> Unit = {},
    onNavigateToLabeler: (String) -> Unit = {},
    showBackButton: Boolean = true,
    moderationInboxTitle: @Composable () -> String = { stringResource(R.string.inbox_title) },
    viewModel: ModerationHomeViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showMutedWordsSheet by remember { mutableStateOf(false) }

    RefreshModerationCountsOnResume(onResume = viewModel::refreshAsyncCounts)

    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            TopAppBar(
                windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
                title = { Text(stringResource(R.string.settings_row_moderation), style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onNavigateBack) {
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
            return@Scaffold
        }

        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ── Section 1: Moderation Tools ──────────────────────────
            item {
                ModerationToolsSection(
                    uiState = uiState,
                    moderationInboxTitle = moderationInboxTitle(),
                    onNavigateToModerationInbox = onNavigateToModerationInbox,
                    onNavigateToInteractionSettings = onNavigateToInteractionSettings,
                    onOpenMutedWords = { showMutedWordsSheet = true },
                    onNavigateToModLists = onNavigateToModLists,
                    onNavigateToMutedAccounts = onNavigateToMutedAccounts,
                    onNavigateToBlockedAccounts = onNavigateToBlockedAccounts,
                    onNavigateToVerificationSettings = onNavigateToVerificationSettings,
                )
            }

            // ── Section 2: Content Filters ───────────────────────────
            item {
                Text(
                    text = stringResource(R.string.settings_detail_content_filters),
                    style = expressiveSectionHeaderStyle(),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
                )
                SettingsGroupCard {
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_detail_enable_adult_content),
                        description = stringResource(R.string.settings_detail_allow_mature_or_sensitive_content_to),
                        checked = uiState.adultContentEnabled,
                        onCheckedChange = { viewModel.setAdultContentEnabled(it) },
                        headlineContent = {
                            Text(
                                text = stringResource(R.string.settings_detail_enable_adult_content),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        },
                    )

                    if (uiState.adultContentEnabled) {
                        SettingsGroupDivider(verticalPadding = 0.dp)
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            for (item in uiState.globalLabelPrefs) {
                                GlobalLabelPreferenceRow(
                                    item = item,
                                    onSelectPref = { pref -> viewModel.setGlobalLabelPref(item.identifier, pref) },
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                        }
                    }
                }
            }

            // ── Section 3: Advanced (Labelers) ───────────────────────
            item {
                Text(
                    text = stringResource(R.string.settings_detail_advanced),
                    style = expressiveSectionHeaderStyle(),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                )
            }

            if (uiState.unavailableLabelerDids.isNotEmpty()) {
                item {
                    val material = LocalCatbirdMaterials.current.glassSubtle
                    CatbirdSurfaceCard(
                        shape = RoundedCornerShape(20.dp),
                        containerColor =
                            if (material.isOpaqueFallback) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)
                            },
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ) {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.settings_detail_unavailable_labelers),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                Text(
                                    text =
                                        stringResource(
                                            R.string.settings_detail_labeler_s_you_subscribe_to_are,
                                            uiState.unavailableLabelerDids.size,
                                        ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                            Button(
                                onClick = { viewModel.removeUnavailableLabelers() },
                                enabled = !uiState.isRemovingUnavailable,
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            ) {
                                Text(stringResource(R.string.common_remove))
                            }
                        }
                    }
                }
            }

            items(uiState.labelers, key = { it.did }) { labeler ->
                LabelerItemCard(
                    labeler = labeler,
                    onClick = { onNavigateToLabeler(labeler.did) },
                )
            }

            item {
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    if (showMutedWordsSheet) {
        MutedWordsScreen(
            onDismiss = { showMutedWordsSheet = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlobalLabelPreferenceRow(
    item: GlobalLabelPrefItem,
    onSelectPref: (LabelPreference) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            text = item.name,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = item.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 6.dp),
        )

        val options =
            listOf(
                LabelPreference.IGNORE to "Show",
                LabelPreference.WARN to "Warn",
                LabelPreference.HIDE to "Hide",
            )
        val selectedIndex = options.indexOfFirst { it.first == item.pref }.coerceAtLeast(0)

        SingleChoiceSegmentedButtonRow(
            modifier = Modifier.fillMaxWidth(),
        ) {
            options.forEachIndexed { index, (pref, label) ->
                SegmentedButton(
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                    onClick = { onSelectPref(pref) },
                    selected = index == selectedIndex,
                ) {
                    Text(label)
                }
            }
        }
    }
}

@Composable
private fun LabelerItemCard(
    labeler: LabelerView,
    onClick: () -> Unit,
) {
    CatbirdSurfaceCard(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        material = LocalCatbirdMaterials.current.glassSubtle,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (labeler.avatarUrl != null) {
                AsyncImage(
                    model = labeler.avatarUrl,
                    contentDescription = null,
                    modifier =
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape),
                )
            } else {
                Box(
                    modifier =
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Label,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = labeler.displayName ?: "@${labeler.handle}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "@${labeler.handle}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (labeler.isRegionallyMandated) {
                    Text(
                        text = stringResource(R.string.settings_detail_required_in_your_region),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (!labeler.description.isNullOrBlank()) {
                    Text(
                        text = labeler.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }

            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ModerationToolsSection(
    uiState: ModerationHomeUiState,
    moderationInboxTitle: String,
    onNavigateToModerationInbox: () -> Unit,
    onNavigateToInteractionSettings: () -> Unit,
    onOpenMutedWords: () -> Unit,
    onNavigateToModLists: () -> Unit,
    onNavigateToMutedAccounts: () -> Unit,
    onNavigateToBlockedAccounts: () -> Unit,
    onNavigateToVerificationSettings: () -> Unit,
) {
    Text(
        text = stringResource(R.string.settings_detail_moderation_tools),
        style = expressiveSectionHeaderStyle(),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
    )
    SettingsGroupCard {
        val inboxValue = uiState.moderationInboxUnreadCount?.let { "$it unread" }
        val mutedWordsValue = "${uiState.activeMutedWordsCount} active"
        val modListsValue =
            uiState.subscribedModListsCount?.let { count ->
                if (count == 1) "1 list" else "$count lists"
            }
        val mutedAccountsValue =
            uiState.mutedAccountsCount?.let { count ->
                if (uiState.mutedAccountsHasMore) "$count+ muted" else "$count muted"
            }
        val blockedAccountsValue =
            uiState.blockedAccountsCount?.let { count ->
                if (uiState.blockedAccountsHasMore) "$count+ blocked" else "$count blocked"
            }
        val verificationValue =
            if (uiState.verificationBadgesHidden) "Badges hidden" else "Badges shown"

        SettingsNavigationRow(
            leadingIcon = Icons.Default.Inbox,
            title = moderationInboxTitle,
            value = inboxValue,
            onClick = onNavigateToModerationInbox,
        )
        SettingsGroupDivider(startIndent = 52.dp, endIndent = 0.dp, verticalPadding = 0.dp)
        SettingsNavigationRow(
            leadingIcon = Icons.Default.ChatBubbleOutline,
            title = "Interaction settings",
            value = uiState.interactionDefaultsSummary,
            onClick = onNavigateToInteractionSettings,
        )
        SettingsGroupDivider(startIndent = 52.dp, endIndent = 0.dp, verticalPadding = 0.dp)
        SettingsNavigationRow(
            leadingIcon = Icons.Default.VisibilityOff,
            title = "Muted words & tags",
            value = mutedWordsValue,
            onClick = onOpenMutedWords,
        )
        SettingsGroupDivider(startIndent = 52.dp, endIndent = 0.dp, verticalPadding = 0.dp)
        SettingsNavigationRow(
            leadingIcon = Icons.AutoMirrored.Filled.FormatListBulleted,
            title = "Moderation lists",
            value = modListsValue,
            onClick = onNavigateToModLists,
        )
        SettingsGroupDivider(startIndent = 52.dp, endIndent = 0.dp, verticalPadding = 0.dp)
        SettingsNavigationRow(
            leadingIcon = Icons.AutoMirrored.Filled.VolumeOff,
            title = "Muted accounts",
            value = mutedAccountsValue,
            onClick = onNavigateToMutedAccounts,
        )
        SettingsGroupDivider(startIndent = 52.dp, endIndent = 0.dp, verticalPadding = 0.dp)
        SettingsNavigationRow(
            leadingIcon = Icons.Default.Block,
            title = "Blocked accounts",
            value = blockedAccountsValue,
            onClick = onNavigateToBlockedAccounts,
        )
        SettingsGroupDivider(startIndent = 52.dp, endIndent = 0.dp, verticalPadding = 0.dp)
        SettingsNavigationRow(
            leadingIcon = Icons.Default.VerifiedUser,
            title = "Verification settings",
            value = verificationValue,
            onClick = onNavigateToVerificationSettings,
        )
    }
}

@Composable
private fun RefreshModerationCountsOnResume(onResume: () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnResume by rememberUpdatedState(onResume)
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    currentOnResume()
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}
