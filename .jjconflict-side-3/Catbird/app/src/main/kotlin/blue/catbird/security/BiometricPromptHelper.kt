package blue.catbird.security

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.suspendCancellableCoroutine
import timber.log.Timber
import kotlin.coroutines.resume

object BiometricPromptHelper {

    sealed interface AuthResult {
        data object Success : AuthResult
        data class Error(val errorCode: Int, val errString: CharSequence) : AuthResult
        data object Cancelled : AuthResult
        data object Failed : AuthResult
    }

    suspend fun authenticate(
        activity: FragmentActivity,
        title: String = "Unlock Catbird",
        subtitle: String = "Verify your identity to proceed",
        description: String? = null,
    ): AuthResult = suspendCancellableCoroutine { continuation ->
        val executor = ContextCompat.getMainExecutor(activity)

        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                Timber.d("Biometric authentication succeeded")
                if (continuation.isActive) {
                    continuation.resume(AuthResult.Success)
                }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                Timber.w("Biometric authentication error $errorCode: $errString")
                if (continuation.isActive) {
                    if (errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    ) {
                        continuation.resume(AuthResult.Cancelled)
                    } else {
                        continuation.resume(AuthResult.Error(errorCode, errString))
                    }
                }
            }

            override fun onAuthenticationFailed() {
                Timber.d("Biometric authentication failed (unrecognized credential)")
            }
        }

        val promptInfoBuilder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )

        if (!description.isNullOrBlank()) {
            promptInfoBuilder.setDescription(description)
        }

        val promptInfo = promptInfoBuilder.build()
        val biometricPrompt = BiometricPrompt(activity, executor, callback)

        continuation.invokeOnCancellation {
            biometricPrompt.cancelAuthentication()
        }

        biometricPrompt.authenticate(promptInfo)
    }
}
