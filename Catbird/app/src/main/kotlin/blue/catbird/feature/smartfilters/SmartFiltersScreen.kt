package blue.catbird.feature.smartfilters

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.domain.feed.SmartFilterAction
import blue.catbird.domain.feed.SmartFilterRule
import blue.catbird.domain.feed.SmartPostKind
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import java.util.UUID

@Composable
fun SmartFiltersScreen(
    onBack: () -> Unit,
    showBackButton: Boolean = true,
) {
    val viewModel: SmartFiltersViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    key(state.ownerDid) {
        SmartFiltersContent(
            state = state,
            busy = busy,
            error = error,
            onBack = onBack,
            clearError = viewModel::clearError,
            onSave = viewModel::save,
            onEnable = viewModel::enable,
            onRemove = viewModel::remove,
            showBackButton = showBackButton,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SmartFiltersTopBar(
    showBackButton: Boolean,
    onBack: () -> Unit,
) {
    TopAppBar(
        title = { Text("Smart Filters", style = expressiveTopAppBarTitleStyle()) },
        navigationIcon = {
            if (showBackButton) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SmartFiltersContent(
    state: SmartFiltersUiState,
    busy: Boolean,
    error: String?,
    onBack: () -> Unit,
    clearError: () -> Unit,
    onSave: (String, SmartFilterRule, String, () -> Unit) -> Unit,
    onEnable: (String, String, Boolean) -> Unit,
    onRemove: (String, String) -> Unit,
    showBackButton: Boolean = true,
) {
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    val owner = state.ownerDid
    Scaffold(topBar = {
        SmartFiltersTopBar(showBackButton = showBackButton, onBack = onBack)
    }) { insets ->
        LazyColumn(Modifier.fillMaxSize().padding(insets).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text("Choose which posts appear in your Following feed.", style = MaterialTheme.typography.bodyLarge)
            }
            if (state.loadError) item { Text("Could not read your filters.", color = MaterialTheme.colorScheme.error) }
            if (error != null && editor == null) item { Text(error, color = MaterialTheme.colorScheme.error) }
            item {
                Button(
                    onClick = {
                        clearError()
                        editor = UUID.randomUUID().toString()
                    },
                    enabled = owner != null && !busy && !state.loadError,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Add filter") }
            }
            items(state.rules, key = { it.id }) { rule ->
                Column {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = rule.enabled,
                                enabled = owner != null && !busy,
                                role = Role.Switch,
                                onValueChange = { enabled -> if (owner != null) onEnable(owner, rule.id, enabled) },
                            ).heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(rule.kindLabel, style = MaterialTheme.typography.titleMedium)
                            Text(
                                rule.action.label + " · " + (rule.targetHandle?.let { "@$it" } ?: "Everyone on Following"),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        Switch(checked = rule.enabled, onCheckedChange = null)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            clearError()
                            editor = rule.id
                        }, enabled = !busy) { Text("Edit") }
                        TextButton(onClick = { if (owner != null) onRemove(owner, rule.id) }, enabled = !busy) { Text("Delete") }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
    val id = editor
    if (id != null && owner != null) {
        key(id) {
            val existing = state.rules.find { it.id == id }
            SmartFilterEditor(
                existing = existing,
                busy = busy,
                error = error,
                dismiss = {
                    clearError()
                    editor = null
                },
                save = { kinds, action, actor ->
                    val rule = (existing ?: SmartFilterRule(id, kinds, action)).copy(kinds = kinds, action = action)
                    onSave(owner, rule, actor) { editor = null }
                },
            )
        }
    }
}

@Composable
private fun SmartFilterEditor(
    existing: SmartFilterRule?,
    busy: Boolean,
    error: String?,
    dismiss: () -> Unit,
    save: (Set<SmartPostKind>, SmartFilterAction, String) -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf((existing?.kinds ?: setOf(SmartPostKind.Reply)).map { it.name }.toTypedArray()) }
    var action by rememberSaveable { mutableStateOf(existing?.action ?: SmartFilterAction.Collapse) }
    var actor by rememberSaveable { mutableStateOf(existing?.targetHandle ?: existing?.targetDid ?: "") }
    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text(if (existing == null) "Add filter" else "Edit filter") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SmartPostKind.entries.forEach { kind ->
                    val checked = kind.name in selected
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(checked, role = Role.Checkbox) { enabled ->
                                selected = if (enabled) selected + kind.name else selected.filterNot { it == kind.name }.toTypedArray()
                            }.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(checked, onCheckedChange = null)
                        Text(kind.label)
                    }
                }
                HorizontalDivider()
                SmartFilterAction.entries.forEach { item ->
                    Row(
                        Modifier.fillMaxWidth().selectable(action == item, role = Role.RadioButton) { action = item }.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RadioButton(action == item, onClick = null)
                        Text(item.label)
                    }
                }
                OutlinedTextField(
                    value = actor,
                    onValueChange = { actor = it },
                    label = { Text("Account (optional)") },
                    supportingText = { Text("For reposts, this is the account sharing the post.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { save(selected.map(SmartPostKind::valueOf).toSet(), action, actor) },
                enabled =
                    !busy && selected.isNotEmpty(),
            ) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = dismiss, enabled = !busy) { Text("Cancel") } },
    )
}
