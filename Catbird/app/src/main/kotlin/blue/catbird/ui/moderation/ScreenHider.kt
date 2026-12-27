package blue.catbird.ui.moderation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.services.moderation.ModerationCause
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.ui.components.CatbirdTopAppBar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenHider(
    modui: ModerationUi?,
    onBack: () -> Unit,
    screenDescription: String = "this account",
    onShowDetails: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    if (modui == null || (!modui.filter && !modui.blur)) {
        content()
        return
    }

    var isRevealed by rememberSaveable { mutableStateOf(false) }
    if (isRevealed) {
        content()
        return
    }

    val cause = modui.primaryCause
    val desc = ModerationCauseStrings.describe(cause)
    val isNoUnauth = (cause as? ModerationCause.Label)?.label == "!no-unauthenticated"
    val title = if (isNoUnauth) "Sign-in Required" else "Content Warning"

    Scaffold(
        topBar = {
            CatbirdTopAppBar(
                title = title,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(24.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.thread_mod_has_been_flagged, screenDescription, desc.name),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = desc.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
                TextButton(onClick = onShowDetails) {
                    Text(stringResource(R.string.thread_mod_learn_more))
                }
                Spacer(modifier = Modifier.height(24.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(onClick = onBack) {
                        Text(stringResource(R.string.common_go_back))
                    }
                    if (!modui.noOverride) {
                        OutlinedButton(onClick = { isRevealed = true }) {
                            Text(stringResource(R.string.lists_show_anyway))
                        }
                    }
                }
            }
        }
    }
}
