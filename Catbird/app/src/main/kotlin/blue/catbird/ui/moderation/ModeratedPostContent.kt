package blue.catbird.ui.moderation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.services.moderation.ModerationUi

/** Keep concealed content out of composition, including player startup and accessibility text. */
@Composable
internal fun ModeratedPostContent(
    uri: String,
    decision: ModerationUi?,
    content: @Composable () -> Unit,
) {
    if (decision == null) {
        content()
        return
    }

    var revealed by remember(uri, decision) { mutableStateOf(false) }
    val concealed = decision.filter || (decision.blur && (decision.noOverride || !revealed))
    if (concealed) {
        val description = ModerationCauseStrings.describe(decision.primaryCause)
        Surface(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(description.name, style = MaterialTheme.typography.titleSmall)
                Text(description.description, style = MaterialTheme.typography.bodyMedium)
                if (!decision.noOverride && !decision.filter) {
                    OutlinedButton(onClick = { revealed = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.post_moderation_reveal))
                    }
                }
            }
        }
    } else if (decision.alert || decision.inform) {
        Column {
            PostAlerts(causes = listOfNotNull(decision.primaryCause))
            content()
        }
    } else {
        content()
    }
}
