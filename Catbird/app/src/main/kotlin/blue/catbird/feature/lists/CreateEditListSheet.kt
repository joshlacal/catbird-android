package blue.catbird.feature.lists

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListPurpose
import blue.catbird.ui.adaptive.AdaptiveDimensions
import blue.catbird.ui.adaptive.adaptiveSheetWidth
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateEditListSheet(
    onDismiss: () -> Unit,
    onSubmit: (name: String, purpose: ListPurpose, description: String?, avatarBytes: ByteArray?, clearAvatar: Boolean) -> Unit,
    initialList: AppList? = null,
    fixedPurpose: ListPurpose? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState()

    var name by rememberSaveable { mutableStateOf(initialList?.name ?: "") }
    var description by rememberSaveable { mutableStateOf(initialList?.description ?: "") }
    var purpose by remember {
        mutableStateOf(fixedPurpose ?: initialList?.purpose ?: ListPurpose.CURATE_LIST)
    }

    var selectedImageUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var selectedImageBytes by remember { mutableStateOf<ByteArray?>(null) }
    var clearAvatar by rememberSaveable { mutableStateOf(false) }

    val photoPickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.GetContent(),
        ) { uri: Uri? ->
            if (uri != null) {
                selectedImageUri = uri
                clearAvatar = false
                scope.launch {
                    withContext(Dispatchers.IO) {
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        selectedImageBytes = bytes
                    }
                }
            }
        }

    val nameError = name.length > 64
    val descriptionError = description.length > 300
    val isValid = name.isNotBlank() && !nameError && !descriptionError

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = AdaptiveDimensions.MaxSheetWidth,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = modifier,
    ) {
        Column(
            modifier =
                Modifier
                    .adaptiveSheetWidth()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = if (initialList != null) "Edit List" else "New List",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )

            // Avatar picker row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { photoPickerLauncher.launch("image/*") },
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        selectedImageUri != null -> {
                            AsyncImage(
                                model = selectedImageUri,
                                contentDescription = "List Avatar",
                                modifier = Modifier.size(64.dp),
                                contentScale = ContentScale.Crop,
                            )
                        }
                        initialList?.avatarUrl != null && !clearAvatar -> {
                            AsyncImage(
                                model = initialList.avatarUrl,
                                contentDescription = "List Avatar",
                                modifier = Modifier.size(64.dp),
                                contentScale = ContentScale.Crop,
                            )
                        }
                        else -> {
                            Surface(
                                modifier = Modifier.size(64.dp),
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AddAPhoto,
                                    contentDescription = "Add Avatar",
                                    modifier = Modifier.padding(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                Column {
                    TextButton(
                        onClick = { photoPickerLauncher.launch("image/*") },
                        shape = CircleShape,
                    ) {
                        Text(
                            if (selectedImageUri != null ||
                                (initialList?.avatarUrl != null && !clearAvatar)
                            ) {
                                "Change Avatar"
                            } else {
                                "Add Avatar"
                            },
                        )
                    }
                    if (selectedImageUri != null || (initialList?.avatarUrl != null && !clearAvatar)) {
                        TextButton(
                            onClick = {
                                selectedImageUri = null
                                selectedImageBytes = null
                                clearAvatar = true
                            },
                            shape = CircleShape,
                        ) {
                            Text("Remove Avatar", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 64) name = it },
                label = { Text("Name") },
                placeholder = { Text("e.g. Android Developers") },
                shape = RoundedCornerShape(16.dp),
                isError = nameError || (name.isBlank() && name.isNotEmpty()),
                supportingText = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(if (name.isBlank()) "Required" else "")
                        Text("${name.length}/64")
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = description,
                onValueChange = { if (it.length <= 300) description = it },
                label = { Text("Description") },
                placeholder = { Text("What is this list about?") },
                shape = RoundedCornerShape(16.dp),
                isError = descriptionError,
                supportingText = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Text("${description.length}/300")
                    }
                },
                minLines = 3,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth(),
            )

            // Purpose is fixed by entry point and immutable on edit
            if (initialList == null && fixedPurpose == null) {
                Text(
                    text = "Purpose",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Column(modifier = Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(ListPurpose.CURATE_LIST, ListPurpose.MOD_LIST).forEach { p ->
                        val isSelected = purpose == p
                        val containerColor =
                            if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            }
                        val borderColor =
                            if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            }

                        Surface(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .selectable(selected = isSelected, role = Role.RadioButton) { purpose = p },
                            shape = RoundedCornerShape(18.dp),
                            color = containerColor,
                            border = BorderStroke(1.dp, borderColor),
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = null,
                                )
                                Column {
                                    Text(
                                        text = p.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text =
                                            when (p) {
                                                ListPurpose.CURATE_LIST -> "A shareable set of accounts you want to browse together."
                                                ListPurpose.MOD_LIST -> "A list for moderation, mute, or block safety workflows."
                                                ListPurpose.REFERENCE_LIST -> "A reference list."
                                            },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                        onSubmit(
                            name.trim(),
                            purpose,
                            description.trim().takeIf { it.isNotEmpty() },
                            selectedImageBytes,
                            clearAvatar,
                        )
                    }
                },
                enabled = isValid,
                shape = CircleShape,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.padding(end = 8.dp),
                )
                Text(if (initialList != null) "Save Changes" else "Create List")
            }
        }
    }
}
