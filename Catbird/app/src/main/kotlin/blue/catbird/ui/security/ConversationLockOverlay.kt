package blue.catbird.ui.security

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import blue.catbird.R
import blue.catbird.security.AppLockErrorUi
import blue.catbird.security.BiometricAuthManager
import blue.catbird.security.BiometricPromptHelper
import blue.catbird.security.BiometricStatus
import blue.catbird.security.findFragmentActivity
import blue.catbird.security.mapBiometricAuthError
import blue.catbird.security.mapBiometricStatusToRecoveryError
import blue.catbird.security.openDeviceSecuritySettings
import kotlinx.coroutines.launch

@Composable
fun ConversationLockOverlay(
    conversationId: String,
    biometricAuthManager: BiometricAuthManager?,
    showBackButton: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val chatLockedTitle = stringResource(R.string.misc_chat_is_locked)
    val verifyIdentitySubtitle = stringResource(R.string.misc_verify_identity_view_conversation)
    val authFailedMessage = stringResource(R.string.misc_biometric_auth_failed)
    var isAuthenticating by remember(conversationId) { mutableStateOf(false) }
    var errorState by remember(conversationId) { mutableStateOf<AppLockErrorUi?>(null) }

    val triggerChatUnlock: () -> Unit = {
        val status = biometricAuthManager?.refreshBiometricStatus() ?: BiometricStatus.Available
        if (status != BiometricStatus.Available) {
            errorState = mapBiometricStatusToRecoveryError(context, status)
        } else {
            val activity = context.findFragmentActivity()
            if (activity != null && !isAuthenticating) {
                isAuthenticating = true
                errorState = null
                coroutineScope.launch {
                    try {
                        val result =
                            BiometricPromptHelper.authenticate(
                                activity = activity,
                                title = chatLockedTitle,
                                subtitle = verifyIdentitySubtitle,
                            )
                        when (result) {
                            BiometricPromptHelper.AuthResult.Success -> {
                                errorState = null
                                biometricAuthManager?.unlockChat()
                            }

                            BiometricPromptHelper.AuthResult.Cancelled -> Unit

                            BiometricPromptHelper.AuthResult.Failed -> {
                                errorState =
                                    AppLockErrorUi(
                                        message = authFailedMessage,
                                        showDeviceSettingsAction = false,
                                    )
                            }

                            is BiometricPromptHelper.AuthResult.Error -> {
                                biometricAuthManager?.refreshBiometricStatus()
                                errorState = mapBiometricAuthError(context, result.errorCode, result.errString)
                            }
                        }
                    } finally {
                        isAuthenticating = false
                    }
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner, biometricAuthManager) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    val status = biometricAuthManager?.refreshBiometricStatus() ?: BiometricStatus.Available
                    if (status == BiometricStatus.Available) {
                        if (errorState?.showDeviceSettingsAction == true) {
                            errorState = null
                            triggerChatUnlock()
                        }
                    } else {
                        errorState = mapBiometricStatusToRecoveryError(context, status)
                    }
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(conversationId) {
        triggerChatUnlock()
    }

    AppLockOverlay(
        onUnlockClick = triggerChatUnlock,
        modifier = modifier,
        mode = AppLockMode.CONVERSATION,
        onBack = if (showBackButton) onBack else null,
        errorMessage = errorState?.message,
        showDeviceSettingsAction = errorState?.showDeviceSettingsAction == true,
        onOpenDeviceSettings = { openDeviceSecuritySettings(context) },
        isAuthenticating = isAuthenticating,
    )
}
