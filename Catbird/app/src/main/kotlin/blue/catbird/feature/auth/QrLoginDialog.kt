package blue.catbird.feature.auth

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import blue.catbird.R
import blue.catbird.mls.InitiatorQrState
import blue.catbird.theme.CatbirdCornerShapes
import blue.catbird.theme.CatbirdMotionTransitions
import blue.catbird.util.QrCodeGenerator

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

@Composable
private fun qrLoginDialogTitle(state: InitiatorQrState): String =
    when (state) {
        is InitiatorQrState.ShowingCheckCode -> stringResource(R.string.misc_confirm_check_code)
        is InitiatorQrState.CompletingHandoff,
        is InitiatorQrState.HandoffComplete,
        is InitiatorQrState.ContinueWithStandardOAuth,
        -> stringResource(R.string.misc_signing_you_in)
        is InitiatorQrState.Failed -> stringResource(R.string.misc_qr_sign_in_unavailable)
        else -> stringResource(R.string.misc_sign_in_with_another_device)
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun QrLoginDialog(
    state: InitiatorQrState,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val forwardTransform = CatbirdMotionTransitions.stepContentTransform(forward = true)
    val backwardTransform = CatbirdMotionTransitions.stepContentTransform(forward = false)

    Dialog(
        onDismissRequest = onDismiss,
        properties =
            DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
    ) {
        BoxWithConstraints(
            modifier = Modifier.safeDrawingPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            val fontScale = LocalDensity.current.fontScale
            val compactVertical = maxHeight < 460.dp || (maxHeight < 560.dp && fontScale > 1.3f)
            val useSideBySide =
                maxWidth >= 440.dp &&
                    (maxHeight < 480.dp || (maxHeight < 560.dp && fontScale > 1.3f))
            val dialogMaxWidth = if (useSideBySide) 560.dp else 440.dp

            Surface(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .widthIn(max = dialogMaxWidth)
                        .testTag("login_qr_dialog"),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    BoxWithConstraints(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false),
                    ) {
                        val horizontalPadding = if (compactVertical) 16.dp else 24.dp
                        val verticalPadding = if (compactVertical) 12.dp else 20.dp
                        val quietZonePadding = 12.dp
                        val qrWidthBudget =
                            if (useSideBySide) {
                                (maxWidth - horizontalPadding * 2) * 0.44f - quietZonePadding * 2
                            } else {
                                maxWidth - horizontalPadding * 2 - quietZonePadding * 2
                            }
                        val qrHeightBudget =
                            if (maxHeight != Dp.Infinity) {
                                maxHeight - verticalPadding * 2 - quietZonePadding * 2
                            } else {
                                220.dp
                            }
                        val qrSize =
                            minOf(qrWidthBudget, qrHeightBudget)
                                .coerceAtLeast(112.dp)
                                .coerceAtMost(220.dp)

                        Column(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .testTag("login_qr_scroll_container")
                                    .padding(horizontal = horizontalPadding, vertical = verticalPadding),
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
                                    title = qrLoginDialogTitle(animatedState),
                                    qrSize = qrSize,
                                    useSideBySide = useSideBySide,
                                    compactVertical = compactVertical,
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    QrLoginDialogFooter(
                        showRetry = state is InitiatorQrState.Failed,
                        compact = compactVertical,
                        onRetry = onRetry,
                        onDismiss = onDismiss,
                    )
                }
            }
        }
    }
}

@Composable
private fun QrLoginDialogHeader(
    title: String,
    compact: Boolean,
    alignStart: Boolean,
) {
    if (alignStart) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                imageVector = Icons.Default.QrCode2,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = title,
                style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Start,
            )
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp),
        ) {
            Icon(
                imageVector = Icons.Default.QrCode2,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = title,
                style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun QrLoginDialogFooter(
    showRetry: Boolean,
    compact: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val buttonContentPadding =
        if (compact) {
            PaddingValues(horizontal = 14.dp, vertical = 4.dp)
        } else {
            PaddingValues(horizontal = 16.dp, vertical = 8.dp)
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = if (compact) 16.dp else 20.dp, vertical = if (compact) 6.dp else 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = onDismiss,
            shape = CatbirdCornerShapes.pill,
            contentPadding = buttonContentPadding,
            modifier =
                Modifier
                    .heightIn(min = 48.dp)
                    .testTag("login_qr_cancel_button"),
        ) {
            Text(
                text = stringResource(R.string.common_cancel),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showRetry) {
            Button(
                onClick = onRetry,
                shape = CatbirdCornerShapes.pill,
                contentPadding = buttonContentPadding,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(
                    text = stringResource(R.string.misc_try_again),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun QrLoginQuietZone(
    qrJson: String,
    qrSize: Dp,
) {
    val qrBitmap =
        remember(qrJson) {
            runCatching { QrCodeGenerator.generate(qrJson, sizePx = 560) }.getOrNull()
        }
    if (qrBitmap != null) {
        Box(
            modifier =
                Modifier
                    .testTag("login_qr_quiet_zone")
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White)
                    .padding(12.dp),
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
}

@Composable
private fun QrLoginCheckCodeBadge(
    checkCode: String,
    compact: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.padding(vertical = 2.dp),
    ) {
        Text(
            text = checkCode,
            fontFamily = FontFamily.Monospace,
            style = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier =
                Modifier
                    .padding(
                        horizontal = if (compact) 20.dp else 28.dp,
                        vertical = if (compact) 10.dp else 14.dp,
                    ).testTag("login_qr_check_code"),
        )
    }
}

@Composable
private fun QrLoginStateBody(
    animatedState: InitiatorQrState,
    title: String,
    qrSize: Dp,
    useSideBySide: Boolean,
    compactVertical: Boolean,
) {
    when {
        useSideBySide && animatedState is InitiatorQrState.ShowingQr -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                QrLoginQuietZone(qrJson = animatedState.qrJson, qrSize = qrSize)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QrLoginDialogHeader(title = title, compact = compactVertical, alignStart = true)
                    Text(
                        text = stringResource(R.string.misc_on_a_device_already_signed_into),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Start,
                    )
                }
            }
        }
        useSideBySide && animatedState is InitiatorQrState.ShowingCheckCode -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QrLoginCheckCodeBadge(checkCode = animatedState.checkCode, compact = compactVertical)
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
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QrLoginDialogHeader(title = title, compact = compactVertical, alignStart = true)
                    Text(
                        text = stringResource(R.string.misc_enter_this_2_digit_check_code),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Start,
                    )
                }
            }
        }
        else -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (compactVertical) 10.dp else 12.dp),
            ) {
                QrLoginDialogHeader(title = title, compact = compactVertical, alignStart = false)
                QrLoginVerticalStateContent(
                    animatedState = animatedState,
                    qrSize = qrSize,
                    compactVertical = compactVertical,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun QrLoginVerticalStateContent(
    animatedState: InitiatorQrState,
    qrSize: Dp,
    compactVertical: Boolean,
) {
    when (animatedState) {
        InitiatorQrState.Idle,
        InitiatorQrState.CreatingChannel,
        -> {
            CircularWavyProgressIndicator(modifier = Modifier.testTag("login_qr_progress"))
            Text(
                text = stringResource(R.string.misc_preparing_secure_sign_in_qr_code),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
        is InitiatorQrState.ShowingQr -> {
            QrLoginQuietZone(qrJson = animatedState.qrJson, qrSize = qrSize)
            Text(
                text = stringResource(R.string.misc_on_a_device_already_signed_into),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        is InitiatorQrState.ShowingCheckCode -> {
            QrLoginCheckCodeBadge(checkCode = animatedState.checkCode, compact = compactVertical)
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
            Text(
                text = stringResource(R.string.misc_enter_this_2_digit_check_code),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        InitiatorQrState.CompletingHandoff -> {
            CircularWavyProgressIndicator(modifier = Modifier.testTag("login_qr_progress"))
            Text(
                text = stringResource(R.string.misc_signing_you_in),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
        is InitiatorQrState.HandoffComplete -> {
            CircularWavyProgressIndicator(modifier = Modifier.testTag("login_qr_progress"))
            Text(
                text =
                    if (animatedState.appliedPartridgeHandoff) {
                        stringResource(R.string.misc_completing_sign_in_and_linking_encrypted)
                    } else {
                        stringResource(R.string.misc_continuing_browser_sign_in)
                    },
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
        is InitiatorQrState.ContinueWithStandardOAuth -> {
            CircularWavyProgressIndicator(modifier = Modifier.testTag("login_qr_progress"))
            Text(
                text = stringResource(R.string.misc_continuing_browser_sign_in),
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
