package blue.catbird.ui.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdScreenScaffold
import blue.catbird.ui.components.CatbirdTextField
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.theme.CatbirdTheme
import coil.compose.AsyncImage

@Composable
fun EditProfileScreen(
    onNavigateBack: () -> Unit,
    viewModel: EditProfileViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    var showDiscardDialog by remember { mutableStateOf(false) }
    val spacing = CatbirdTheme.spacing

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is EditProfileEffect.SaveSuccess -> onNavigateBack()
                is EditProfileEffect.SaveError -> Unit
            }
        }
    }

    val avatarPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri -> uri?.let { viewModel.updateAvatarUri(it) } }

    val bannerPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri -> uri?.let { viewModel.updateBannerUri(it) } }

    val handleBack = {
        if (uiState.hasChanges) showDiscardDialog = true else onNavigateBack()
    }

    CatbirdScreenScaffold(
        title = "Edit Profile",
        onNavigateBack = handleBack,
        centerAlignedTopBar = false,
        contentMaxWidth = 960.dp,
        actions = {
            TextButton(
                onClick = { viewModel.save() },
                enabled = uiState.hasChanges && !uiState.isSaving,
            ) {
                if (uiState.isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Text("Save")
                }
            }
        },
    ) {
        if (uiState.isLoading) {
            LoadingView(message = "Loading profile…")
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.large, vertical = spacing.medium),
                verticalArrangement = Arrangement.spacedBy(spacing.large),
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = CatbirdTheme.elevation.level1,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(228.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .clickable { bannerPicker.launch("image/*") },
                            contentAlignment = Alignment.Center,
                        ) {
                            val bannerModel = uiState.newBannerUri ?: uiState.bannerUrl
                            if (bannerModel != null) {
                                AsyncImage(
                                    model = bannerModel,
                                    contentDescription = "Banner",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Surface(
                                    modifier = Modifier.fillMaxSize(),
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                ) {}
                            }
                            FilledTonalIconButton(onClick = { bannerPicker.launch("image/*") }) {
                                Icon(Icons.Default.CameraAlt, contentDescription = "Change banner")
                            }
                            if (uiState.newBannerUri != null) {
                                IconButton(
                                    onClick = { viewModel.updateBannerUri(null) },
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(spacing.small),
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Remove banner")
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = spacing.large, bottom = spacing.large)
                                .size(96.dp)
                                .clickable { avatarPicker.launch("image/*") },
                            contentAlignment = Alignment.Center,
                        ) {
                            val avatarModel = uiState.newAvatarUri?.toString() ?: uiState.avatarUrl
                            AvatarImage(
                                avatarUrl = avatarModel,
                                displayName = uiState.displayName,
                                size = 96.dp,
                            )
                            FilledTonalIconButton(
                                onClick = { avatarPicker.launch("image/*") },
                                modifier = Modifier
                                    .size(32.dp)
                                    .align(Alignment.BottomEnd)
                                    .clip(CircleShape),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CameraAlt,
                                    contentDescription = "Change avatar",
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }

                CatbirdTextField(
                    value = uiState.displayName,
                    onValueChange = { viewModel.updateDisplayName(it) },
                    label = { Text("Display name") },
                    placeholder = { Text("How should your name appear?") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                CatbirdTextField(
                    value = uiState.description,
                    onValueChange = { viewModel.updateDescription(it) },
                    label = { Text("Bio") },
                    placeholder = { Text("Tell people a bit about yourself") },
                    minLines = 4,
                    maxLines = 6,
                    supportingText = {
                        Text("${uiState.description.length}/256")
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                uiState.error?.let { error ->
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = spacing.small),
                    )
                }
            }
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text("Discard Changes?") },
            text = { Text("You have unsaved changes. Are you sure you want to go back?") },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardDialog = false
                    onNavigateBack()
                }) {
                    Text("Discard")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) {
                    Text("Keep Editing")
                }
            },
        )
    }
}
