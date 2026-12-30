package blue.catbird.feature.profile.invite

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdTopAppBar
import blue.catbird.util.QrCodeGenerator
import blue.catbird.util.ShareUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

@Composable
fun InviteFriendsScreen(
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit,
    viewModel: InviteFriendsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    key(state?.identity?.did) {
        InviteFriendsContent(state, onBack, onOpenProfile, viewModel::chooseTheme)
    }
}

@Composable
internal fun InviteFriendsContent(
    state: InviteState?,
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit,
    onChooseTheme: (String, InviteTheme) -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    Scaffold(
        topBar = {
            CatbirdTopAppBar(
                title = stringResource(R.string.profile_invite_title),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.profile_invite_back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding), contentAlignment = Alignment.TopCenter) {
            if (state == null) {
                CircularWavyProgressIndicator(modifier = Modifier.align(Alignment.Center))
            } else {
                Column(
                    modifier =
                        Modifier
                            .widthIn(max = 560.dp)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    InviteCard(state)
                    Text(stringResource(R.string.profile_invite_theme), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        InviteTheme.entries.forEach { theme ->
                            FilterChip(
                                selected = state.theme == theme,
                                onClick = { onChooseTheme(state.identity.did, theme) },
                                label = { Text(stringResource(theme.label)) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                    InviteActions(state.identity.url, snackbar, onOpenProfile)
                }
            }
        }
    }
}

@Composable
private fun InviteCard(state: InviteState) {
    val identity = state.identity
    val url = identity.url
    // Reset the bitmap on URL changes, including a freshly resolved handle for the same DID.
    key(url) {
        val qr by produceState<Bitmap?>(initialValue = null, url) {
            value = withContext(Dispatchers.Default) { QrCodeGenerator.generate(url, sizePx = 480) }
        }
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.extraLarge)
                    .background(Brush.linearGradient(listOf(state.theme.startColor, state.theme.endColor)))
                    .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val identifier = url.substringAfterLast('/')
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AvatarImage(identity.avatarUrl, displayName = identity.name ?: identifier, size = 48.dp)
                Column {
                    identity.name
                        ?.takeIf(
                            String::isNotBlank,
                        )?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = state.theme.ink) }
                    Text(
                        if (identifier ==
                            identity.did
                        ) {
                            identifier
                        } else {
                            "@$identifier"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = state.theme.ink,
                    )
                }
            }
            Box(
                Modifier
                    .size(168.dp)
                    .clip(MaterialTheme.shapes.large)
                    .background(Color.White)
                    .padding(14.dp),
                contentAlignment = Alignment.Center,
            ) {
                qr?.let {
                    Image(
                        it.asImageBitmap(),
                        stringResource(R.string.profile_invite_qr),
                        Modifier.fillMaxSize(),
                        filterQuality = FilterQuality.None,
                    )
                }
            }
            SelectionContainer { Text(url, style = MaterialTheme.typography.bodyMedium, color = state.theme.ink) }
        }
    }
}

@Composable
private fun InviteActions(
    url: String,
    snackbar: SnackbarHostState,
    onOpenProfile: (String) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val shareLabel = stringResource(R.string.profile_invite_share)

    fun show(
        @StringRes message: Int,
    ) {
        scope.launch { snackbar.showSnackbar(resources.getString(message)) }
    }

    fun decoded(profile: String?) {
        if (profile != null) onOpenProfile(profile) else show(R.string.profile_invite_unreadable)
    }
    val camera =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
            if (bitmap != null) scope.launch { decoded(withContext(Dispatchers.Default) { readQrProfile(bitmap) }) }
        }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                scope.launch {
                    try {
                        decoded(withContext(Dispatchers.IO) { readQrPhoto(context.contentResolver, uri) })
                    } catch (_: IOException) {
                        show(R.string.profile_invite_select_photo_failed)
                    } catch (_: SecurityException) {
                        show(R.string.profile_invite_select_photo_failed)
                    }
                }
            }
        }
    val button = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    Button(onClick = { ShareUtils.shareText(context, url, shareLabel) }, modifier = button) { Text(shareLabel) }
    OutlinedButton(onClick = {
        scope.launch {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(shareLabel, url)))
            snackbar.showSnackbar(resources.getString(R.string.profile_invite_copied))
        }
    }, modifier = button) { Text(stringResource(R.string.profile_invite_copy)) }
    OutlinedButton(onClick = {
        try {
            camera.launch(null)
        } catch (_: ActivityNotFoundException) {
            show(R.string.profile_invite_camera_missing)
        } catch (_: SecurityException) {
            show(R.string.profile_invite_camera_missing)
        }
    }, modifier = button) { Text(stringResource(R.string.profile_invite_scan)) }
    OutlinedButton(onClick = {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }, modifier = button) { Text(stringResource(R.string.profile_invite_pick)) }
    ManualProfileEntry(onOpenProfile)
}

@Composable
private fun ManualProfileEntry(onOpenProfile: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val label = stringResource(R.string.profile_invite_manual)
    TextButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(label) }
    if (open) {
        var input by rememberSaveable { mutableStateOf("") }
        val actor = input.trim().removePrefix("@")
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(label) },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text(stringResource(R.string.profile_invite_handle)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        open = false
                        onOpenProfile(actor)
                    },
                    enabled = ATIdentifier.isValid(actor),
                ) { Text(stringResource(R.string.profile_invite_open)) }
            },
            dismissButton = {
                TextButton(onClick = { open = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}
