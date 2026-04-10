package blue.catbird.ui.conversation.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdButtonStyle
import blue.catbird.ui.components.CatbirdTextField
import blue.catbird.ui.theme.CatbirdTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditGroupInfoSheet(
    currentTitle: String,
    currentDescription: String?,
    isSaving: Boolean,
    sheetState: SheetState,
    onDismiss: () -> Unit,
    onSave: (title: String?, description: String?) -> Unit,
) {
    var title by remember { mutableStateOf(currentTitle) }
    var description by remember { mutableStateOf(currentDescription ?: "") }
    val spacing = CatbirdTheme.spacing

    val hasChanges = title != currentTitle || description != (currentDescription ?: "")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.xxLarge)
                .padding(bottom = spacing.xxxLarge),
        ) {
            Text(
                text = "Edit Group Info",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = spacing.small),
            )
            Text(
                text = "Update the title and description shown to everyone in this conversation.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = spacing.large),
            )

            CatbirdTextField(
                value = title,
                onValueChange = { if (it.length <= 128) title = it },
                label = { Text("Title") },
                placeholder = { Text("Give this group a clear name") },
                singleLine = true,
                supportingText = { Text("${title.length}/128") },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(spacing.large))

            CatbirdTextField(
                value = description,
                onValueChange = { if (it.length <= 512) description = it },
                label = { Text("Description") },
                placeholder = { Text("Share the purpose, topic, or guidelines") },
                minLines = 3,
                maxLines = 5,
                supportingText = { Text("${description.length}/512") },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(spacing.xxLarge))

            CatbirdButton(
                text = if (isSaving) "Saving…" else "Save changes",
                onClick = {
                    onSave(
                        if (title != currentTitle) title else null,
                        if (description != (currentDescription ?: "")) description else null,
                    )
                },
                enabled = hasChanges && !isSaving,
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = if (isSaving) {
                    {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                } else {
                    null
                },
            )

            Spacer(modifier = Modifier.height(spacing.medium))

            CatbirdButton(
                text = "Cancel",
                onClick = onDismiss,
                style = CatbirdButtonStyle.Text,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}
