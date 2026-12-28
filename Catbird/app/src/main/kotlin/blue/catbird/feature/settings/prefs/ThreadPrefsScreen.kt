package blue.catbird.feature.settings.prefs

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.feature.settings.SettingsSectionHeader
import blue.catbird.feature.settings.SettingsSwitchRow
import blue.catbird.ui.components.CatbirdTopAppBar
import blue.catbird.ui.insets.CatbirdWindowInsets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadPrefsScreen(
    onBack: () -> Unit,
    showBackButton: Boolean = true,
    viewModel: ThreadPrefsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        viewModel.toastEvents.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            CatbirdTopAppBar(
                title = stringResource(R.string.settings_detail_thread_preferences_2),
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                            )
                        }
                    }
                },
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
                    title = "Sort Replies",
                    style = MaterialTheme.typography.titleSmall,
                    padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            item {
                SortOptionRow(
                    title = "Top replies first",
                    selected = uiState.sort == "hotness",
                    onClick = { viewModel.setSort("hotness") },
                )
            }

            item {
                SortOptionRow(
                    title = "Oldest replies first",
                    selected = uiState.sort == "oldest",
                    onClick = { viewModel.setSort("oldest") },
                )
            }

            item {
                SortOptionRow(
                    title = "Newest replies first",
                    selected = uiState.sort == "newest",
                    onClick = { viewModel.setSort("newest") },
                )
            }

            if (uiState.sort == "most-likes") {
                item {
                    SortOptionRow(
                        title = "Most liked replies first",
                        selected = true,
                        onClick = { viewModel.setSort("most-likes") },
                    )
                }
            }

            if (uiState.sort == "random") {
                item {
                    SortOptionRow(
                        title = "Random ('Poster's roulette')",
                        selected = true,
                        onClick = { viewModel.setSort("random") },
                    )
                }
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            item {
                SettingsSectionHeader(
                    title = "Layout",
                    style = MaterialTheme.typography.titleSmall,
                    padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            item {
                SettingsSwitchRow(
                    title = "Tree view",
                    description = "Show replies in an indented, collapsible conversation tree",
                    checked = uiState.treeView,
                    onCheckedChange = { viewModel.setTreeView(it) },
                )
            }
        }
    }
}

@Composable
private fun SortOptionRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        leadingContent = {
            RadioButton(
                selected = selected,
                onClick = onClick,
            )
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}
