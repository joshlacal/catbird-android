package blue.catbird.feature.thread

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.repository.ThreadgateAllowSetting
import blue.catbird.ui.adaptive.AdaptiveDimensions
import blue.catbird.ui.adaptive.adaptiveSheetWidth

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostInteractionSettingsSheet(
    postUri: String,
    onDismiss: () -> Unit,
    viewModel: PostInteractionSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    LaunchedEffect(postUri) {
        viewModel.load(postUri)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = AdaptiveDimensions.MaxSheetWidth,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier =
                Modifier
                    .adaptiveSheetWidth()
                    .padding(horizontal = 20.dp)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding(),
        ) {
            Text(
                text = stringResource(R.string.thread_mod_interaction_settings),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 16.dp),
            )

            if (uiState.isLoading) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator()
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = stringResource(R.string.thread_mod_who_can_reply),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )

                        val allow = uiState.allowSettings
                        val isEverybody = allow.any { it is ThreadgateAllowSetting.Everybody }
                        val isNobody = allow.any { it is ThreadgateAllowSetting.Nobody }

                        Column(modifier = Modifier.selectableGroup()) {
                            // Everybody
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .selectable(
                                            selected = isEverybody,
                                            role = Role.RadioButton,
                                            onClick = { viewModel.setAllow(ThreadgateAllowSetting.Everybody, true) },
                                        ).padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = isEverybody,
                                    onClick = null,
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(stringResource(R.string.thread_mod_everybody), style = MaterialTheme.typography.bodyLarge)
                            }

                            // Nobody
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .selectable(
                                            selected = isNobody,
                                            role = Role.RadioButton,
                                            onClick = { viewModel.setAllow(ThreadgateAllowSetting.Nobody, true) },
                                        ).padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = isNobody,
                                    onClick = null,
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(stringResource(R.string.thread_mod_nobody), style = MaterialTheme.typography.bodyLarge)
                            }
                        }

                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            modifier = Modifier.padding(vertical = 8.dp),
                        )

                        // Custom rules
                        Text(
                            stringResource(R.string.thread_mod_or_combine_specific_rules),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )

                        // Mentioned
                        val hasMention = allow.any { it is ThreadgateAllowSetting.Mentioned }
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .toggleable(
                                        value = hasMention,
                                        role = Role.Checkbox,
                                        onValueChange = { viewModel.setAllow(ThreadgateAllowSetting.Mentioned, it) },
                                    ).padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = hasMention,
                                onCheckedChange = null,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(stringResource(R.string.thread_mod_mentioned_users), style = MaterialTheme.typography.bodyMedium)
                        }

                        // Following
                        val hasFollowing = allow.any { it is ThreadgateAllowSetting.Following }
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .toggleable(
                                        value = hasFollowing,
                                        role = Role.Checkbox,
                                        onValueChange = { viewModel.setAllow(ThreadgateAllowSetting.Following, it) },
                                    ).padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = hasFollowing,
                                onCheckedChange = null,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(stringResource(R.string.thread_mod_users_you_follow), style = MaterialTheme.typography.bodyMedium)
                        }

                        // Followers
                        val hasFollowers = allow.any { it is ThreadgateAllowSetting.Followers }
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .toggleable(
                                        value = hasFollowers,
                                        role = Role.Checkbox,
                                        onValueChange = { viewModel.setAllow(ThreadgateAllowSetting.Followers, it) },
                                    ).padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = hasFollowers,
                                onCheckedChange = null,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(stringResource(R.string.thread_mod_your_followers), style = MaterialTheme.typography.bodyMedium)
                        }

                        // User lists
                        uiState.myLists.forEach { listRef ->
                            val setting = ThreadgateAllowSetting.List(listRef.uri)
                            val hasList = allow.contains(setting)
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .toggleable(
                                            value = hasList,
                                            role = Role.Checkbox,
                                            onValueChange = { viewModel.setAllow(setting, it) },
                                        ).padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = hasList,
                                    onCheckedChange = null,
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(listRef.name, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Quote settings
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = stringResource(R.string.thread_mod_quote_settings),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )

                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .toggleable(
                                        value = uiState.quotesEnabled,
                                        role = Role.Switch,
                                        onValueChange = viewModel::setQuotesEnabled,
                                    ).padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    stringResource(R.string.thread_mod_allow_quote_posts),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    stringResource(R.string.thread_mod_when_disabled_other_users_cannot_quote),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(modifier = Modifier.width(16.dp))
                            Switch(
                                checked = uiState.quotesEnabled,
                                onCheckedChange = null,
                            )
                        }
                    }
                }

                if (uiState.error != null) {
                    Text(
                        text = uiState.error ?: "",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                Spacer(modifier = Modifier.height(24.dp))

                Button(
                    onClick = { viewModel.save(onDone = onDismiss) },
                    enabled = !uiState.isSaving,
                    shape = CircleShape,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 24.dp),
                ) {
                    if (uiState.isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(stringResource(R.string.common_save))
                    }
                }
            }
        }
    }
}
