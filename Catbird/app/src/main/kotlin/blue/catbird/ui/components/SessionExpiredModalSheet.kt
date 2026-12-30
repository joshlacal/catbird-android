package blue.catbird.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.data.auth.SessionExpiryEvent
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Activity-scoped callback allowing any [CatbirdErrorState], [CatbirdInlineErrorBanner],
 * or outbox card to open the in-app re-authentication prompt when an auth error occurs.
 */
val LocalRequestReauthentication = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * Coordinates the runtime session-expiry modal sheet and its handoff to the account switcher
 * without tearing down the authenticated shell.
 */
@Suppress("TooGenericExceptionCaught")
@Composable
internal fun SessionExpiryOverlayHost(
    sessionExpired: SessionExpiryEvent?,
    showAccountSwitcher: Boolean,
    onShowAccountSwitcherChange: (Boolean) -> Unit,
    onBeginReauth: suspend () -> Unit,
    onClearCoordinatorError: () -> Unit,
    onDismissSessionExpired: () -> Unit,
    onNavigateToAddAccount: () -> Unit,
    accountSwitcherContent: @Composable (
        onDismiss: () -> Unit,
        onAccountSwitched: () -> Unit,
        onAddAccount: () -> Unit,
    ) -> Unit,
) {
    if (showAccountSwitcher) {
        accountSwitcherContent(
            { onShowAccountSwitcherChange(false) },
            {
                onShowAccountSwitcherChange(false)
                onDismissSessionExpired()
            },
            {
                onShowAccountSwitcherChange(false)
                onDismissSessionExpired()
                onNavigateToAddAccount()
            },
        )
    } else if (sessionExpired != null) {
        val reauthScope = rememberCoroutineScope()
        var isLaunchingReauth by remember(sessionExpired.did, sessionExpired.timestampMs) {
            mutableStateOf(false)
        }
        var localReauthErrorMessage by remember(sessionExpired.did, sessionExpired.timestampMs) {
            mutableStateOf<String?>(null)
        }
        val isSubmitting = isLaunchingReauth || sessionExpired.isCompletingReauth
        val displayedErrorMessage = localReauthErrorMessage ?: sessionExpired.reauthErrorMessage

        SessionExpiredModalSheet(
            isSubmitting = isSubmitting,
            errorMessage = displayedErrorMessage,
            onSignInAgain = {
                if (isSubmitting) return@SessionExpiredModalSheet
                isLaunchingReauth = true
                localReauthErrorMessage = null
                onClearCoordinatorError()
                reauthScope.launch {
                    try {
                        onBeginReauth()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.w(e, "Failed to start in-app re-authentication")
                        localReauthErrorMessage =
                            UiErrorMapper
                                .map(
                                    throwable = e,
                                    fallbackMessage = "Couldn't open sign-in right now. Please try again.",
                                ).message
                    } finally {
                        isLaunchingReauth = false
                    }
                }
            },
            onSwitchAccount = {
                if (!isSubmitting) {
                    onShowAccountSwitcherChange(true)
                }
            },
            onDismiss = {
                if (!isSubmitting) {
                    onDismissSessionExpired()
                }
            },
        )
    }
}

/**
 * Modal bottom sheet prompting the user to re-authenticate when their gateway session expires
 * at runtime, preserving the underlying screen, unsaved drafts, and queued outbox items.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionExpiredModalSheet(
    onSignInAgain: () -> Unit,
    onSwitchAccount: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    isSubmitting: Boolean = false,
    errorMessage: String? = null,
) {
    val currentIsSubmitting by rememberUpdatedState(isSubmitting)
    val sheetState =
        rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { target -> target != SheetValue.Hidden || !currentIsSubmitting },
        )

    CatbirdModalBottomSheet(
        onDismissRequest = { if (!currentIsSubmitting) onDismiss() },
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = modifier.testTag("session_expired_modal_sheet"),
    ) {
        SessionExpiredSheetContent(
            onSignInAgain = onSignInAgain,
            onSwitchAccount = onSwitchAccount,
            isSubmitting = isSubmitting,
            errorMessage = errorMessage,
        )
    }
}

@Composable
internal fun SessionExpiredSheetContent(
    onSignInAgain: () -> Unit,
    onSwitchAccount: () -> Unit,
    modifier: Modifier = Modifier,
    isSubmitting: Boolean = false,
    errorMessage: String? = null,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier.size(56.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(26.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = stringResource(R.string.misc_sign_in_again),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = stringResource(R.string.misc_session_expired_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp),
        )

        if (!errorMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(20.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .testTag("session_expired_error_container")
                        .semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(28.dp))

        Button(
            onClick = onSignInAgain,
            enabled = !isSubmitting,
            shape = CircleShape,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("session_expired_sign_in_button"),
        ) {
            if (isSubmitting) {
                CircularProgressIndicator(
                    modifier =
                        Modifier
                            .size(20.dp)
                            .testTag("session_expired_progress_indicator"),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                Text(
                    text = stringResource(R.string.misc_sign_in_again),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        TextButton(
            onClick = onSwitchAccount,
            enabled = !isSubmitting,
            shape = CircleShape,
            modifier =
                Modifier
                    .heightIn(min = 48.dp)
                    .testTag("session_expired_switch_account_button"),
        ) {
            Text(
                text = stringResource(R.string.settings_switch_account),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
