package blue.catbird.feature.composer.drafts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import blue.catbird.R

@Composable
internal fun IncompleteDraftDialog(
    hasText: Boolean,
    onCopy: () -> Unit,
    onCancel: () -> Unit,
) {
    Dialog(onDismissRequest = onCancel) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.incomplete_draft_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(if (hasText) R.string.incomplete_draft_message else R.string.incomplete_draft_empty),
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                )
                val action = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                if (hasText) {
                    Button(onClick = onCopy, modifier = action) {
                        Text(stringResource(R.string.incomplete_draft_copy), textAlign = TextAlign.Center)
                    }
                }
                TextButton(onClick = onCancel, modifier = action) {
                    Text(stringResource(R.string.incomplete_draft_cancel))
                }
            }
        }
    }
}
