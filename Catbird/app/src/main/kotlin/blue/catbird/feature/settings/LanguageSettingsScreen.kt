package blue.catbird.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.ui.components.CatbirdTopAppBar
import blue.catbird.ui.insets.CatbirdWindowInsets
import blue.catbird.util.AppLocales

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanguageSettingsTopBar(
    showBackButton: Boolean,
    onBack: () -> Unit,
) {
    CatbirdTopAppBar(
        title = stringResource(R.string.languages_title),
        navigationIcon = {
            if (showBackButton) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.settings_back),
                    )
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageSettingsScreen(
    onBack: () -> Unit,
    showBackButton: Boolean = true,
    viewModel: LanguageSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showAddLanguageDialog by rememberSaveable { mutableStateOf(false) }

    var appLangExpanded by remember { mutableStateOf(false) }
    var primaryLangExpanded by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            LanguageSettingsTopBar(
                showBackButton = showBackButton,
                onBack = onBack,
            )
        },
    ) { paddingValues ->
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .consumeWindowInsets(paddingValues),
        ) {
            item {
                SettingsSectionHeader(
                    title = stringResource(R.string.languages_section_app),
                    style = MaterialTheme.typography.titleSmall,
                    padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            // App language dropdown
            item {
                val systemDefaultLabel = stringResource(R.string.languages_system_default)
                val sanitizedAppLang = AppLocales.sanitizeAppLanguageTag(uiState.appLanguage)
                val currentAppLangName =
                    if (sanitizedAppLang.isEmpty()) {
                        systemDefaultLabel
                    } else {
                        AppLocales.APP_LANGUAGES.find { it.first == sanitizedAppLang }?.second
                            ?: systemDefaultLabel
                    }

                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ExposedDropdownMenuBox(
                        expanded = appLangExpanded,
                        onExpandedChange = { appLangExpanded = it },
                    ) {
                        OutlinedTextField(
                            value = currentAppLangName,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.languages_app_interface_label)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = appLangExpanded) },
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(
                            expanded = appLangExpanded,
                            onDismissRequest = { appLangExpanded = false },
                        ) {
                            AppLocales.APP_LANGUAGES.forEach { (tag, label) ->
                                val displayLabel = if (tag.isEmpty()) systemDefaultLabel else label
                                DropdownMenuItem(
                                    text = { Text(displayLabel) },
                                    onClick = {
                                        viewModel.setAppLanguage(tag)
                                        appLangExpanded = false
                                    },
                                    leadingIcon = {
                                        if (tag == sanitizedAppLang) {
                                            Icon(Icons.Filled.Check, contentDescription = null)
                                        }
                                    },
                                )
                            }
                        }
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors =
                            CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                            ),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Text(
                                text = stringResource(R.string.languages_rollout_notice),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            item {
                SettingsSectionHeader(
                    title = stringResource(R.string.languages_section_translation),
                    style = MaterialTheme.typography.titleSmall,
                    padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            // Primary translation target language
            item {
                val currentPrimaryLangName =
                    AppLocales.ALL_LANGUAGES.find { it.first == uiState.primaryLanguage }?.second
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
                            label = { Text(stringResource(R.string.languages_primary_label)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = primaryLangExpanded) },
                            modifier =
                                Modifier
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
                SettingsSectionHeader(
                    title = stringResource(R.string.languages_section_content),
                    style = MaterialTheme.typography.titleSmall,
                    padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            item {
                Text(
                    text = stringResource(R.string.languages_content_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            if (uiState.contentLanguages.isEmpty()) {
                item {
                    Card(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                        colors =
                            CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            ),
                    ) {
                        Text(
                            text = stringResource(R.string.languages_content_all_shown),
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
                                onCheckedChange = null,
                            )
                        },
                        modifier =
                            Modifier.toggleable(
                                value = true,
                                role = Role.Checkbox,
                                onValueChange = { viewModel.toggleContentLanguage(code) },
                            ),
                    )
                }
            }

            item {
                OutlinedButton(
                    onClick = { showAddLanguageDialog = true },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(modifier = Modifier.padding(4.dp))
                    Text(stringResource(R.string.languages_add_more))
                }
            }
        }
    }

    if (showAddLanguageDialog) {
        var searchQuery by rememberSaveable { mutableStateOf("") }
        val filteredLanguages =
            remember(searchQuery) {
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
            title = { Text(stringResource(R.string.languages_dialog_title)) },
            text = {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 400.dp),
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text(stringResource(R.string.languages_search_hint)) },
                        singleLine = true,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp),
                    )
                    LazyColumn {
                        items(filteredLanguages) { (code, name) ->
                            val isSelected = uiState.contentLanguages.contains(code)
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .toggleable(
                                            value = isSelected,
                                            role = Role.Checkbox,
                                            onValueChange = { viewModel.toggleContentLanguage(code) },
                                        ).padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = null,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showAddLanguageDialog = false }) {
                    Text(stringResource(R.string.languages_done))
                }
            },
        )
    }
}
