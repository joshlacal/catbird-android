package blue.catbird.feature.settings.repobrowser

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.ui.components.CatbirdTopAppBar
import blue.catbird.ui.insets.CatbirdWindowInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun RepositoryBrowserScreen(
    onBack: () -> Unit,
    showBackButton: Boolean = true,
    viewModel: RepositoryBrowserViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) viewModel.open(uri)
        }
    RepositoryBrowserContent(
        state = state,
        filter = filter,
        maxMiB = viewModel.maxMiB,
        onBack = onBack,
        onOpen = { picker.launch(arrayOf("*/*")) },
        onFilter = viewModel::editFilter,
        showBackButton = showBackButton,
    )
}

@Composable
internal fun RepositoryBrowserContent(
    state: ArchiveBrowserState,
    filter: ArchiveFilter,
    maxMiB: Int,
    onBack: () -> Unit,
    onOpen: () -> Unit,
    onFilter: (ArchiveFilter) -> Unit,
    showBackButton: Boolean = true,
) {
    val messages = remember { SnackbarHostState() }
    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            CatbirdTopAppBar(
                title = stringResource(R.string.archive_browser_title),
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                stringResource(R.string.profile_invite_back),
                            )
                        }
                    }
                },
                actions = {
                    if (state.load is ArchiveLoad.Ready) {
                        IconButton(onClick = onOpen) { Icon(Icons.Default.FolderOpen, stringResource(R.string.archive_browser_open)) }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(messages) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            when (val load = state.load) {
                ArchiveLoad.Loading -> CircularWavyProgressIndicator(modifier = Modifier.align(Alignment.Center))
                ArchiveLoad.Empty, ArchiveLoad.Failed ->
                    Column(
                        Modifier.align(Alignment.Center).verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        val description =
                            if (load == ArchiveLoad.Empty) {
                                stringResource(R.string.archive_browser_help)
                            } else {
                                stringResource(R.string.archive_browser_error, maxMiB)
                            }
                        Text(description)
                        Button(onClick = onOpen) { Text(stringResource(R.string.archive_browser_open)) }
                    }
                is ArchiveLoad.Ready ->
                    key(load.archive) {
                        ArchiveRecords(load.archive, state.records, filter, onFilter, messages)
                    }
            }
        }
    }
}

