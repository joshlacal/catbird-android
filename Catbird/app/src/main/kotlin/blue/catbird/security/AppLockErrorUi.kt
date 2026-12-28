package blue.catbird.security

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.biometric.BiometricPrompt
import blue.catbird.R
import timber.log.Timber

data class AppLockErrorUi(
    val message: String,
    val showDeviceSettingsAction: Boolean,
)

fun isMissingCredentialErrorCode(errorCode: Int): Boolean =
    errorCode == BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL ||
        errorCode == BiometricPrompt.ERROR_HW_NOT_PRESENT

fun mapBiometricAuthError(
    context: Context,
    errorCode: Int,
    errString: CharSequence,
): AppLockErrorUi {
    val rawMessage = errString.toString().trim()
    return when (errorCode) {
        BiometricPrompt.ERROR_HW_UNAVAILABLE,
        BiometricPrompt.ERROR_HW_NOT_PRESENT,
        BiometricPrompt.ERROR_NO_BIOMETRICS,
        BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
        ->
            AppLockErrorUi(
                message = context.getString(R.string.misc_biometric_hw_unavailable),
                showDeviceSettingsAction = true,
            )

        BiometricPrompt.ERROR_SECURITY_UPDATE_REQUIRED ->
            AppLockErrorUi(
                message = context.getString(R.string.misc_biometric_security_update_required),
                showDeviceSettingsAction = true,
            )

        BiometricPrompt.ERROR_LOCKOUT_PERMANENT ->
            AppLockErrorUi(
                message = context.getString(R.string.misc_biometric_lockout_permanent),
                showDeviceSettingsAction = true,
            )

        BiometricPrompt.ERROR_LOCKOUT ->
            AppLockErrorUi(
                message = context.getString(R.string.misc_biometric_lockout),
                showDeviceSettingsAction = false,
            )

        else ->
            AppLockErrorUi(
                message = rawMessage.ifEmpty { context.getString(R.string.misc_biometric_auth_failed) },
                showDeviceSettingsAction = false,
            )
    }
}

fun openDeviceSecuritySettings(context: Context) {
    val flags = if (context is Activity) 0 else Intent.FLAG_ACTIVITY_NEW_TASK
    val securityIntent = Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(flags)
    try {
        context.startActivity(securityIntent)
    } catch (e: ActivityNotFoundException) {
        Timber.w(e, "ACTION_SECURITY_SETTINGS unavailable; falling back to ACTION_SETTINGS")
        val fallbackIntent = Intent(Settings.ACTION_SETTINGS).addFlags(flags)
        try {
            context.startActivity(fallbackIntent)
        } catch (fallbackError: ActivityNotFoundException) {
            Timber.e(fallbackError, "Unable to open device settings")
        }
    }
}
