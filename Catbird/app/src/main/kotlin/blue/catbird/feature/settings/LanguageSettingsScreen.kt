package blue.catbird.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.util.AppLocales

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageSettingsScreen(
    onBack: () -> Unit,
    viewModel: LanguageSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showAddLanguageDialog by rememberSaveable { mutableStateOf(false) }

    var appLangExpanded by remember { mutableStateOf(false) }
    var primaryLangExpanded by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Languages") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        ) {
            item {
                SectionHeader("App Language")
            }

            // App language dropdown
            item {
                val currentAppLangName = AppLocales.APP_LANGUAGES.find { it.first == uiState.appLanguage }?.second
                    ?: "System Default"

                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    ExposedDropdownMenuBox(
                        expanded = appLangExpanded,
                        onExpandedChange = { appLangExpanded = it },
                    ) {
                        OutlinedTextField(
                            value = currentAppLangName,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("App Interface Language") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = appLangExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(
                            expanded = appLangExpanded,
                            onDismissRequest = { appLangExpanded = false },
                        ) {
                            AppLocales.APP_LANGUAGES.forEach { (tag, label) ->
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = {
                                        viewModel.setAppLanguage(tag)
                                        appLangExpanded = false
                                    },
                                    leadingIcon = {
                                        if (tag == uiState.appLanguage) {
                                            Icon(Icons.Filled.Check, contentDescription = null)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            item {
                SectionHeader("Translation")
            }

            // Primary translation target language
            item {
                val currentPrimaryLangName = AppLocales.ALL_LANGUAGES.find { it.first == uiState.primaryLanguage }?.second
                    ?: uiState.primaryLanguage

                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    ExposedDropdownMenuBox(
                        expanded = primaryLangExpanded,
                        onExpandedChange = { primaryLangExpanded = it },
                    ) {
                        OutlinedTextField(
                            value = currentPrimaryLangName,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Primary Language (Translation Target)") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = primaryLangExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(
                            expanded = primaryLangExpanded,
                            onDismissRequest = { primaryLangExpanded = false },
                        ) {
                            AppLocales.ALL_LANGUAGES.forEach { (tag, label) ->
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = {
                                        viewModel.setPrimaryLanguage(tag)
                                        primaryLangExpanded = false
                                    },
                                    leadingIcon = {
                                        if (tag == uiState.primaryLanguage) {
                                            Icon(Icons.Filled.Check, contentDescription = null)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            item {
                SectionHeader("Content Languages")
            }

            item {
                Text(
                    text = "Select the languages you want to see in your feeds.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            if (uiState.contentLanguages.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        ),
                    ) {
                        Text(
                            text = "All languages will be shown in your feeds.",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else {
                items(uiState.contentLanguages) { code ->
                    val langName = AppLocales.ALL_LANGUAGES.find { it.first == code }?.second ?: code
                    ListItem(
                        headlineContent = { Text(langName) },
                        trailingContent = {
                            Checkbox(
                                checked = true,
                                onCheckedChange = { viewModel.toggleContentLanguage(code) },
                            )
                        },
                        modifier = Modifier.clickable { viewModel.toggleContentLanguage(code) },
                    )
                }
            }

            item {
                OutlinedButton(
                    onClick = { showAddLanguageDialog = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(modifier = Modifier.padding(4.dp))
                    Text("Add more languages…")
                }
            }
        }
    }

    if (showAddLanguageDialog) {
        var searchQuery by rememberSaveable { mutableStateOf("") }
        val filteredLanguages = remember(searchQuery) {
            if (searchQuery.isBlank()) {
                AppLocales.ALL_LANGUAGES
            } else {
                AppLocales.ALL_LANGUAGES.filter {
                    it.second.contains(searchQuery, ignoreCase = true) || it.first.contains(searchQuery, ignoreCase = true)
                }
            }
        }

        AlertDialog(
            onDismissRequest = { showAddLanguageDialog = false },
            title = { Text("Select Content Languages") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp),
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Search languages") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                    )
                    LazyColumn {
                        items(filteredLanguages) { (code, name) ->
                            val isSelected = uiState.contentLanguages.contains(code)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { viewModel.toggleContentLanguage(code) }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(name, style = MaterialTheme.typography.bodyLarge)
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { viewModel.toggleContentLanguage(code) },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showAddLanguageDialog = false }) {
                    Text("Done")
                }
            },
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}
