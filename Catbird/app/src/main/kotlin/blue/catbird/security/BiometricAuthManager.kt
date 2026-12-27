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

        fun onAppBackgrounded(timestamp: Long = System.currentTimeMillis()) {
            lastBackgroundTimestamp = timestamp
        }

        fun onAppForegrounded(timestamp: Long = System.currentTimeMillis()) {
            if (!settingsRepository.isAppLockEnabled) {
                _isAppLocked.value = false
                return
            }

            val elapsed = timestamp - lastBackgroundTimestamp
            val gracePeriodMs = settingsRepository.appLockTimeout.durationMs

            if (settingsRepository.lockScope == LockScope.PRIVATE_CHATS_ONLY) {
                _isAppLocked.value = false
                if (lastBackgroundTimestamp == 0L || elapsed > gracePeriodMs) {
                    lockChat()
                }
                return
            }

            // If fresh start (lastBackgroundTimestamp == 0) or elapsed exceeds grace period
            if (lastBackgroundTimestamp == 0L || elapsed > gracePeriodMs) {
                _isAppLocked.value = true
            }
        }

        fun unlockApp() {
            _isAppLocked.value = false
            _isChatUnlocked.value = true
        }

        fun lockApp() {
            if (settingsRepository.isAppLockEnabled) {
                _isAppLocked.value = true
                _isChatUnlocked.value = false
            }
        }

        fun unlockChat() {
            _isChatUnlocked.value = true
        }

        fun lockChat() {
            _isChatUnlocked.value = false
        }

        fun isConversationLocked(
            conversationId: String,
            isMls: Boolean,
        ): Boolean {
            if (!settingsRepository.isAppLockEnabled) return false
            if (settingsRepository.lockScope == LockScope.ENTIRE_APP) return false // Handled at entire app level
            if (settingsRepository.isMlsChatLockEnabled && isMls) return !_isChatUnlocked.value
            return settingsRepository.lockedConversationIds.contains(conversationId) && !_isChatUnlocked.value
        }
    }
