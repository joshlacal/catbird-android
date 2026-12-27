package blue.catbird.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.domain.search.SearchFilters

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AdvancedSearchSheet(
    q: String,
    filters: SearchFilters,
    onSubmit: (q: String, filters: SearchFilters) -> Unit,
    onDismiss: () -> Unit,
    typeahead: suspend (String) -> List<TypeaheadProfile> = { emptyList() },
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var state by rememberSaveable { mutableStateOf(AdvancedSearchState.parse(q, filters)) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape =
            androidx.compose.foundation.shape
                .RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .navigationBarsPadding(),
        ) {
            // Header
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.search_advanced_search),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = { state = AdvancedSearchState() },
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text(stringResource(R.string.search_reset))
                    }
                    Button(
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = {
                            val (serializedQ, serializedFilters) = state.serialize()
                            onSubmit(serializedQ, serializedFilters)
                        },
                        enabled = state.dateRangeError == null,
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text(stringResource(R.string.search_apply))
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Words
            Text(stringResource(R.string.search_words), style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = state.query,
                onValueChange = { state = state.copy(query = it) },
                label = { Text(stringResource(R.string.search_all_of_these_words)) },
                shape =
                    androidx.compose.foundation.shape
                        .RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = state.exactPhrase,
                onValueChange = { state = state.copy(exactPhrase = it) },
                label = { Text(stringResource(R.string.search_this_exact_phrase)) },
                shape =
                    androidx.compose.foundation.shape
                        .RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = state.negatedWords,
                onValueChange = { state = state.copy(negatedWords = it) },
                label = { Text(stringResource(R.string.search_none_of_these_words)) },
                shape =
                    androidx.compose.foundation.shape
                        .RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Replies
            Text(stringResource(R.string.search_replies), style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    selected = state.replies == RepliesFilter.ALL,
                    onClick = { state = state.copy(replies = RepliesFilter.ALL) },
                    shape = androidx.compose.foundation.shape.CircleShape,
                    label = { Text(stringResource(R.string.search_all)) },
                )
                FilterChip(
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    selected = state.replies == RepliesFilter.NONE,
                    onClick = { state = state.copy(replies = RepliesFilter.NONE) },
                    shape = androidx.compose.foundation.shape.CircleShape,
                    label = { Text(stringResource(R.string.search_no_replies)) },
                )
                FilterChip(
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    selected = state.replies == RepliesFilter.ONLY,
                    onClick = { state = state.copy(replies = RepliesFilter.ONLY) },
                    shape = androidx.compose.foundation.shape.CircleShape,
                    label = { Text(stringResource(R.string.search_replies_only)) },
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Media
            Text(stringResource(R.string.search_media), style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    selected = state.media == MediaFilter.ALL,
                    onClick = { state = state.copy(media = MediaFilter.ALL) },
                    shape = androidx.compose.foundation.shape.CircleShape,
                    label = { Text(stringResource(R.string.search_all_posts)) },
                )
                FilterChip(
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    selected = state.media == MediaFilter.MEDIA,
                    onClick = { state = state.copy(media = MediaFilter.MEDIA) },
                    shape = androidx.compose.foundation.shape.CircleShape,
                    label = { Text(stringResource(R.string.search_has_media)) },
                )
                FilterChip(
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    selected = state.media == MediaFilter.VIDEO,
                    onClick = { state = state.copy(media = MediaFilter.VIDEO) },
                    shape = androidx.compose.foundation.shape.CircleShape,
                    label = { Text(stringResource(R.string.search_has_video)) },
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // From
            Text(stringResource(R.string.search_from), style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    selected = state.from == FromFilter.ANYONE,
                    onClick = { state = state.copy(from = FromFilter.ANYONE) },
                    shape = androidx.compose.foundation.shape.CircleShape,
                    label = { Text(stringResource(R.string.search_anyone)) },
                )
                FilterChip(
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    selected = state.from == FromFilter.FOLLOWING,
                    onClick = { state = state.copy(from = FromFilter.FOLLOWING) },
                    shape = androidx.compose.foundation.shape.CircleShape,
                    label = { Text(stringResource(R.string.common_following)) },
                )
                FilterChip(
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    selected = state.from == FromFilter.ME,
                    onClick = { state = state.copy(from = FromFilter.ME) },
                    shape = androidx.compose.foundation.shape.CircleShape,
                    label = { Text(stringResource(R.string.search_me)) },
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Dates
            Text(stringResource(R.string.search_dates), style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val dateError = state.dateRangeError
                DateInputField(
                    label = "Since (YYYY-MM-DD)",
                    value = state.since.orEmpty(),
                    onValueChange = { state = state.copy(since = it.ifBlank { null }) },
                    isError = dateError == DateRangeError.INVALID_SINCE || dateError == DateRangeError.SINCE_AFTER_UNTIL,
                    pickerLabel = "Pick since date",
                    modifier = Modifier.fillMaxWidth(),
                )
                DateInputField(
                    label = "Until (YYYY-MM-DD)",
                    value = state.until.orEmpty(),
                    onValueChange = { state = state.copy(until = it.ifBlank { null }) },
                    isError = dateError == DateRangeError.INVALID_UNTIL || dateError == DateRangeError.SINCE_AFTER_UNTIL,
                    pickerLabel = "Pick until date",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            state.dateRangeError?.let { error ->
                Text(
                    text =
                        when (error) {
                            DateRangeError.INVALID_SINCE -> stringResource(R.string.search_since_must_be_a_date_like)
                            DateRangeError.INVALID_UNTIL -> stringResource(R.string.search_until_must_be_a_date_like)
                            DateRangeError.SINCE_AFTER_UNTIL -> stringResource(R.string.search_since_must_be_on_or_before)
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Language
            Text(stringResource(R.string.search_language_code), style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = state.language.orEmpty(),
                onValueChange = { state = state.copy(language = it.trim().ifBlank { null }) },
                label = { Text(stringResource(R.string.search_e_g_en_ja_es)) },
                shape =
                    androidx.compose.foundation.shape
                        .RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Additional Filter Rows
            Text(stringResource(R.string.search_additional_filters), style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))

            state.filterRows.forEachIndexed { index, row ->
                FilterRowItem(
                    row = row,
                    onUpdate = { updated ->
                        val updatedList = state.filterRows.toMutableList()
                        updatedList[index] = updated
                        state = state.copy(filterRows = updatedList)
                    },
                    onRemove = {
                        state = state.copy(filterRows = state.filterRows.filterNot { it.id == row.id })
                    },
                    typeahead = typeahead,
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            OutlinedButton(
                onClick = {
                    val nextId = (state.filterRows.maxOfOrNull { it.id } ?: 0) + 1
                    state =
                        state.copy(
                            filterRows =
                                state.filterRows +
                                    FilterRow(
                                        id = nextId,
                                        field = FilterField.AUTHORS,
                                        mode = FilterMode.INCLUDE,
                                        value = "",
                                    ),
                        )
                },
                shape = androidx.compose.foundation.shape.CircleShape,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.search_add_filter_row))
            }

            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateInputField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    isError: Boolean,
    pickerLabel: String,
    modifier: Modifier = Modifier,
) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    if (showPicker) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = SearchDates.toPickerMillis(value))
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { onValueChange(SearchDates.fromPickerMillis(it)) }
                        showPicker = false
                    },
                    enabled = pickerState.selectedDateMillis != null,
                ) { Text(stringResource(R.string.search_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        isError = isError,
        trailingIcon = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (value.isNotEmpty()) {
                    IconButton(onClick = { onValueChange("") }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Clear, contentDescription = "Clear")
                    }
                }
                IconButton(onClick = { showPicker = true }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.DateRange, contentDescription = pickerLabel)
                }
            }
        },
        singleLine = true,
        shape =
            androidx.compose.foundation.shape
                .RoundedCornerShape(16.dp),
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilterRowItem(
    row: FilterRow,
    onUpdate: (FilterRow) -> Unit,
    onRemove: () -> Unit,
    typeahead: suspend (String) -> List<TypeaheadProfile>,
) {
    var fieldMenuOpen by rememberSaveable { mutableStateOf(false) }
    val isHandleField = row.field == FilterField.AUTHORS || row.field == FilterField.MENTIONS
    val scope = rememberCoroutineScope()
    val currentTypeahead by rememberUpdatedState(typeahead)
    val typeaheadController = remember(scope) { HandleTypeaheadController(scope, { currentTypeahead(it) }) }
    val suggestions by typeaheadController.suggestions.collectAsStateWithLifecycle()
    var valueFocused by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Field selector
            Box {
                OutlinedButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = { fieldMenuOpen = true },
                    shape = androidx.compose.foundation.shape.CircleShape,
                ) {
                    Text(
                        row.field.name
                            .lowercase()
                            .replaceFirstChar { it.uppercase() },
                    )
                }
                DropdownMenu(
                    expanded = fieldMenuOpen,
                    onDismissRequest = { fieldMenuOpen = false },
                ) {
                    FilterField.entries.forEach { field ->
                        DropdownMenuItem(
                            text = { Text(field.name.lowercase().replaceFirstChar { it.uppercase() }) },
                            onClick = {
                                onUpdate(row.copy(field = field))
                                fieldMenuOpen = false
                            },
                        )
                    }
                }
            }

            // Mode toggle
            FilterChip(
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                selected = row.mode == FilterMode.INCLUDE,
                onClick = {
                    val nextMode = if (row.mode == FilterMode.INCLUDE) FilterMode.EXCLUDE else FilterMode.INCLUDE
                    onUpdate(row.copy(mode = nextMode))
                },
                shape = androidx.compose.foundation.shape.CircleShape,
                label = {
                    Text(
                        if (row.mode ==
                            FilterMode.INCLUDE
                        ) {
                            stringResource(R.string.search_include)
                        } else {
                            stringResource(R.string.search_exclude)
                        },
                    )
                },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Value text field, with handle suggestions for author/mention rows
            Box(modifier = Modifier.weight(1f)) {
                OutlinedTextField(
                    value = row.value,
                    onValueChange = {
                        onUpdate(row.copy(value = it))
                        if (isHandleField) typeaheadController.onQueryChange(it) else typeaheadController.clear()
                    },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .testTag("search_filter_value_${row.id}")
                            .onFocusChanged { valueFocused = it.isFocused },
                    singleLine = true,
                    shape =
                        androidx.compose.foundation.shape
                            .RoundedCornerShape(16.dp),
                    placeholder = {
                        Text(
                            if (isHandleField) stringResource(R.string.search_handle) else stringResource(R.string.search_value),
                        )
                    },
                )
                DropdownMenu(
                    expanded = isHandleField && valueFocused && suggestions.isNotEmpty(),
                    onDismissRequest = { typeaheadController.clear() },
                    properties = PopupProperties(focusable = false),
                ) {
                    suggestions.forEach { profile ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    profile.displayName?.takeIf { it.isNotBlank() }?.let {
                                        Text(it, style = MaterialTheme.typography.bodyMedium)
                                    }
                                    Text(
                                        "@${profile.handle}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            },
                            onClick = {
                                onUpdate(row.copy(value = profile.handle))
                                typeaheadController.clear()
                            },
                        )
                    }
                }
            }

            IconButton(onClick = onRemove, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Remove row")
            }
        }
    }
}
