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
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadgateSheet(
    current: List<String>?,
    onSave: (List<String>?) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var mode by remember(current) {
        mutableStateOf(
            when {
                current == null -> "everybody"
                current.isEmpty() -> "nobody"
                else -> "custom"
            }
        )
    }
    var checkedRules by remember(current) {
        mutableStateOf(
            current?.toSet() ?: emptySet()
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                text = "Who can reply?",
                style = MaterialTheme.typography.titleLarge
            )
            Spacer(modifier = Modifier.height(16.dp))

            // Everybody
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { mode = "everybody" }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = mode == "everybody",
                    onClick = { mode = "everybody" }
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = "Everybody")
            }

            // Nobody
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { mode = "nobody" }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = mode == "nobody",
                    onClick = { mode = "nobody" }
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = "Nobody")
            }

            // Custom
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { mode = "custom" }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = mode == "custom",
                    onClick = { mode = "custom" }
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = "Customized")
            }

            if (mode == "custom") {
                Column(modifier = Modifier.padding(start = 32.dp)) {
                    val options = listOf(
                        "mention" to "Mentioned users",
                        "follower" to "Your followers",
                        "following" to "People you follow"
                    )
                    options.forEach { (rule, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    checkedRules = if (rule in checkedRules) {
                                        checkedRules - rule
                                    } else {
                                        checkedRules + rule
                                    }
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = rule in checkedRules,
                                onCheckedChange = { isChecked ->
                                    checkedRules = if (isChecked) {
                                        checkedRules + rule
                                    } else {
                                        checkedRules - rule
                                    }
                                }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = label)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(onClick = onDismiss) {
                    Text("Cancel")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        val result = when (mode) {
                            "everybody" -> null
                            "nobody" -> emptyList()
                            else -> checkedRules.toList()
                        }
                        onSave(result)
                    }
                ) {
                    Text("Save")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageSheet(
    current: List<String>,
    onSave: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by remember { mutableStateOf("") }
    var selectedLanguages by remember(current) { mutableStateOf(current.toSet()) }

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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                text = "Post Languages",
                style = MaterialTheme.typography.titleLarge
            )
            Text(
                text = "Select up to 3 languages. Selected: ${selectedLanguages.size}/3",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))

            TextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search languages...") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(modifier = Modifier.height(12.dp))

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (searchQuery.isBlank()) {
                    item {
                        Text(
                            text = "Common Languages",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                    items(commonLanguages) { (code, name) ->
                        val isSelected = code in selectedLanguages
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedLanguages = if (isSelected) {
                                        selectedLanguages - code
                                    } else if (selectedLanguages.size < 3) {
                                        selectedLanguages + code
                                    } else {
                                        selectedLanguages
                                    }
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { isChecked ->
                                    selectedLanguages = if (isChecked) {
                                        if (selectedLanguages.size < 3) selectedLanguages + code else selectedLanguages
                                    } else {
                                        selectedLanguages - code
                                    }
                                }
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
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                    val nonCommonAll = allLanguages.filter { it.first !in commonCodes }
                    items(nonCommonAll) { (code, name) ->
                        val isSelected = code in selectedLanguages
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedLanguages = if (isSelected) {
                                        selectedLanguages - code
                                    } else if (selectedLanguages.size < 3) {
                                        selectedLanguages + code
                                    } else {
                                        selectedLanguages
                                    }
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { isChecked ->
                                    selectedLanguages = if (isChecked) {
                                        if (selectedLanguages.size < 3) selectedLanguages + code else selectedLanguages
                                    } else {
                                        selectedLanguages - code
                                    }
                                }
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
                                  .clickable {
                                      selectedLanguages = if (isSelected) {
                                          selectedLanguages - code
                                      } else if (selectedLanguages.size < 3) {
                                          selectedLanguages + code
                                      } else {
                                          selectedLanguages
                                      }
                                  }
                                  .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { isChecked ->
                                    selectedLanguages = if (isChecked) {
                                        if (selectedLanguages.size < 3) selectedLanguages + code else selectedLanguages
                                    } else {
                                        selectedLanguages - code
                                    }
                                }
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
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(onClick = onDismiss) {
                    Text("Cancel")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        onSave(selectedLanguages.toList())
                    }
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
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedLabels by remember(current) { mutableStateOf(current.toSet()) }

    val labels = listOf(
        "porn" to "Adult Content",
        "sexual" to "Sexually Suggestive",
        "nudity" to "Non-sexual Nudity",
        "graphic-media" to "Graphic Media"
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                text = "Content Warning",
                style = MaterialTheme.typography.titleLarge
            )
            Text(
                text = "Add content labels to your post.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(16.dp))

            labels.forEach { (code, name) ->
                val isSelected = code in selectedLabels
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            selectedLabels = if (isSelected) {
                                selectedLabels - code
                            } else {
                                selectedLabels + code
                            }
                        }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { isChecked ->
                            selectedLabels = if (isChecked) {
                                selectedLabels + code
                            } else {
                                selectedLabels - code
                            }
                        }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = name)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(onClick = onDismiss) {
                    Text("Cancel")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        onSave(selectedLabels.toList())
                    }
                ) {
                    Text("Save")
                }
            }
        }
    }
}
