package blue.catbird.feature.thread

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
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
    ) {
        Column(
            modifier = Modifier
                .adaptiveSheetWidth()
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                text = "Interaction Settings",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 16.dp)
            )

            if (uiState.isLoading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator()
                }
            } else {
                Text(
                    text = "Who can reply",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                val allow = uiState.allowSettings
                val isEverybody = allow.any { it is ThreadgateAllowSetting.Everybody }
                val isNobody = allow.any { it is ThreadgateAllowSetting.Nobody }
                val isCustom = !isEverybody && !isNobody

                // Everybody
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.setAllow(ThreadgateAllowSetting.Everybody, true) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = isEverybody,
                        onClick = { viewModel.setAllow(ThreadgateAllowSetting.Everybody, true) }
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("Everybody", style = MaterialTheme.typography.bodyLarge)
                }

                // Nobody
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.setAllow(ThreadgateAllowSetting.Nobody, true) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = isNobody,
                        onClick = { viewModel.setAllow(ThreadgateAllowSetting.Nobody, true) }
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("Nobody", style = MaterialTheme.typography.bodyLarge)
                }

                // Custom rules
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Or combine specific rules:",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Mentioned
                val hasMention = allow.any { it is ThreadgateAllowSetting.Mentioned }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.setAllow(ThreadgateAllowSetting.Mentioned, !hasMention) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = hasMention,
                        onCheckedChange = { viewModel.setAllow(ThreadgateAllowSetting.Mentioned, it) }
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("Mentioned users", style = MaterialTheme.typography.bodyMedium)
                }

                // Following
                val hasFollowing = allow.any { it is ThreadgateAllowSetting.Following }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.setAllow(ThreadgateAllowSetting.Following, !hasFollowing) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = hasFollowing,
                        onCheckedChange = { viewModel.setAllow(ThreadgateAllowSetting.Following, it) }
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("Users you follow", style = MaterialTheme.typography.bodyMedium)
                }

                // Followers
                val hasFollowers = allow.any { it is ThreadgateAllowSetting.Followers }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.setAllow(ThreadgateAllowSetting.Followers, !hasFollowers) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = hasFollowers,
                        onCheckedChange = { viewModel.setAllow(ThreadgateAllowSetting.Followers, it) }
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("Your followers", style = MaterialTheme.typography.bodyMedium)
                }

                // User lists
                uiState.myLists.forEach { listRef ->
                    val setting = ThreadgateAllowSetting.List(listRef.uri)
                    val hasList = allow.contains(setting)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.setAllow(setting, !hasList) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = hasList,
                            onCheckedChange = { viewModel.setAllow(setting, it) }
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(listRef.name, style = MaterialTheme.typography.bodyMedium)
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp))

                // Quote settings
                Text(
                    text = "Quote settings",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Allow quote posts", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "When disabled, other users cannot quote this post",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(16.dp))
                    Switch(
                        checked = uiState.quotesEnabled,
                        onCheckedChange = viewModel::setQuotesEnabled
                    )
                }

                if (uiState.error != null) {
                    Text(
                        text = uiState.error ?: "",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }

                Spacer(modifier = Modifier.height(24.dp))

                Button(
                    onClick = { viewModel.save(onDone = onDismiss) },
                    enabled = !uiState.isSaving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 24.dp)
                ) {
                    if (uiState.isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text("Save")
                    }
                }
            }
        }
    }
}
