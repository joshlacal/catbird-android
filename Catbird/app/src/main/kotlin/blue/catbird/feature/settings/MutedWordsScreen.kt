package blue.catbird.feature.settings

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import java.time.Instant

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MutedWordsScreen(
    onDismiss: () -> Unit,
    viewModel: MutedWordsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var wordToEdit by remember { mutableStateOf<MutedWord?>(null) }
    var wordToDelete by remember { mutableStateOf<MutedWord?>(null) }

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "header") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.settings_detail_muted_words_tags),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Close")
                        }
                    }

                    Text(
                        text = stringResource(R.string.settings_detail_posts_containing_these_words_or_tags),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
                    )
                }
            }

            // ── Add Form ─────────────────────────────────────────────
            item(key = "add_form") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        OutlinedTextField(
                            value = uiState.field,
                            onValueChange = { viewModel.setField(it) },
                            label = { Text(stringResource(R.string.settings_detail_word_tag_or_phrase)) },
                            placeholder = { Text(stringResource(R.string.settings_detail_e_g_spoilers_crypto)) },
                            singleLine = true,
                            keyboardOptions =
                                KeyboardOptions(
                                    capitalization = KeyboardCapitalization.None,
                                    autoCorrectEnabled = false,
                                    imeAction = ImeAction.Done,
                                ),
                            keyboardActions =
                                KeyboardActions(
                                    onDone = { viewModel.add() },
                                ),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        if (uiState.error != null) {
                            Text(
                                text = uiState.error ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = stringResource(R.string.live_duration),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MuteDuration.entries.forEach { dur ->
                                FilterChip(
                                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                                    selected = uiState.duration == dur,
                                    onClick = { viewModel.setDuration(dur) },
                                    label = { Text(dur.label, style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = stringResource(R.string.settings_detail_mute_in),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                                selected = !uiState.tagsOnly,
                                onClick = { viewModel.setTagsOnly(false) },
                                label = {
                                    Text(
                                        stringResource(R.string.settings_detail_text_tags),
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                },
                            )
                            FilterChip(
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                                selected = uiState.tagsOnly,
                                onClick = { viewModel.setTagsOnly(true) },
                                label = {
                                    Text(
                                        stringResource(R.string.settings_detail_tags_only),
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                },
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .toggleable(
                                        value = uiState.excludeFollowing,
                                        role = Role.Checkbox,
                                        onValueChange = { viewModel.setExcludeFollowing(it) },
                                    ).padding(horizontal = 4.dp, vertical = 4.dp),
                        ) {
                            Checkbox(
                                checked = uiState.excludeFollowing,
                                onCheckedChange = null,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.settings_detail_exclude_users_you_follow),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Button(
                            onClick = { viewModel.add() },
                            enabled = uiState.field.isNotBlank() && !uiState.isSaving,
                            modifier = Modifier.align(Alignment.End),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.common_add))
                        }
                    }
                }
            }

            // ── Muted Words List ─────────────────────────────────────
            if (uiState.words.isEmpty()) {
                item(key = "empty") {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.VolumeOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.size(36.dp),
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.settings_detail_you_haven_t_muted_any_words),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(
                    items = uiState.words,
                    key = { index, word -> word.id?.takeIf { it.isNotBlank() } ?: "legacy_${index}_${word.value}" },
                ) { _, word ->
                    MutedWordItemRow(
                        word = word,
                        onEdit = { wordToEdit = word },
                        onDelete = { wordToDelete = word },
                        onRenew = { dur -> viewModel.renew(word, dur) },
                    )
                }
            }
        }
    }

    wordToEdit?.let { word ->
        EditMutedWordDialog(
            word = word,
            isSaving = uiState.isSaving,
            onDismiss = { wordToEdit = null },
            onSave = { tagsOnly, excludeFollowing, duration ->
                viewModel.update(
                    word = word,
                    tagsOnly = tagsOnly,
                    excludeFollowing = excludeFollowing,
                    duration = duration,
                )
                wordToEdit = null
            },
        )
    }

    wordToDelete?.let { word ->
        AlertDialog(
            onDismissRequest = { wordToDelete = null },
            title = { Text(stringResource(R.string.settings_detail_unmute_word)) },
            text = { Text(stringResource(R.string.settings_detail_this_will_delete_from_your_muted, word.value)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.remove(word)
                        wordToDelete = null
                    },
                ) {
                    Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { wordToDelete = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

@Composable
private fun MutedWordItemRow(
    word: MutedWord,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onRenew: (MuteDuration) -> Unit,
) {
    var showRenewMenu by remember { mutableStateOf(false) }
    val isExpired = word.expiresAt?.isBefore(Instant.now()) == true

    val targetsText =
        if (word.targets.contains(MutedWordTarget.CONTENT)) {
            "in text & tags"
        } else {
            "in tags only"
        }

    val expirySubtext =
        when {
            word.expiresAt == null -> "Never expires"
            isExpired -> "Expired"
            else -> {
                val millis = word.expiresAt?.toEpochMilli() ?: 0L
                val relative = DateUtils.getRelativeTimeSpanString(millis)
                "Expires $relative"
            }
        }

    val excludesText = if (word.actorTarget == "exclude-following") " · Excludes users you follow" else ""

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = word.value,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (isExpired) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = targetsText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "$expirySubtext$excludesText",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isExpired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (isExpired) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box {
                            Text(
                                text = stringResource(R.string.settings_detail_renew),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { showRenewMenu = true },
                            )
                            DropdownMenu(
                                expanded = showRenewMenu,
                                onDismissRequest = { showRenewMenu = false },
                            ) {
                                MuteDuration.entries.forEach { dur ->
                                    DropdownMenuItem(
                                        text = { Text(dur.label) },
                                        onClick = {
                                            onRenew(dur)
                                            showRenewMenu = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onEdit) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = stringResource(R.string.common_edit),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = stringResource(R.string.common_delete),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditMutedWordDialog(
    word: MutedWord,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (tagsOnly: Boolean, excludeFollowing: Boolean, duration: MuteDuration?) -> Unit,
) {
    var tagsOnly by remember(word) { mutableStateOf(!word.targets.contains(MutedWordTarget.CONTENT)) }
    var excludeFollowing by remember(word) { mutableStateOf(word.actorTarget == "exclude-following") }
    var selectedDuration by remember(word) { mutableStateOf<MuteDuration?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_detail_edit_muted_word)) },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = word.value,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = stringResource(R.string.settings_detail_mute_in),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        selected = !tagsOnly,
                        onClick = { tagsOnly = false },
                        label = {
                            Text(
                                stringResource(R.string.settings_detail_text_tags),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                    )
                    FilterChip(
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        selected = tagsOnly,
                        onClick = { tagsOnly = true },
                        label = {
                            Text(
                                stringResource(R.string.settings_detail_tags_only),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .toggleable(
                                value = excludeFollowing,
                                role = Role.Checkbox,
                                onValueChange = { excludeFollowing = it },
                            ).padding(horizontal = 4.dp, vertical = 4.dp),
                ) {
                    Checkbox(
                        checked = excludeFollowing,
                        onCheckedChange = null,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.settings_detail_exclude_users_you_follow),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = stringResource(R.string.live_duration),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        selected = selectedDuration == null,
                        onClick = { selectedDuration = null },
                        label = {
                            Text(
                                stringResource(R.string.settings_detail_keep_current_duration),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                    )
                    MuteDuration.entries.forEach { dur ->
                        FilterChip(
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            selected = selectedDuration == dur,
                            onClick = { selectedDuration = dur },
                            label = { Text(dur.label, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isSaving,
                onClick = { onSave(tagsOnly, excludeFollowing, selectedDuration) },
            ) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
