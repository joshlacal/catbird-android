package blue.catbird.feature.composer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageSheet(
    current: List<String>,
    history: List<String> = emptyList(),
    onSave: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedLanguages by rememberSaveable(
        stateSaver = listSaver<Set<String>, String>(
            save = { it.toList() },
            restore = { it.toSet() }
        )
    ) { mutableStateOf(current.toSet()) }

    val allLanguages = remember {
        java.util.Locale.getISOLanguages().map { code ->
            val locale = java.util.Locale(code)
            code to locale.displayLanguage
        }.filter { it.second.isNotEmpty() && it.second != it.first }
            .distinctBy { it.first }
            .sortedBy { it.second }
    }

    val commonCodes = listOf("en", "es", "pt", "ja", "de", "fr")
    val commonLanguages = remember {
        commonCodes.map { code ->
            code to java.util.Locale(code).displayLanguage
        }
    }

    val filteredLanguages = remember(searchQuery, allLanguages) {
        if (searchQuery.isBlank()) {
            allLanguages
        } else {
            allLanguages.filter {
                it.second.contains(searchQuery, ignoreCase = true) ||
                    it.first.contains(searchQuery, ignoreCase = true)
            }
        }
    }

    fun toggleCode(code: String) {
        selectedLanguages = if (code in selectedLanguages) {
            selectedLanguages - code
        } else if (selectedLanguages.size < 3) {
            selectedLanguages + code
        } else {
            selectedLanguages
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Text(
                text = "Post Languages",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = "Select up to 3 languages. Selected: ${selectedLanguages.size}/3",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(12.dp))

            TextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search languages...") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Spacer(modifier = Modifier.height(12.dp))

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                if (searchQuery.isBlank()) {
                    if (history.isNotEmpty()) {
                        item {
                            Text(
                                text = "Recent Languages",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                        items(history) { historyCodeStr ->
                            val codes = historyCodeStr.split(",").filter { it.isNotBlank() }
                            val label = codes.joinToString(", ") { code ->
                                "${java.util.Locale(code).displayLanguage} ($code)"
                            }
                            val isSelected = codes.toSet() == selectedLanguages
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedLanguages = codes.take(3).toSet()
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = {
                                        selectedLanguages = codes.take(3).toSet()
                                    },
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(text = label)
                            }
                        }
                        item {
                            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        }
                    }

                    item {
                        Text(
                            text = "Common Languages",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                    items(commonLanguages) { (code, name) ->
                        val isSelected = code in selectedLanguages
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { toggleCode(code) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { toggleCode(code) },
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = "$name ($code)")
                        }
                    }
                    item {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        Text(
                            text = "All Languages",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                    val nonCommonAll = allLanguages.filter { it.first !in commonCodes }
                    items(nonCommonAll) { (code, name) ->
                        val isSelected = code in selectedLanguages
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { toggleCode(code) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { toggleCode(code) },
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = "$name ($code)")
                        }
                    }
                } else {
                    items(filteredLanguages) { (code, name) ->
                        val isSelected = code in selectedLanguages
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { toggleCode(code) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { toggleCode(code) },
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = "$name ($code)")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                OutlinedButton(onClick = onDismiss) {
                    Text("Cancel")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        onSave(selectedLanguages.toList().ifEmpty { listOf("en") })
                    },
                ) {
                    Text("Save")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelfLabelSheet(
    current: List<String>,
    onSave: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedLabels by rememberSaveable(
        stateSaver = listSaver<Set<String>, String>(
            save = { it.toList() },
            restore = { it.toSet() }
        )
    ) { mutableStateOf(current.toSet()) }

    val adultGroup = setOf("porn", "sexual", "nudity")

    val labels = listOf(
        "sexual" to "Suggestive",
        "nudity" to "Nudity",
        "porn" to "Adult",
        "graphic-media" to "Graphic media",
    )

    fun toggleLabel(code: String) {
        selectedLabels = if (code in selectedLabels) {
            selectedLabels - code
        } else {
            if (code in adultGroup) {
                // Mutually exclusive adult labels
                (selectedLabels - adultGroup) + code
            } else {
                selectedLabels + code
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Text(
                text = "Content Warning",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = "Add content labels to your post.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(16.dp))

            labels.forEach { (code, name) ->
                val isSelected = code in selectedLabels
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { toggleLabel(code) }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { toggleLabel(code) },
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = name)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                OutlinedButton(onClick = onDismiss) {
                    Text("Cancel")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        onSave(selectedLabels.toList())
                    },
                ) {
                    Text("Save")
                }
            }
        }
    }
}
