package blue.catbird.feature.auth

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.settings.PendingStarterPackContext
import blue.catbird.mls.InitiatorQrState
import blue.catbird.theme.CatbirdCornerShapes
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.CatbirdMotionTransitions
import blue.catbird.theme.LocalCatbirdMaterials
import blue.catbird.theme.topBarInlineTitleStyle
import blue.catbird.ui.components.CatbirdWordmark
import blue.catbird.ui.components.WordmarkVariant
import blue.catbird.ui.delight.BirdMood
import blue.catbird.ui.delight.BirdRole
import blue.catbird.ui.delight.CatbirdBirdCompanion
import blue.catbird.util.QrCodeGenerator

@Composable
fun LoginScreen(
    onLoginSuccess: () -> Unit,
    onOpenAuthUrl: (String) -> Unit = {},
    onCancel: (() -> Unit)? = null,
    mascotSlot: (@Composable () -> Unit)? = null,
    viewModel: LoginViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current

    LaunchedEffect(uiState.isAuthenticated) {
        if (uiState.isAuthenticated) onLoginSuccess()
    }
    LaunchedEffect(uiState.authUrl) {
        uiState.authUrl?.let { url ->
            viewModel.consumeAuthUrl()
            onOpenAuthUrl(url)
        }
    }
    val handleCancel =
        onCancel?.let { cancel ->
            {
                viewModel.onCancelAddAccount()
                cancel()
            }
        }

    if (uiState.isAddingAccount && handleCancel != null) {
        BackHandler(onBack = handleCancel)
    }

    LoginContent(
        uiState = uiState,
        onSubmit = viewModel::login,
        onStartQrLogin = viewModel::startQrLogin,
        onCancelQrLogin = viewModel::cancelQrLogin,
        onSignUp = viewModel::signUp,
        onModeChange = viewModel::setMode,
        onSelectProvider = viewModel::selectProvider,
        onCustomPdsUrlChange = viewModel::updateCustomPdsUrl,
        onOpenExternalUrl = { url -> runCatching { uriHandler.openUri(url) } },
        onCancel = handleCancel,
        onDismissLocalWipeNotice = viewModel::dismissLocalWipeNotice,
        onDismissPendingStarterPack = viewModel::dismissPendingStarterPack,
        mascotSlot = mascotSlot,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LoginContent(
    uiState: LoginUiState,
    onSubmit: (String) -> Unit,
    onDismissLocalWipeNotice: () -> Unit = {},
    onDismissPendingStarterPack: () -> Unit = {},
    onSignUp: () -> Unit = {},
    onModeChange: (LoginMode) -> Unit = {},
    onSelectProvider: (AccountProvider) -> Unit = {},
    onCustomPdsUrlChange: (String) -> Unit = {},
    onOpenExternalUrl: (String) -> Unit = {},
    onCancel: (() -> Unit)? = null,
    onStartQrLogin: () -> Unit = {},
    onCancelQrLogin: () -> Unit = {},
    mascotSlot: (@Composable () -> Unit)? = null,
) {
    var handle by rememberSaveable { mutableStateOf("") }

    val body: @Composable (Modifier) -> Unit = { containerModifier ->
        BoxWithConstraints(
            modifier = containerModifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val shortLandscape = maxWidth >= 480.dp && maxHeight <= 400.dp && maxWidth > maxHeight
            val wide = shortLandscape || (maxWidth >= 680.dp && LocalDensity.current.fontScale <= 1.5f)
            val forwardTransform = CatbirdMotionTransitions.stepContentTransform(forward = true)
            val backwardTransform = CatbirdMotionTransitions.stepContentTransform(forward = false)
            val form: @Composable () -> Unit = {
                AnimatedContent(
                    targetState = uiState.mode,
                    transitionSpec = {
                        if (targetState == LoginMode.CREATE_ACCOUNT) {
                            forwardTransform
                        } else {
                            backwardTransform
                        }
                    },
                    label = "Login mode transition",
                ) { mode ->
                    when (mode) {
                        LoginMode.SIGN_IN ->
                            LoginForm(
                                handle = handle,
                                onHandleChange = { handle = it },
                                uiState = uiState,
                                onSubmit = onSubmit,
                                onStartQrLogin = onStartQrLogin,
                                onSwitchToCreateAccount = { onModeChange(LoginMode.CREATE_ACCOUNT) },
                                onDismissLocalWipeNotice = onDismissLocalWipeNotice,
                                onDismissPendingStarterPack = onDismissPendingStarterPack,
                                compact = shortLandscape,
                            )
                        LoginMode.CREATE_ACCOUNT ->
                            CreateAccountForm(
                                uiState = uiState,
                                onSelectProvider = onSelectProvider,
                                onCustomPdsUrlChange = onCustomPdsUrlChange,
                                onSignUp = onSignUp,
                                onSwitchToSignIn = { onModeChange(LoginMode.SIGN_IN) },
                                onOpenExternalUrl = onOpenExternalUrl,
                            )
                    }
                }
            }
            if (wide) {
                Row(
                    modifier =
                        Modifier
                            .widthIn(max = 980.dp)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(
                                horizontal = if (shortLandscape) 16.dp else 32.dp,
                                vertical = if (shortLandscape) 8.dp else 32.dp,
                            ),
                    horizontalArrangement = Arrangement.spacedBy(if (shortLandscape) 20.dp else 40.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(if (shortLandscape) 0.48f else 1.12f)) {
                        WordmarkAndPrint(compact = shortLandscape, mascotSlot = mascotSlot)
                    }
                    Box(Modifier.weight(1f)) { form() }
                }
            } else {
                Column(
                    modifier =
                        Modifier
                            .widthIn(max = 480.dp)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = if (uiState.isAddingAccount) 16.dp else 24.dp),
                    verticalArrangement = Arrangement.spacedBy(if (uiState.isAddingAccount) 20.dp else 32.dp),
                ) {
                    if (!uiState.isAddingAccount) {
                        WordmarkAndPrint(mascotSlot = mascotSlot)
                    }
                    form()
                }
            }
        }
    }

    if (uiState.showQrLoginDialog) {
        QrLoginDialog(
            state = uiState.qrLoginState,
            onRetry = onStartQrLogin,
            onDismiss = onCancelQrLogin,
        )
    }

    if (uiState.isAddingAccount && onCancel != null) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.entry_add_account_title),
                            style = topBarInlineTitleStyle(),
                        )
                    },
                    navigationIcon = {
                        TextButton(onClick = onCancel) {
                            Text(stringResource(R.string.entry_cancel))
                        }
                    },
                )
            },
        ) { padding ->
            body(Modifier.padding(padding).consumeWindowInsets(padding).imePadding())
        }
    } else {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            body(Modifier.safeDrawingPadding())
        }
    }
}

