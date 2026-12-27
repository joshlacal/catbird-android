package blue.catbird.feature.composer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.domain.model.MAX_POST_LANGUAGES
import blue.catbird.domain.model.postLanguageTags
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import java.text.Collator
import java.util.Locale

private data class LanguageOption(
    val code: String,
    val name: String,
    val nativeName: String,
) {
    val label: String get() = "$name ($code)"

    fun matches(query: String): Boolean = listOf(code, name, nativeName).any { it.contains(query, ignoreCase = true) }
}

private fun languageOption(
    code: String,
    locale: Locale,
): LanguageOption {
    val language = Locale.forLanguageTag(code)
    val name = language.getDisplayName(locale).ifBlank { code }
    val nativeName = language.getDisplayName(language).ifBlank { name }
    return LanguageOption(code, name, nativeName)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LanguageSheet(
    current: List<String>,
    history: List<String>,
    onSave: (List<String>, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        PostLanguagePicker(current, history, onSave, onDismiss)
    }
}

@Composable
internal fun PostLanguagePicker(
    current: List<String>,
    history: List<String>,
    onSave: (List<String>, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf(postLanguageTags(current)) }
    var useAsDefault by rememberSaveable { mutableStateOf(false) }
    val recent = remember(history) { history.map { postLanguageTags(listOf(it)) }.filter { it.isNotEmpty() }.distinct() }
    val options =
        remember(locale, recent, current, selected) {
            val collator = Collator.getInstance(locale)
            val tags =
                Locale
                    .getISOLanguages()
                    .map { Locale.forLanguageTag(it).toLanguageTag() }
                    .filter { tag ->
                        tag.isNotBlank() &&
                            tag != "und" &&
                            Locale.forLanguageTag(tag).getDisplayName(locale).isNotBlank()
                    }
            (tags + recent.flatten() + postLanguageTags(current) + selected)
                .distinct()
                .map { languageOption(it, locale) }
                .sortedWith { a, b -> collator.compare(a.name, b.name) }
        }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.95f)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .testTag("language-picker"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Close, stringResource(R.string.post_language_cancel))
            }
            Text(
                text = stringResource(R.string.post_language_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            FilledIconButton(
                onClick = { onSave(selected, useAsDefault && selected.isNotEmpty()) },
                modifier = Modifier.size(48.dp),
            ) {
                Icon(Icons.Default.Check, stringResource(R.string.post_language_save))
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            label = { Text(stringResource(R.string.post_language_search)) },
            modifier = Modifier.fillMaxWidth().testTag("language-search"),
            trailingIcon =
                if (query.isEmpty()) {
                    null
                } else {
                    {
                        IconButton(onClick = { query = "" }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.Close, stringResource(R.string.post_language_clear))
                        }
                    }
                },
        )
        LanguageChoices(
            selected = selected,
            options = options,
            recent = recent,
            query = query.trim(),
            useAsDefault = useAsDefault,
            onDefault = { useAsDefault = it },
            onChange = { selected = it },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun LanguageChoices(
    selected: List<String>,
    options: List<LanguageOption>,
    recent: List<List<String>>,
    query: String,
    useAsDefault: Boolean,
    onDefault: (Boolean) -> Unit,
    onChange: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    val state = rememberLazyListState()
    val full = selected.size == MAX_POST_LANGUAGES
    val searching = query.isNotEmpty()
    val frequent =
        remember(recent) {
            (recent.flatten() + listOf("en", "es", "pt", "ja", "de", "fr")).distinct()
        }
    val results =
        remember(query, options, selected, frequent) {
            if (searching) {
                options.filter { it.matches(query) }
            } else {
                options
                    .filter { it.code !in selected }
                    .sortedBy { frequent.indexOf(it.code).takeIf { rank -> rank >= 0 } ?: Int.MAX_VALUE }
            }
        }
    LaunchedEffect(query) { state.scrollToItem(0) }
    LazyColumn(
        modifier = modifier.fillMaxWidth().testTag("language-choices"),
        state = state,
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "count") {
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(
                    text =
                        if (selected.isEmpty()) {
                            stringResource(R.string.post_language_none)
                        } else {
                            stringResource(R.string.post_language_status, selected.size, MAX_POST_LANGUAGES)
                        },
                    style = MaterialTheme.typography.titleSmall,
                )
                if (full) Text(stringResource(R.string.post_language_limit), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (!searching) {
            items(selected, key = { it }) { code ->
                val language = options.firstOrNull { it.code == code } ?: languageOption(code, locale)
                LanguageToggle(language.label, true, "lang-$code", onChanged = { onChange(selected - code) })
            }
            if (selected.isNotEmpty()) {
                item(key = "default") {
                    LanguageToggle(
                        label = stringResource(R.string.post_language_default),
                        checked = useAsDefault,
                        tag = "language-default",
                        detail = stringResource(R.string.post_language_scope),
                        onChanged = onDefault,
                    )
                }
            }
            val previous = recent.filter { it != selected && it.size > 1 }
            if (previous.isNotEmpty()) {
                item { Text(stringResource(R.string.post_language_recent), style = MaterialTheme.typography.titleSmall) }
                items(previous) { codes ->
                    Surface(
                        onClick = { onChange(codes) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("recent-${codes.joinToString()}"),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        val recentLabel =
                            codes.joinToString { code ->
                                (options.firstOrNull { it.code == code } ?: languageOption(code, locale)).name
                            }
                        Text(recentLabel, Modifier.padding(12.dp))
                    }
                }
            }
            item { Text(stringResource(R.string.post_language_all), style = MaterialTheme.typography.titleSmall) }
        }
        if (results.isEmpty()) item { Text(stringResource(R.string.post_language_empty), style = MaterialTheme.typography.bodyMedium) }
        items(results, key = { it.code }) { option ->
            val checked = option.code in selected
            LanguageToggle(
                label = option.label,
                checked = checked,
                tag = "lang-${option.code}",
                enabled = checked || !full,
                detail = option.nativeName.takeUnless { it.equals(option.name, ignoreCase = true) },
                onChanged = { onChange(if (checked) selected - option.code else selected + option.code) },
            )
        }
    }
}

@Composable
private fun LanguageToggle(
    label: String,
    checked: Boolean,
    tag: String,
    enabled: Boolean = true,
    detail: String? = null,
    onChanged: (Boolean) -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (checked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (checked) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        contentColor =
            when {
                !enabled -> MaterialTheme.colorScheme.onSurfaceVariant
                checked -> MaterialTheme.colorScheme.onSecondaryContainer
                else -> MaterialTheme.colorScheme.onSurface
            },
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag(tag)
                    .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChanged)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = checked, enabled = enabled, onCheckedChange = null)
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyLarge)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
