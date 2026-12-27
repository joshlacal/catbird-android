package blue.catbird.feature.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditGroupInfoSheet(
    currentTitle: String,
    currentDescription: String,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (newTitle: String, newDescription: String) -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
) {
    var title by rememberSaveable { mutableStateOf(currentTitle) }
    var description by rememberSaveable { mutableStateOf(currentDescription) }

    val hasChanges = title.trim() != currentTitle.trim() || description.trim() != currentDescription.trim()
    val isValid = title.trim().isNotEmpty()

    CatbirdModalBottomSheet(
        onDismissRequest = { if (!isSaving) onDismiss() },
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 32.dp),
        ) {
            Text(
                text = stringResource(R.string.chat_edit_group_info),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            Text(
                text = stringResource(R.string.chat_update_the_group_title_and_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 16.dp),
            )

            OutlinedTextField(
                value = title,
                onValueChange = { if (it.length <= 128) title = it },
                label = { Text(stringResource(R.string.chat_group_title)) },
                placeholder = { Text(stringResource(R.string.chat_enter_group_name)) },
                singleLine = true,
                enabled = !isSaving,
                shape = RoundedCornerShape(16.dp),
                supportingText = { Text("${title.length}/128") },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = description,
                onValueChange = { if (it.length <= 512) description = it },
                label = { Text(stringResource(R.string.starter_packs_wizard_desc_label)) },
                placeholder = { Text(stringResource(R.string.chat_describe_the_purpose_of_this_group)) },
                minLines = 3,
                maxLines = 5,
                enabled = !isSaving,
                shape = RoundedCornerShape(16.dp),
                supportingText = { Text("${description.length}/512") },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(24.dp))

            FilledTonalButton(
                onClick = { onSave(title.trim(), description.trim()) },
                enabled = hasChanges && isValid && !isSaving,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Text(stringResource(R.string.lists_save_changes))
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = onDismiss,
                enabled = !isSaving,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    }
}
