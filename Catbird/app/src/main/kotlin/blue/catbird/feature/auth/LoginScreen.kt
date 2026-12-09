package blue.catbird.feature.auth

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.settings.PendingStarterPackContext
import blue.catbird.theme.CatbirdMotion

@Composable
fun LoginScreen(
    onLoginSuccess: () -> Unit,
    onOpenAuthUrl: (String) -> Unit = {},
    viewModel: LoginViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(uiState.isAuthenticated) {
        if (uiState.isAuthenticated) onLoginSuccess()
    }
    LaunchedEffect(uiState.authUrl) {
        uiState.authUrl?.let(onOpenAuthUrl)
    }
    LoginContent(
        uiState = uiState,
        onSubmit = viewModel::login,
        onDismissLocalWipeNotice = viewModel::dismissLocalWipeNotice,
        onDismissPendingStarterPack = viewModel::dismissPendingStarterPack,
    )
}

@Composable
internal fun LoginContent(
    uiState: LoginUiState,
    onSubmit: (String) -> Unit,
    onDismissLocalWipeNotice: () -> Unit = {},
    onDismissPendingStarterPack: () -> Unit = {},
) {
    var handle by rememberSaveable { mutableStateOf("") }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
            contentAlignment = Alignment.Center,
        ) {
            val shortLandscape = maxWidth >= 480.dp && maxHeight <= 400.dp && maxWidth > maxHeight
            val wide = shortLandscape || (maxWidth >= 680.dp && LocalDensity.current.fontScale <= 1.5f)
            val form: @Composable () -> Unit = {
                LoginForm(
                    handle = handle,
                    onHandleChange = { handle = it },
                    uiState = uiState,
                    onSubmit = onSubmit,
                    onDismissLocalWipeNotice = onDismissLocalWipeNotice,
                    onDismissPendingStarterPack = onDismissPendingStarterPack,
                )
            }
            if (wide) {
                Row(
                    modifier = Modifier.widthIn(max = 980.dp).fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = if (shortLandscape) 16.dp else 32.dp,
                            vertical = if (shortLandscape) 8.dp else 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (shortLandscape) 20.dp else 40.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(if (shortLandscape) 0.48f else 1.12f)) {
                        WordmarkAndPrint(compact = shortLandscape)
                    }
                    Box(Modifier.weight(1f)) { form() }
                }
            } else {
                Column(
                    modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth()
                        .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(32.dp),
                ) {
                    WordmarkAndPrint()
                    form()
                }
            }
        }
    }
}

@Composable
private fun WordmarkAndPrint(compact: Boolean = false) {
    Column {
        val wordmarkSize = when {
            compact -> 28.sp
            LocalDensity.current.fontScale > 1.4f -> 40.sp
            else -> 60.sp
        }
        Text(
            text = stringResource(R.string.entry_wordmark),
            style = MaterialTheme.typography.displayLarge.copy(
                fontSize = wordmarkSize,
                lineHeight = 1.08.em,
                letterSpacing = (-0.028).em,
                fontWeight = FontWeight.Black,
            ),
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(if (compact) 6.dp else 14.dp))
        Image(
            painter = painterResource(R.drawable.entry_perched_catbird),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxWidth().aspectRatio(5f / 3f)
                .clip(RoundedCornerShape(24.dp, 60.dp, 24.dp, 24.dp)),
        )
    }
}

@Composable
private fun LoginForm(
    handle: String,
    onHandleChange: (String) -> Unit,
    uiState: LoginUiState,
    onSubmit: (String) -> Unit,
    onDismissLocalWipeNotice: () -> Unit,
    onDismissPendingStarterPack: () -> Unit,
) {
    val focus = LocalFocusManager.current
    val canSubmit = handle.isNotBlank() && !uiState.isLoading
    val submit = {
        if (canSubmit) {
            focus.clearFocus()
            onSubmit(handle.trim())
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = stringResource(R.string.entry_sign_in_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        uiState.pendingStarterPack?.let { pending ->
            PendingStarterPackBanner(
                context = pending,
                onDismiss = onDismissPendingStarterPack,
            )
        }
        if (uiState.localWipeIncomplete) {
            IncompleteWipeNoticeCard(onDismiss = onDismissLocalWipeNotice)
        }
        OutlinedTextField(
            value = handle,
            onValueChange = onHandleChange,
            label = { Text(stringResource(R.string.entry_identity)) },
            placeholder = { Text(stringResource(R.string.entry_identity_hint)) },
            singleLine = true,
            isError = uiState.error != null,
            supportingText = uiState.error?.let { error ->
                { Text(error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(onGo = { submit() }),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = submit,
            enabled = canSubmit,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(if (uiState.isLoading) R.string.entry_signing_in else R.string.entry_sign_in),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (uiState.isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    val advance by animateDpAsState(
                        targetValue = if (canSubmit) 4.dp else 0.dp,
                        animationSpec = CatbirdMotion.spatialFast(),
                        label = "Sign-in readiness",
                    )
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        modifier = Modifier.offset { IntOffset(advance.roundToPx(), 0) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PendingStarterPackBanner(
    context: PendingStarterPackContext,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = context.name?.takeIf { it.isNotBlank() }?.let {
        stringResource(R.string.entry_joining_starter_pack_named, it)
    } ?: stringResource(R.string.entry_joining_starter_pack)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 10.dp, end = 4.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.GroupAdd,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.entry_joining_starter_pack_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.entry_dismiss_notice),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

@Composable
private fun IncompleteWipeNoticeCard(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 12.dp, end = 4.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(20.dp),
            )
            Text(
                text = AuthRepository.LOCAL_WIPE_INCOMPLETE_MESSAGE,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.entry_dismiss_notice),
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}