@Composable
private fun ArchiveRecords(
    archive: RepositoryArchive,
    records: List<ArchiveRecord>,
    filter: ArchiveFilter,
    onFilter: (ArchiveFilter) -> Unit,
    messages: SnackbarHostState,
) {
    var details by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ArchiveRecord?>(null) }
    LazyColumn {
        item {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(archive.did, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.archive_browser_summary, archive.records.size, archive.collections.size))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { details = true }) { Text(stringResource(R.string.archive_browser_diagnostics)) }
                    ArchiveExportButton(archive, messages)
                }
                OutlinedTextField(
                    value = filter.query,
                    onValueChange = { onFilter(filter.copy(query = it)) },
                    label = { Text(stringResource(R.string.archive_browser_search)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ArchiveSection.entries.forEach { section ->
                        val label =
                            when (section) {
                                ArchiveSection.All -> R.string.archive_browser_all
                                ArchiveSection.Posts -> R.string.archive_browser_posts
                                ArchiveSection.Profiles -> R.string.archive_browser_profiles
                                ArchiveSection.Connections -> R.string.archive_browser_connections
                                ArchiveSection.Media -> R.string.archive_browser_media
                            }
                        FilterChip(
                            selected = filter.section == section,
                            onClick = { onFilter(filter.copy(section = section)) },
                            label = { Text(stringResource(label)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { onFilter(filter.copy(oldestFirst = !filter.oldestFirst)) }) {
                        Text(stringResource(if (filter.oldestFirst) R.string.archive_browser_oldest else R.string.archive_browser_newest))
                    }
                    ArchiveDates(filter.dateRange) { range -> onFilter(filter.copy(dateRange = range)) }
                }
            }
        }
        if (records.isEmpty()) {
            item { Text(stringResource(R.string.archive_browser_empty), modifier = Modifier.padding(16.dp)) }
        }
        items(records, key = { it.key }, contentType = { "record" }) { row ->
            ListItem(
                headlineContent = { Text(row.summary, maxLines = 3, overflow = TextOverflow.Ellipsis) },
                supportingContent = { Text(row.key) },
                modifier = Modifier.clickable { selected = row },
            )
            HorizontalDivider()
        }
    }
    if (details) {
        ArchiveDetailsDialog(stringResource(R.string.archive_browser_diagnostics), onClose = { details = false }) {
            Text(stringResource(R.string.archive_browser_diagnostic_data, archive.revision, archive.rootCid, archive.blockCount))
            archive.collections.forEach { (name, count) -> Text("$name · $count") }
        }
    }
    selected?.let { ArchiveRecordDialog(archive, it) { selected = null } }
}

@Composable
private fun ArchiveRecordDialog(
    archive: RepositoryArchive,
    row: ArchiveRecord,
    onClose: () -> Unit,
) {
    val json by produceState<String?>(initialValue = null, row.key) {
        value =
            withContext(Dispatchers.Default) {
                RepositoryArchive.prettyJson.encodeToString(JsonElement.serializer(), archive.recordJson(row.key))
            }
    }
    ArchiveDetailsDialog(row.key, onClose) {
        Text(row.cid, style = MaterialTheme.typography.labelMedium)
        row.date?.let { Text(it.toString()) }
        json?.let { body ->
            Text(body.take(12_000), style = MaterialTheme.typography.bodySmall)
            if (body.length > 12_000) Text(stringResource(R.string.archive_browser_preview_limit))
        }
    }
}

private const val MILLIS_PER_DAY = 86_400_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArchiveDates(
    range: LongRange?,
    onChange: (LongRange?) -> Unit,
) {
    var showing by rememberSaveable { mutableStateOf(false) }
    val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    val label =
        if (range == null) {
            stringResource(R.string.archive_browser_dates)
        } else {
            stringResource(
                R.string.archive_browser_date_selection,
                formatter.format(LocalDate.ofEpochDay(range.first)),
                formatter.format(LocalDate.ofEpochDay(range.last)),
            )
        }
    TextButton(onClick = { showing = true }) { Text(label) }
    if (showing) {
        val picker =
            rememberDateRangePickerState(
                initialSelectedStartDateMillis = range?.first?.times(MILLIS_PER_DAY),
                initialSelectedEndDateMillis = range?.last?.times(MILLIS_PER_DAY),
            )
        DatePickerDialog(
            onDismissRequest = { showing = false },
            confirmButton = {
                TextButton(enabled = picker.selectedStartDateMillis != null, onClick = {
                    picker.selectedStartDateMillis?.let { start ->
                        val end = picker.selectedEndDateMillis ?: start
                        onChange((start / MILLIS_PER_DAY)..(end / MILLIS_PER_DAY))
                    }
                    showing = false
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    onChange(null)
                    showing = false
                }) { Text(stringResource(R.string.archive_browser_clear_dates)) }
            },
        ) { DateRangePicker(state = picker, modifier = Modifier.heightIn(max = 510.dp)) }
    }
}

@Composable
private fun ArchiveDetailsDialog(
    title: String,
    onClose: () -> Unit,
    content: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = {
            SelectionContainer {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.archive_browser_close)) } },
    )
}

@Composable
private fun ArchiveExportButton(
    archive: RepositoryArchive,
    messages: SnackbarHostState,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var choosing by rememberSaveable { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }

    fun write(
        uri: Uri?,
        format: ArchiveFormat,
    ) {
        if (uri == null) return
        scope.launch {
            writing = true
            val result =
                try {
                    withContext(Dispatchers.IO) {
                        val target = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Missing destination")
                        target.bufferedWriter().use { archive.writeTo(it, format) }
                    }
                    R.string.archive_browser_exported
                } catch (_: IOException) {
                    R.string.archive_browser_export_error
                } catch (_: SecurityException) {
                    R.string.archive_browser_export_error
                } finally {
                    writing = false
                }
            messages.showSnackbar(resources.getString(result))
        }
    }
    val json =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ArchiveFormat.JSON.mime)) { write(it, ArchiveFormat.JSON) }
    val csv =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ArchiveFormat.CSV.mime)) { write(it, ArchiveFormat.CSV) }
    val html =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ArchiveFormat.HTML.mime)) { write(it, ArchiveFormat.HTML) }
    TextButton(onClick = { choosing = true }, enabled = !writing) { Text(stringResource(R.string.archive_browser_export)) }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.archive_browser_export_format)) },
            text = {
                Column {
                    ArchiveFormat.entries.forEach { format ->
                        TextButton(onClick = {
                            choosing = false
                            val launcher =
                                when (format) {
                                    ArchiveFormat.JSON -> json
                                    ArchiveFormat.CSV -> csv
                                    ArchiveFormat.HTML -> html
                                }
                            launcher.launch("repository-${archive.revision}.${format.extension}")
                        }, modifier = Modifier.fillMaxWidth()) { Text(format.name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}
