package blue.catbird.security

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import blue.catbird.R
import timber.log.Timber

data class AppLockErrorUi(
    val message: String,
    val showDeviceSettingsAction: Boolean,
)

fun mapBiometricStatusToRecoveryError(
    context: Context,
    status: BiometricStatus,
): AppLockErrorUi? =
    when (status) {
        BiometricStatus.Available -> null
        BiometricStatus.NotEnrolled ->
            AppLockErrorUi(
                message = context.getString(R.string.misc_app_lock_credentials_not_enrolled),
                showDeviceSettingsAction = true,
            )

        BiometricStatus.NoHardware ->
            AppLockErrorUi(
                message = context.getString(R.string.misc_app_lock_credentials_no_hardware),
                showDeviceSettingsAction = true,
            )

        BiometricStatus.HardwareUnavailable ->
            AppLockErrorUi(
                message = context.getString(R.string.misc_biometric_hw_unavailable),
                showDeviceSettingsAction = true,
            )

        BiometricStatus.SecurityUpdateRequired ->
            AppLockErrorUi(
                message = context.getString(R.string.misc_biometric_security_update_required),
                showDeviceSettingsAction = true,
            )
    }

fun mapBiometricAuthError(
    context: Context,
    errorCode: Int,
    errString: CharSequence,
): AppLockErrorUi {
    val rawMessage = errString.toString().trim()
    return when (errorCode) {
        BiometricPrompt.ERROR_NO_BIOMETRICS,
        BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
        ->
            AppLockErrorUi(
                message = context.getString(R.string.misc_app_lock_credentials_not_enrolled),
                showDeviceSettingsAction = true,
            )

        BiometricPrompt.ERROR_HW_NOT_PRESENT ->
            AppLockErrorUi(
                message = context.getString(R.string.misc_app_lock_credentials_no_hardware),
                showDeviceSettingsAction = true,
            )

        BiometricPrompt.ERROR_HW_UNAVAILABLE ->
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
    val candidates =
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(
                    Intent(Settings.ACTION_BIOMETRIC_ENROLL)
                        .putExtra(
                            Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED,
                            BIOMETRIC_STRONG or DEVICE_CREDENTIAL,
                        ).addFlags(flags),
                )
            }
            add(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(flags))
            add(Intent(Settings.ACTION_SETTINGS).addFlags(flags))
        }
    for (intent in candidates) {
        try {
            context.startActivity(intent)
            return
        } catch (e: ActivityNotFoundException) {
            Timber.w(e, "Settings action %s unavailable; trying fallback", intent.action)
        }
    }
    Timber.e("Unable to open device security settings")
}
