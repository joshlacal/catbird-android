package blue.catbird.feature.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.domain.search.SavedSearch
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet

@Composable
internal fun SaveSearchDialog(
    query: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by rememberSaveable(query) { mutableStateOf(query) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.search_save_search)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.common_name)) },
                singleLine = true,
            )
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = { onSave(name.trim()) },
            ) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

private enum class SavedSearchOrder(
    val title: String,
) {
    RECENT("Recently used"),
    NAME("Name"),
    CREATED("Date created"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SavedSearchesSection(
    searches: List<SavedSearch>,
    onSelect: (SavedSearch) -> Unit,
    onRemove: (SavedSearch) -> Unit,
) {
    var manage by rememberSaveable { mutableStateOf(false) }
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.search_saved_searches),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { manage = true }) { Text(stringResource(R.string.search_manage)) }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(searches, key = { it.name }) { search ->
                AssistChip(
                    onClick = { onSelect(search) },
                    label = { Text(search.name) },
                    leadingIcon = { Icon(Icons.Filled.Bookmark, contentDescription = null) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }

    if (manage) {
        var filter by rememberSaveable { mutableStateOf("") }
        var order by rememberSaveable { mutableStateOf(SavedSearchOrder.RECENT) }
        var showOrder by remember { mutableStateOf(false) }
        val matching =
            remember(searches, filter, order) {
                val matches = searches.filter { it.name.contains(filter, true) || it.query.contains(filter, true) }
                when (order) {
                    SavedSearchOrder.RECENT -> matches
                    SavedSearchOrder.NAME -> matches.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                    SavedSearchOrder.CREATED -> matches.sortedByDescending { it.createdAt }
                }
            }
        CatbirdModalBottomSheet(onDismissRequest = { manage = false }) {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Text(stringResource(R.string.search_saved_searches), style = MaterialTheme.typography.titleLarge)
                }
                item {
                    OutlinedTextField(
                        value = filter,
                        onValueChange = { filter = it },
                        label = { Text(stringResource(R.string.search_filter_saved_searches)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    Box {
                        TextButton(
                            onClick = { showOrder = true },
                        ) { Text(stringResource(R.string.search_sort_by, order.title.lowercase())) }
                        DropdownMenu(expanded = showOrder, onDismissRequest = { showOrder = false }) {
                            SavedSearchOrder.entries.forEach { choice ->
                                DropdownMenuItem(text = { Text(choice.title) }, onClick = {
                                    order = choice
                                    showOrder = false
                                })
                            }
                        }
                    }
                }
                if (matching.isEmpty()) {
                    item { Text(stringResource(R.string.search_no_saved_searches_match), style = MaterialTheme.typography.bodyMedium) }
                }
                items(matching, key = { it.name }) { search ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .clickable {
                                        manage = false
                                        onSelect(search)
                                    }.heightIn(min = 48.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(search.name, style = MaterialTheme.typography.titleSmall)
                            if (search.query.isNotEmpty() && search.query != search.name) {
                                Text(search.query, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        IconButton(onClick = { onRemove(search) }) {
                            Icon(Icons.Default.Close, contentDescription = "Remove ${search.name}")
                        }
                    }
                }
            }
        }
    }
}