@Composable
private fun WordmarkAndPrint(
    compact: Boolean = false,
    mascotSlot: (@Composable () -> Unit)? = null,
) {
    Column {
        val wordmarkSize =
            when {
                compact -> 28.sp
                LocalDensity.current.fontScale > 1.4f -> 40.sp
                else -> 56.sp
            }
        CatbirdWordmark(
            variant = WordmarkVariant.SurfaceTinted,
            fontSize = wordmarkSize,
            includeClearSpace = false,
        )
        Spacer(Modifier.height(if (compact) 6.dp else 14.dp))
        val effectiveMascotSlot: @Composable () -> Unit =
            mascotSlot ?: {
                CatbirdBirdCompanion(
                    size = if (compact) 64.dp else 96.dp,
                    role = BirdRole.COMPANION,
                    mood = BirdMood.CURIOUS,
                )
            }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = if (compact) 4.dp else 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            effectiveMascotSlot()
        }
    }
}

@Composable
private fun LoginForm(
    handle: String,
    onHandleChange: (String) -> Unit,
    uiState: LoginUiState,
    onSubmit: (String) -> Unit,
    onStartQrLogin: () -> Unit,
    onSwitchToCreateAccount: () -> Unit,
    onDismissLocalWipeNotice: () -> Unit,
    onDismissPendingStarterPack: () -> Unit,
    compact: Boolean = false,
) {
    val focus = LocalFocusManager.current
    val canSubmit = handle.isNotBlank() && !uiState.isLoading
    val submit = {
        if (canSubmit) {
            focus.clearFocus()
            onSubmit(handle.trim())
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp)) {
        Text(
            text = stringResource(R.string.entry_sign_in_title),
            style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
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
            supportingText =
                uiState.error?.let { error ->
                    { Text(error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                },
            keyboardOptions =
                KeyboardOptions(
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
            shape = CatbirdCornerShapes.pill,
            modifier = Modifier.fillMaxWidth().heightIn(min = if (compact) 48.dp else 56.dp),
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
        OutlinedButton(
            onClick = onStartQrLogin,
            enabled = !uiState.isLoading,
            shape = CatbirdCornerShapes.pill,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("login_with_qr_button"),
        ) {
            Icon(
                imageVector = Icons.Default.QrCode2,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.misc_sign_in_with_qr_code))
        }
        OutlinedButton(
            onClick = onSwitchToCreateAccount,
            enabled = !uiState.isLoading,
            shape = CatbirdCornerShapes.pill,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("login_create_account_button"),
        ) {
            Text(stringResource(R.string.entry_create_account))
        }
    }
}

private fun qrStateStage(state: InitiatorQrState): Int =
    when (state) {
        InitiatorQrState.Idle,
        InitiatorQrState.CreatingChannel,
        -> 0
        is InitiatorQrState.ShowingQr -> 1
        is InitiatorQrState.ShowingCheckCode -> 2
        InitiatorQrState.CompletingHandoff,
        is InitiatorQrState.HandoffComplete,
        is InitiatorQrState.ContinueWithStandardOAuth,
        -> 3
        is InitiatorQrState.Failed -> 4
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun QrLoginDialog(
    state: InitiatorQrState,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val forwardTransform = CatbirdMotionTransitions.stepContentTransform(forward = true)
    val backwardTransform = CatbirdMotionTransitions.stepContentTransform(forward = false)
    val containerHeightPx = LocalWindowInfo.current.containerSize.height
    val screenHeightDp =
        with(LocalDensity.current) {
            if (containerHeightPx > 0) containerHeightPx.toDp() else 640.dp
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("login_qr_dialog"),
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        icon = { Icon(Icons.Default.QrCode2, contentDescription = null) },
        title = {
            Text(
                text =
                    when (state) {
                        is InitiatorQrState.ShowingCheckCode -> stringResource(R.string.misc_confirm_check_code)
                        is InitiatorQrState.CompletingHandoff,
                        is InitiatorQrState.HandoffComplete,
                        is InitiatorQrState.ContinueWithStandardOAuth,
                        -> stringResource(R.string.misc_signing_you_in)
                        is InitiatorQrState.Failed -> stringResource(R.string.misc_qr_sign_in_unavailable)
                        else -> stringResource(R.string.misc_sign_in_with_another_device)
                    },
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        },
        text = {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val heightBound =
                    if (maxHeight != Dp.Infinity) {
                        maxHeight * 0.52f
                    } else {
                        screenHeightDp * 0.36f
                    }
                val widthBound =
                    if (maxWidth != Dp.Infinity) {
                        (maxWidth - 36.dp).coerceAtLeast(120.dp)
                    } else {
                        220.dp
                    }
                val qrSize = minOf(widthBound, heightBound).coerceIn(120.dp, 220.dp)

                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .testTag("login_qr_scroll_container"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AnimatedContent(
                        targetState = state,
                        contentKey = { qrStateStage(it) },
                        transitionSpec = {
                            if (qrStateStage(targetState) >= qrStateStage(initialState)) {
                                forwardTransform
                            } else {
                                backwardTransform
                            }
                        },
                        label = "QR login state transition",
                    ) { animatedState ->
                        QrLoginStateBody(
                            animatedState = animatedState,
                            qrSize = qrSize,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (state is InitiatorQrState.Failed) {
                Button(
                    onClick = onRetry,
                    shape = CatbirdCornerShapes.pill,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.misc_try_again))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shape = CatbirdCornerShapes.pill,
                modifier =
                    Modifier
                        .heightIn(min = 48.dp)
                        .testTag("login_qr_cancel_button"),
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun QrLoginStateBody(
    animatedState: InitiatorQrState,
    qrSize: Dp,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (animatedState) {
            InitiatorQrState.Idle,
            InitiatorQrState.CreatingChannel,
            -> {
                CircularWavyProgressIndicator(
                    modifier = Modifier.testTag("login_qr_progress"),
                )
                Text(
                    text = stringResource(R.string.misc_preparing_secure_sign_in_qr_code),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
            }
            is InitiatorQrState.ShowingQr -> {
                val qrBitmap =
                    remember(animatedState.qrJson) {
                        runCatching { QrCodeGenerator.generate(animatedState.qrJson, sizePx = 560) }.getOrNull()
                    }
                if (qrBitmap != null) {
                    Box(
                        modifier =
                            Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.White)
                                .padding(12.dp)
                                .testTag("login_qr_quiet_zone"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "Sign-in QR code",
                            filterQuality = FilterQuality.None,
                            modifier =
                                Modifier
                                    .size(qrSize)
                                    .testTag("login_qr_image"),
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.misc_on_a_device_already_signed_into),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            is InitiatorQrState.ShowingCheckCode -> {
                Text(
                    text = stringResource(R.string.misc_enter_this_2_digit_check_code),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.padding(vertical = 4.dp),
                ) {
                    Text(
                        text = animatedState.checkCode,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier =
                            Modifier
                                .padding(horizontal = 28.dp, vertical = 14.dp)
                                .testTag("login_qr_check_code"),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(
                        text = stringResource(R.string.misc_waiting_for_approval),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            InitiatorQrState.CompletingHandoff -> {
                CircularWavyProgressIndicator(
                    modifier = Modifier.testTag("login_qr_progress"),
                )
                Text(
                    text = stringResource(R.string.misc_signing_you_in),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
            }
            is InitiatorQrState.HandoffComplete -> {
                CircularWavyProgressIndicator(
                    modifier = Modifier.testTag("login_qr_progress"),
                )
                Text(
                    text =
                        if (animatedState.appliedPartridgeHandoff) {
                            stringResource(R.string.misc_completing_sign_in_and_linking_encrypted)
                        } else {
                            stringResource(R.string.misc_continuing_browser_sign_in_without_handoff)
                        },
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
            }
            is InitiatorQrState.ContinueWithStandardOAuth -> {
                CircularWavyProgressIndicator(
                    modifier = Modifier.testTag("login_qr_progress"),
                )
                Text(
                    text =
                        if (animatedState.hasPendingPartridgeHandoff) {
                            stringResource(R.string.misc_continuing_sign_in_with_encrypted_handoff_ready)
                        } else {
                            stringResource(R.string.misc_continuing_browser_sign_in_without_handoff)
                        },
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
            }
            is InitiatorQrState.Failed -> {
                Text(
                    text = animatedState.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreateAccountForm(
    uiState: LoginUiState,
    onSelectProvider: (AccountProvider) -> Unit,
    onCustomPdsUrlChange: (String) -> Unit,
    onSignUp: () -> Unit,
    onSwitchToSignIn: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
) {
    val provider = uiState.selectedProvider
    val isCustom = provider == AccountProvider.Custom
    val customValid = !isCustom || AccountProvider.validateCustomPdsUrl(uiState.customPdsUrl) != null
    val canContinue = !uiState.isLoading && customValid

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = stringResource(R.string.entry_create_account),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.entry_choose_provider),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        val cardMaterial = LocalCatbirdMaterials.current.glassSubtle
        Surface(
            shape = CatbirdCornerShapes.xl,
            color = cardMaterial.containerColor,
            tonalElevation = cardMaterial.tonalElevation,
            border = if (cardMaterial.isOpaqueFallback) cardMaterial.borderStroke() else null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.selectableGroup()) {
                AccountProvider.entries.forEachIndexed { index, candidate ->
                    val selected = candidate == provider
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = selected,
                                    enabled = !uiState.isLoading,
                                    role = Role.RadioButton,
                                ) { onSelectProvider(candidate) }
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = null,
                            enabled = !uiState.isLoading,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = candidate.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            candidate.hostLabel?.let { host ->
                                Text(
                                    text = host,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (index < AccountProvider.entries.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 52.dp, end = 16.dp),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        )
                    }
                }
            }
        }

        if (isCustom) {
            OutlinedTextField(
                value = uiState.customPdsUrl,
                onValueChange = onCustomPdsUrlChange,
                label = { Text(stringResource(R.string.entry_custom_pds_label)) },
                placeholder = { Text(stringResource(R.string.entry_custom_pds_hint)) },
                singleLine = true,
                isError = uiState.customPdsError != null,
                supportingText =
                    uiState.customPdsError?.let {
                        {
                            Text(
                                text = stringResource(R.string.entry_custom_pds_error),
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    },
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Go,
                    ),
                keyboardActions = KeyboardActions(onGo = { if (canContinue) onSignUp() }),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        uiState.error?.let { error ->
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        Button(
            onClick = onSignUp,
            enabled = canContinue,
            shape = CatbirdCornerShapes.pill,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) {
            if (uiState.isLoading) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Text(
                    text = stringResource(R.string.onboarding_continue),
                    style = MaterialTheme.typography.titleMedium,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(onClick = { onOpenExternalUrl(provider.termsUrl) }) {
                Text(stringResource(R.string.entry_terms_of_service))
            }
            TextButton(onClick = { onOpenExternalUrl(provider.privacyUrl) }) {
                Text(stringResource(R.string.entry_privacy_policy))
            }
        }

        OutlinedButton(
            onClick = onSwitchToSignIn,
            enabled = !uiState.isLoading,
            shape = CatbirdCornerShapes.pill,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.entry_sign_in_instead))
        }
    }
}

@Composable
private fun PendingStarterPackBanner(
    context: PendingStarterPackContext,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title =
        context.name?.takeIf { it.isNotBlank() }?.let {
            stringResource(R.string.entry_joining_starter_pack_named, it)
        } ?: stringResource(R.string.entry_joining_starter_pack)
    val cardMaterial = LocalCatbirdMaterials.current.glassSubtle
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        tonalElevation = cardMaterial.tonalElevation,
        border = if (cardMaterial.isOpaqueFallback) cardMaterial.borderStroke() else null,
    ) {
        Row(
            modifier =
                Modifier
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
    val cardMaterial = LocalCatbirdMaterials.current.glassSubtle
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        tonalElevation = cardMaterial.tonalElevation,
        border = if (cardMaterial.isOpaqueFallback) cardMaterial.borderStroke() else null,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 12.dp, end = 4.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier =
                    Modifier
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
