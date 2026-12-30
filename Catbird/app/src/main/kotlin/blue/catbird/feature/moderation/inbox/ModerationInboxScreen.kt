package blue.catbird.feature.moderation.inbox

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.petrel.generated.ToolsOzoneInboxGetAccountStatusOutput
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.theme.titleMediumEmphasizedStyle
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.components.CatbirdErrorState
import blue.catbird.ui.components.SectionTabs
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Composable
fun ModerationInboxScreen(
    onNavigateBack: () -> Unit,
    onNavigateToProfile: (String) -> Unit,
    onNavigateToThread: (String) -> Unit,
    showBackButton: Boolean = true,
) {
    val model: ModerationInboxViewModel = hiltViewModel()
    val state by model.state.collectAsStateWithLifecycle()
    val overlay = state.overlay
    val back = if (overlay == null) onNavigateBack else model::dismiss
    BackHandler(enabled = overlay != null, onBack = model::dismiss)
    val holder = rememberSaveableStateHolder()
    Scaffold(
        topBar = {
            val title =
                when {
                    overlay == null -> R.string.inbox_title
                    overlay.target is InboxTarget.Subject -> R.string.inbox_subject_detail
                    overlay.target is InboxTarget.Report -> R.string.inbox_report_detail
                    else -> R.string.inbox_preferences
                }
            TopAppBar(
                title = { Text(stringResource(title), style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    if (showBackButton || overlay != null) {
                        IconButton(onClick = back, enabled = overlay?.saving != true, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.inbox_back))
                        }
                    }
                },
                actions = {
                    if (overlay == null) {
                        IconButton(onClick = model::refresh, enabled = !state.loading, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.Refresh, stringResource(R.string.inbox_refresh))
                        }
                        if (state.available) {
                            Spacer(Modifier.width(8.dp))
                            IconButton(onClick = { model.open(null) }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.Tune, stringResource(R.string.inbox_preferences))
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding(),
        ) {
            if (overlay != null) {
                InboxDetailContent(overlay, { model.open(overlay.target) }, model::setPreferences, model::appeal) { target ->
                    when (target) {
                        is InboxContextTarget.Profile -> onNavigateToProfile(target.did)
                        is InboxContextTarget.Post -> onNavigateToThread(target.uri.toString())
                    }
                }
            } else {
                val labels = InboxSection.entries.associateWith { stringResource(it.title) }
                SectionTabs(
                    tabs = InboxSection.entries,
                    selected = state.section,
                    label = labels::getValue,
                    onSelect = model::select,
                )
                holder.SaveableStateProvider(state.section.name) {
                    InboxList(state, model::open, model::more, model::refresh)
                }
            }
        }
    }
}

@Composable
internal fun InboxList(
    state: ModerationInboxState,
    open: (InboxTarget) -> Unit,
    more: () -> Unit,
    refresh: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        state.standing?.let { status ->
            item(key = "standing") {
                StandingBanner(status)
            }
        }
        items(state.items, key = { it.key }, contentType = { "moderation-row" }) { row ->
            val action = row.target
            ListItem(
                modifier =
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).then(
                        if (action == null) Modifier else Modifier.clickable { open(action) },
                    ),
                headlineContent = {
                    Text(
                        stringResource(row.title),
                        style = if (row.unread) titleMediumEmphasizedStyle() else MaterialTheme.typography.titleMedium,
                    )
                },
                supportingContent = {
                    Column {
                        row.description?.let { Text(stringResource(it)) }
                        Text(localizedDate(row.date), style = MaterialTheme.typography.labelMedium)
                    }
                },
                trailingContent =
                    if (row.unread) {
                        { Text(stringResource(R.string.inbox_unread), style = MaterialTheme.typography.labelSmall) }
                    } else {
                        null
                    },
            )
            HorizontalDivider()
        }
        item(key = "status") {
            when {
                state.loading -> LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
                state.error != null ->
                    CatbirdErrorState(
                        title = stringResource(R.string.inbox_read_error),
                        message = stringResource(state.error),
                        onRetry = if (state.failedLoadMore) more else refresh,
                    )
                state.items.isEmpty() -> CatbirdEmptyState(title = stringResource(state.section.empty), icon = Icons.Default.Inbox)
                state.cursor != null ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(onClick = more, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.inbox_more)) }
                    }
            }
        }
    }
}

@Composable
private fun StandingBanner(status: ToolsOzoneInboxGetAccountStatusOutput) {
    val standing =
        when (status.standing) {
            "good" -> R.string.inbox_good
            "warning" -> R.string.inbox_warning
            "atRisk" -> R.string.inbox_at_risk
            else -> R.string.inbox_standing
        }
    val enforcement = status.enforcement
    if (status.standing != "good" || (enforcement != null && enforcement.state != "none")) {
        ListItem(
            headlineContent = { Text(stringResource(standing), modifier = Modifier.semantics { heading() }) },
            supportingContent = {
                Column {
                    enforcement?.let { Text(stringResource(enforcementLabel(it.state))) }
                    (status.expiresAt ?: enforcement?.expiresAt)?.let {
                        Text(stringResource(R.string.inbox_expires, localizedDate(it.value)))
                    }
                }
            },
        )
    }
}

// AT Protocol timestamps can carry more than Java Time's nine fractional digits.
internal fun localizedDate(raw: String): String {
    val trimmed = extraFractionDigits.replaceFirst(raw, "$1")
    val moment = runCatching { OffsetDateTime.parse(trimmed).toInstant() }.getOrNull() ?: return raw
    return DateTimeFormatter
        .ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(Locale.getDefault())
        .withZone(ZoneId.systemDefault())
        .format(moment)
}

private val extraFractionDigits = Regex("""(\.\d{9})\d+""")
