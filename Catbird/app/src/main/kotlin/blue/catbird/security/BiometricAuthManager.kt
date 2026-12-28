package blue.catbird.security

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import blue.catbird.data.settings.LockScope
import blue.catbird.data.settings.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

sealed interface BiometricStatus {
    data object Available : BiometricStatus

    data object NotEnrolled : BiometricStatus

    data object NoHardware : BiometricStatus

    data object HardwareUnavailable : BiometricStatus

    data object SecurityUpdateRequired : BiometricStatus
}

@Singleton
class BiometricAuthManager
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val settingsRepository: SettingsRepository,
    ) {
        private val biometricManager = BiometricManager.from(context)

        private val _isAppLocked = MutableStateFlow(false)
        val isAppLocked: StateFlow<Boolean> = _isAppLocked.asStateFlow()

        private val _isChatUnlocked = MutableStateFlow(false)
        val isChatUnlocked: StateFlow<Boolean> = _isChatUnlocked.asStateFlow()

        private val _appLockPausedNotice = MutableStateFlow(false)
        val appLockPausedNotice: StateFlow<Boolean> = _appLockPausedNotice.asStateFlow()

        private var lastBackgroundTimestamp: Long = 0L

        fun checkBiometricAvailability(): BiometricStatus {
            val authenticators = BIOMETRIC_STRONG or DEVICE_CREDENTIAL
            return when (biometricManager.canAuthenticate(authenticators)) {
                BiometricManager.BIOMETRIC_SUCCESS -> BiometricStatus.Available
                BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricStatus.NotEnrolled
                BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> BiometricStatus.NoHardware
                BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> BiometricStatus.HardwareUnavailable
                BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED -> BiometricStatus.SecurityUpdateRequired
                else -> BiometricStatus.HardwareUnavailable
            }
        }

        fun isCredentialEnrollmentMissing(status: BiometricStatus = checkBiometricAvailability()): Boolean =
            status == BiometricStatus.NotEnrolled || status == BiometricStatus.NoHardware

        fun recoverIfCredentialsUnavailable(): Boolean {
            if (!settingsRepository.isAppLockEnabled || !isCredentialEnrollmentMissing()) {
                return false
            }
            Timber.w("Device screen lock or biometric credentials unavailable; pausing App Lock")
            settingsRepository.isAppLockEnabled = false
            _isAppLocked.value = false
            _isChatUnlocked.value = true
            _appLockPausedNotice.value = true
            return true
        }

        fun consumeAppLockPausedNotice() {
            _appLockPausedNotice.value = false
        }

        fun onAppBackgrounded(timestamp: Long = System.currentTimeMillis()) {
            lastBackgroundTimestamp = timestamp
        }

        fun onAppForegrounded(timestamp: Long = System.currentTimeMillis()) {
            if (!settingsRepository.isAppLockEnabled) {
                _isAppLocked.value = false
                return
            }
            if (recoverIfCredentialsUnavailable()) {
                return
            }

            val elapsed = timestamp - lastBackgroundTimestamp
            val gracePeriodMs = settingsRepository.appLockTimeout.durationMs
            val shouldRelock = lastBackgroundTimestamp == 0L || elapsed > gracePeriodMs

            if (settingsRepository.lockScope == LockScope.PRIVATE_CHATS_ONLY) {
                _isAppLocked.value = false
                if (shouldRelock) {
                    lockChat()
                }
            } else if (shouldRelock) {
                _isAppLocked.value = true
            }
        }

        fun unlockApp() {
            _isAppLocked.value = false
            _isChatUnlocked.value = true
        }

        fun lockApp() {
            if (!settingsRepository.isAppLockEnabled || recoverIfCredentialsUnavailable()) {
                return
            }
            _isAppLocked.value = true
            _isChatUnlocked.value = false
        }

        fun unlockChat() {
            _isChatUnlocked.value = true
        }

        fun lockChat() {
            _isChatUnlocked.value = false
        }

        fun isConversationLocked(
            @Suppress("UNUSED_PARAMETER") conversationId: String,
            @Suppress("UNUSED_PARAMETER") isMls: Boolean = false,
        ): Boolean {
            val isPrivateChatsScope =
                settingsRepository.isAppLockEnabled &&
                    settingsRepository.lockScope == LockScope.PRIVATE_CHATS_ONLY
            return isPrivateChatsScope && !recoverIfCredentialsUnavailable() && !_isChatUnlocked.value
        }
    }
