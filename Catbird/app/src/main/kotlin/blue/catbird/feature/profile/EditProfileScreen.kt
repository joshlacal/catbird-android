package blue.catbird.feature.profile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.components.IdentityImagePreset
import blue.catbird.ui.components.MediaOverlayIconBadge
import blue.catbird.ui.components.MediaOverlayIconButton
import blue.catbird.ui.components.rememberIdentityImagePicker
import blue.catbird.ui.insets.CatbirdWindowInsets
import blue.catbird.ui.insets.nestedScaffoldImePadding
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditProfileScreen(
    onBack: () -> Unit,
    viewModel: EditProfileViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showDiscardDialog by remember { mutableStateOf(false) }

    val identityImagePicker =
        rememberIdentityImagePicker(
            onImageCropped = { preset, uri ->
                when (preset) {
                    IdentityImagePreset.USER_AVATAR -> viewModel.onAvatarSelected(uri)
                    IdentityImagePreset.PROFILE_BANNER -> viewModel.onBannerSelected(uri)
                    IdentityImagePreset.LIST_AVATAR -> Unit
                }
            },
            onImageRemoved = { preset ->
                when (preset) {
                    IdentityImagePreset.USER_AVATAR -> viewModel.clearAvatar()
                    IdentityImagePreset.PROFILE_BANNER -> viewModel.clearBanner()
                    IdentityImagePreset.LIST_AVATAR -> Unit
                }
            },
            onError = { message ->
                scope.launch { snackbarHostState.showSnackbar(message) }
            },
        )

    LaunchedEffect(state.error) {
        state.error?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearError()
        }
    }

    LaunchedEffect(state.saveSuccess) {
        if (state.saveSuccess) {
            onBack()
        }
    }

    BackHandler(enabled = state.hasUnsavedChanges) {
        showDiscardDialog = true
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text(stringResource(R.string.photo_import_exit)) },
            text = { Text(stringResource(R.string.profile_you_have_unsaved_changes_are_you)) },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardDialog = false
                    onBack()
                }) {
                    Text(stringResource(R.string.photo_import_discard))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    Scaffold(
        modifier = Modifier.nestedScaffoldImePadding(),
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
                title = { Text(stringResource(R.string.profile_edit_profile), style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (state.hasUnsavedChanges) {
                                showDiscardDialog = true
                            } else {
                                onBack()
                            }
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (state.isSaving) {
                        CircularProgressIndicator(
                            modifier =
                                Modifier
                                    .padding(horizontal = 16.dp)
                                    .size(24.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Button(
                            onClick = { viewModel.saveProfile() },
                            enabled = state.canSave,
                            shape = CircleShape,
                            contentPadding =
                                androidx.compose.foundation.layout
                                    .PaddingValues(horizontal = 18.dp, vertical = 6.dp),
                            modifier =
                                Modifier
                                    .padding(end = 8.dp)
                                    .height(36.dp),
                        ) {
                            Text(stringResource(R.string.common_save), fontWeight = FontWeight.SemiBold)
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (state.isLoading) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .consumeWindowInsets(padding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .consumeWindowInsets(padding)
                        .imePadding()
                        .verticalScroll(rememberScrollState()),
            ) {
                // Banner + Avatar container (matching ProfileScreen header style)
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(220.dp), // extra height to account for avatar overlap
                ) {
                    // Banner area
                    val bannerModel = if (state.bannerCleared) null else (state.bannerUri ?: state.bannerUrl)
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(180.dp)
                                .clickable {
                                    identityImagePicker.open(
                                        preset = IdentityImagePreset.PROFILE_BANNER,
                                        hasExistingImage = bannerModel != null,
                                    )
                                },
                    ) {
                        if (bannerModel != null) {
                            AsyncImage(
                                model = bannerModel,
                                contentDescription = "Profile banner",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.linearGradient(
                                                colors =
                                                    listOf(
                                                        MaterialTheme.colorScheme.primaryContainer,
                                                        MaterialTheme.colorScheme.secondaryContainer,
                                                    ),
                                            ),
                                        ),
                            )
                        }

                        // Edit / Camera overlay on banner
                        MediaOverlayIconBadge(
                            imageVector = Icons.Default.Edit,
                            contentDescription = "Edit banner",
                            badgeSize = 48.dp,
                            iconSize = 24.dp,
                            modifier = Modifier.align(Alignment.Center),
                        )

                        // Clear banner button
                        if (bannerModel != null) {
                            MediaOverlayIconButton(
                                onClick = { viewModel.clearBanner() },
                                imageVector = Icons.Default.Close,
                                contentDescription = "Clear banner",
                                modifier =
                                    Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(8.dp),
                            )
                        }
                    }

                    // Avatar overlapping banner bottom
                    val avatarModel = if (state.avatarCleared) null else (state.avatarUri ?: state.avatarUrl)
                    Box(
                        modifier =
                            Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = 16.dp)
                                .offset(y = 8.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(88.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surface)
                                    .border(3.dp, MaterialTheme.colorScheme.surface, CircleShape)
                                    .clickable {
                                        identityImagePicker.open(
                                            preset = IdentityImagePreset.USER_AVATAR,
                                            hasExistingImage = avatarModel != null,
                                        )
                                    },
                        ) {
                            if (avatarModel != null) {
                                AsyncImage(
                                    model = avatarModel,
                                    contentDescription = "Profile avatar",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            } else {
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxSize()
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = state.displayName.firstOrNull()?.uppercase() ?: "?",
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }

                            // Edit overlay on avatar
                            MediaOverlayIconBadge(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "Edit avatar",
                                badgeSize = 40.dp,
                                iconSize = 20.dp,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }

                        // Clear avatar button
                        if (avatarModel != null) {
                            MediaOverlayIconButton(
                                onClick = { viewModel.clearAvatar() },
                                imageVector = Icons.Default.Close,
                                contentDescription = "Clear avatar",
                                visualSize = 32.dp,
                                iconSize = 18.dp,
                                modifier =
                                    Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 12.dp, y = (-12).dp),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                // Text fields
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (state.showVerificationLossWarning) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors =
                                CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                ),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.profile_you_are_verified_you_will_lose),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = state.displayName,
                        onValueChange = { viewModel.onDisplayNameChanged(it) },
                        label = { Text(stringResource(R.string.profile_display_name)) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        isError = state.isDisplayNameOverLimit,
                        modifier = Modifier.fillMaxWidth(),
                        supportingText = {
                            Text(
                                text = "${state.displayNameGraphemes}/64",
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.End,
                                color =
                                    if (state.isDisplayNameOverLimit) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                            )
                        },
                    )

                    OutlinedTextField(
                        value = state.description,
                        onValueChange = { viewModel.onDescriptionChanged(it) },
                        label = { Text(stringResource(R.string.profile_bio)) },
                        shape = RoundedCornerShape(16.dp),
                        isError = state.isDescriptionOverLimit,
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 5,
                        supportingText = {
                            Text(
                                text = "${state.descriptionGraphemes}/256",
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.End,
                                color =
                                    if (state.isDescriptionOverLimit) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                            )
                        },
                    )
                }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}
