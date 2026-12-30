package blue.catbird.feature.lists

import android.content.ContentResolver
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListPurpose
import blue.catbird.services.media.ImageCompressor
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import blue.catbird.ui.adaptive.adaptiveSheetWidth
import blue.catbird.ui.components.IdentityImagePreset
import blue.catbird.ui.components.deleteManagedIdentityImageCacheFile
import blue.catbird.ui.components.rememberIdentityImagePicker
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

internal const val LIST_AVATAR_MAX_DIMENSION_PX = 512
internal const val LIST_AVATAR_MAX_BYTES = 900 * 1024

internal suspend fun compressListAvatarUri(
    contentResolver: ContentResolver,
    uri: Uri,
): Result<ByteArray> =
    withContext(Dispatchers.IO) {
        runCatching {
            ImageCompressor
                .compressUriSync(
                    contentResolver = contentResolver,
                    uri = uri,
                    maxDimension = LIST_AVATAR_MAX_DIMENSION_PX,
                    maxBytes = LIST_AVATAR_MAX_BYTES,
                ).bytes
        }.onFailure { if (it is CancellationException) throw it }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateEditListSheet(
    onDismiss: () -> Unit,
    onSubmit: (name: String, purpose: ListPurpose, description: String?, avatarBytes: ByteArray?, clearAvatar: Boolean) -> Unit,
    initialList: AppList? = null,
    fixedPurpose: ListPurpose? = null,
    modifier: Modifier = Modifier,
    compressAvatar: (suspend (Uri) -> Result<ByteArray>)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val snackbarHostState = remember { SnackbarHostState() }

    var name by rememberSaveable { mutableStateOf(initialList?.name ?: "") }
    var description by rememberSaveable { mutableStateOf(initialList?.description ?: "") }
    var purpose by remember {
        mutableStateOf(fixedPurpose ?: initialList?.purpose ?: ListPurpose.CURATE_LIST)
    }

    var selectedImageUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var selectedImageBytes by remember { mutableStateOf<ByteArray?>(null) }
    var clearAvatar by rememberSaveable { mutableStateOf(false) }
    var isCompressingAvatar by remember { mutableStateOf(false) }
    var avatarCompressionJob by remember { mutableStateOf<Job?>(null) }
    var avatarCompressionToken by remember { mutableIntStateOf(0) }

    fun cancelAvatarCompression() {
        avatarCompressionToken++
        avatarCompressionJob?.cancel()
        avatarCompressionJob = null
        isCompressingAvatar = false
    }

    fun startAvatarCompression(uri: Uri) {
        val requestToken = ++avatarCompressionToken
        avatarCompressionJob?.cancel()
        selectedImageUri = uri
        selectedImageBytes = null
        clearAvatar = false
        isCompressingAvatar = true
        avatarCompressionJob =
            scope.launch {
                val result =
                    runCatching {
                        (
                            compressAvatar?.invoke(uri)
                                ?: compressListAvatarUri(context.contentResolver, uri)
                        ).getOrThrow()
                    }.onFailure { if (it is CancellationException) throw it }
                if (avatarCompressionToken != requestToken) return@launch
                result
                    .onSuccess { bytes ->
                        selectedImageBytes = bytes
                    }.onFailure { error ->
                        Timber.w(error, "Failed to compress list avatar from %s", uri)
                        deleteManagedIdentityImageCacheFile(context, uri)
                        selectedImageUri = null
                        selectedImageBytes = null
                    }
                isCompressingAvatar = false
            }
    }

    LaunchedEffect(selectedImageUri) {
        val uri = selectedImageUri
        if (uri != null && selectedImageBytes == null && avatarCompressionJob == null) {
            startAvatarCompression(uri)
        }
    }

    val identityImagePicker =
        rememberIdentityImagePicker(
            onImageCropped = { _, uri ->
                val previous = selectedImageUri
                startAvatarCompression(uri)
                if (previous != uri) {
                    deleteManagedIdentityImageCacheFile(context, previous)
                }
            },
            onImageRemoved = {
                cancelAvatarCompression()
                deleteManagedIdentityImageCacheFile(context, selectedImageUri)
                selectedImageUri = null
                selectedImageBytes = null
                clearAvatar = true
            },
            onError = { message ->
                scope.launch { snackbarHostState.showSnackbar(message) }
            },
        )

    val hasAvatar = selectedImageUri != null || (initialList?.avatarUrl != null && !clearAvatar)
    val nameError = name.length > 64
    val descriptionError = description.length > 300
    val isValid = name.isNotBlank() && !nameError && !descriptionError && !isCompressingAvatar

    CatbirdModalBottomSheet(
        onDismissRequest = {
            cancelAvatarCompression()
            deleteManagedIdentityImageCacheFile(context, selectedImageUri)
            onDismiss()
        },
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = modifier,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier =
                    Modifier
                        .adaptiveSheetWidth()
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = stringResource(if (initialList != null) R.string.lists_edit_list else R.string.lists_new_list),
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
                                .clickable {
                                    identityImagePicker.open(
                                        preset = IdentityImagePreset.LIST_AVATAR,
                                        hasExistingImage = hasAvatar,
                                    )
                                },
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            selectedImageUri != null -> {
                                AsyncImage(
                                    model = selectedImageUri,
                                    contentDescription = stringResource(R.string.lists_avatar_cd),
                                    modifier = Modifier.size(64.dp),
                                    contentScale = ContentScale.Crop,
                                )
                            }
                            initialList?.avatarUrl != null && !clearAvatar -> {
                                AsyncImage(
                                    model = initialList.avatarUrl,
                                    contentDescription = stringResource(R.string.lists_avatar_cd),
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
                                        contentDescription = stringResource(R.string.lists_add_avatar),
                                        modifier = Modifier.padding(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    Column {
                        TextButton(
                            onClick = {
                                identityImagePicker.open(
                                    preset = IdentityImagePreset.LIST_AVATAR,
                                    hasExistingImage = hasAvatar,
                                )
                            },
                            shape = CircleShape,
                        ) {
                            Text(
                                stringResource(
                                    if (hasAvatar) {
                                        R.string.lists_change_avatar
                                    } else {
                                        R.string.lists_add_avatar
                                    },
                                ),
                            )
                        }
                        if (hasAvatar) {
                            TextButton(
                                onClick = {
                                    cancelAvatarCompression()
                                    deleteManagedIdentityImageCacheFile(context, selectedImageUri)
                                    selectedImageUri = null
                                    selectedImageBytes = null
                                    clearAvatar = true
                                },
                                shape = CircleShape,
                            ) {
                                Text(stringResource(R.string.lists_remove_avatar), color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 64) name = it },
                    label = { Text(stringResource(R.string.common_name)) },
                    placeholder = { Text(stringResource(R.string.lists_name_placeholder)) },
                    shape = RoundedCornerShape(16.dp),
                    isError = nameError || (name.isBlank() && name.isNotEmpty()),
                    supportingText = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(if (name.isBlank()) stringResource(R.string.common_required) else "")
                            Text("${name.length}/64")
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = description,
                    onValueChange = { if (it.length <= 300) description = it },
                    label = { Text(stringResource(R.string.common_description)) },
                    placeholder = { Text(stringResource(R.string.lists_description_placeholder)) },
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
                        text = stringResource(R.string.lists_purpose_label),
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
                                                stringResource(
                                                    when (p) {
                                                        ListPurpose.CURATE_LIST -> R.string.lists_purpose_curate_desc
                                                        ListPurpose.MOD_LIST -> R.string.lists_purpose_mod_desc
                                                        ListPurpose.REFERENCE_LIST -> R.string.lists_purpose_reference_desc
                                                    },
                                                ),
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
                            val bytes = selectedImageBytes
                            deleteManagedIdentityImageCacheFile(context, selectedImageUri)
                            onSubmit(
                                name.trim(),
                                purpose,
                                description.trim().takeIf { it.isNotEmpty() },
                                bytes,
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
                    Text(stringResource(if (initialList != null) R.string.lists_save_changes else R.string.lists_create_list))
                }
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .imePadding(),
            )
        }
    }
}
