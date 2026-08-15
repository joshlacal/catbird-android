package blue.catbird.feature.lists

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListPurpose

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateEditListSheet(
    onDismiss: () -> Unit,
    onSubmit: (name: String, purpose: ListPurpose, description: String?) -> Unit,
    initialList: AppList? = null,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState()
    var name by remember { mutableStateOf(initialList?.name ?: "") }
    var description by remember { mutableStateOf(initialList?.description ?: "") }
    var purpose by remember { mutableStateOf(initialList?.purpose ?: ListPurpose.CURATE_LIST) }

    val nameError = name.length > 64
    val descriptionError = description.length > 300
    val isValid = name.isNotBlank() && !nameError && !descriptionError

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = if (initialList != null) "Edit List" else "New List",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 100) name = it },
                label = { Text("Name") },
                placeholder = { Text("e.g. Android Developers") },
                isError = nameError || (name.isBlank() && name.isNotEmpty()),
                supportingText = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(if (name.isBlank()) "Required" else "")
                        Text("${name.length}/64")
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = description,
                onValueChange = { if (it.length <= 500) description = it },
                label = { Text("Description") },
                placeholder = { Text("What is this list about?") },
                isError = descriptionError,
                supportingText = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Text("${description.length}/300")
                    }
                },
                minLines = 3,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth()
            )

            if (initialList == null) {
                Text(
                    text = "Purpose",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ListPurpose.entries.forEach { p ->
                        val isSelected = purpose == p
                        val containerColor = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        }
                        val borderColor = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { purpose = p },
                            shape = MaterialTheme.shapes.large,
                            color = containerColor,
                            border = BorderStroke(1.dp, borderColor)
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { purpose = p }
                                )
                                Column {
                                    Text(
                                        text = p.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = when (p) {
                                            ListPurpose.CURATE_LIST -> "A shareable set of accounts you want to browse together."
                                            ListPurpose.MOD_LIST -> "A private list for moderation and safety workflows."
                                            ListPurpose.REFERENCE_LIST -> "A reusable index of accounts for future discovery."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Button(
                onClick = {
                    if (isValid) {
                        onSubmit(name.trim(), purpose, description.trim().takeIf { it.isNotEmpty() })
                    }
                },
                enabled = isValid,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Text(if (initialList != null) "Save Changes" else "Create List")
            }
        }
    }
}
