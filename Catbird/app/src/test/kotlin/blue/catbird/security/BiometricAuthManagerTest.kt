package blue.catbird.security

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.settings.AppLockTimeout
import blue.catbird.data.settings.LockScope
import blue.catbird.data.settings.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class BiometricAuthManagerTest {
    private lateinit var context: Context
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var authManager: BiometricAuthManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val keyguardManager = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        shadowOf(keyguardManager).setIsDeviceSecure(true)
        settingsRepository = SettingsRepository(context)
        // Reset settings
        settingsRepository.isAppLockEnabled = false
        settingsRepository.appLockTimeout = AppLockTimeout.IMMEDIATELY
        settingsRepository.lockScope = LockScope.ENTIRE_APP
        settingsRepository.isMlsChatLockEnabled = false
        settingsRepository.lockedConversationIds = emptySet()

        authManager = BiometricAuthManager(context, settingsRepository)
    }

    @Test
    fun testAppLockDisabled_NeverLocksOnForeground() {
        settingsRepository.isAppLockEnabled = false
        authManager.onAppForegrounded()
        assertFalse(authManager.isAppLocked.value)
    }

    @Test
    fun testAppLockEnabled_LocksOnFreshLaunch() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.ENTIRE_APP
        settingsRepository.appLockTimeout = AppLockTimeout.ONE_MINUTE

        // Fresh launch has lastBackgroundTimestamp == 0
        authManager.onAppForegrounded(timestamp = 100_000L)
        assertTrue(authManager.isAppLocked.value)

        authManager.unlockApp()
        assertFalse(authManager.isAppLocked.value)
    }

    @Test
    fun testAppLockGracePeriod_WithinTimeoutDoesNotLock() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.ENTIRE_APP
        settingsRepository.appLockTimeout = AppLockTimeout.ONE_MINUTE // 60,000 ms

        authManager.onAppBackgrounded(timestamp = 100_000L)
        // Resume 30 seconds later (within 60s grace period)
        authManager.onAppForegrounded(timestamp = 130_000L)

        assertFalse(authManager.isAppLocked.value)
    }

    @Test
    fun testAppLockGracePeriod_AfterTimeoutLocks() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.ENTIRE_APP
        settingsRepository.appLockTimeout = AppLockTimeout.ONE_MINUTE // 60,000 ms

        authManager.onAppBackgrounded(timestamp = 100_000L)
        // Resume 61 seconds later (exceeds 60s grace period)
        authManager.onAppForegrounded(timestamp = 161_000L)

        assertTrue(authManager.isAppLocked.value)
    }

    @Test
    fun testTimeoutDurations() {
        assertEquals(0L, AppLockTimeout.IMMEDIATELY.durationMs)
        assertEquals(60_000L, AppLockTimeout.ONE_MINUTE.durationMs)
        assertEquals(300_000L, AppLockTimeout.FIVE_MINUTES.durationMs)
        assertEquals(900_000L, AppLockTimeout.FIFTEEN_MINUTES.durationMs)
        assertEquals(3_600_000L, AppLockTimeout.ONE_HOUR.durationMs)
    }

    @Test
    fun testPrivateChatsOnlyScope_DoesNotLockWholeApp() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.PRIVATE_CHATS_ONLY

        authManager.onAppForegrounded(timestamp = 100_000L)
        assertFalse("App-level overlay should not show when scope is private chats only", authManager.isAppLocked.value)

        // Both encrypted chats and Bluesky DMs are locked immediately without any secondary toggle
        assertTrue(authManager.isConversationLocked("convo_mls_1", isMls = true))
        assertTrue(authManager.isConversationLocked("convo_bsky_1", isMls = false))

        authManager.unlockChat()
        assertFalse(authManager.isConversationLocked("convo_mls_1", isMls = true))
        assertFalse(authManager.isConversationLocked("convo_bsky_1", isMls = false))
    }

    @Test
    fun testMissingEnrollment_PreservesLockSettingAcrossRestartAndLaterEnrollment_EntireApp() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.ENTIRE_APP
        val frameworkBiometricManager =
            context.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
        val shadowBiometricManager = Shadow.extract<ShadowBiometricManager>(frameworkBiometricManager)
        shadowBiometricManager.setCanAuthenticate(false)

        // 1. Missing enrollment: protected content remains covered and saved setting is preserved
        authManager.onAppForegrounded(timestamp = 100_000L)
        assertTrue("Protected app content must stay covered when credentials are missing", authManager.isAppLocked.value)
        assertTrue("Saved App Lock setting must survive missing enrollment", settingsRepository.isAppLockEnabled)
        assertTrue(authManager.isCredentialEnrollmentMissing(authManager.biometricStatus.value))

        // 2. Simulated app restart while enrollment is still missing
        val restartedSettings = SettingsRepository(context)
        val restartedAuthManager = BiometricAuthManager(context, restartedSettings)
        assertTrue("Saved App Lock setting must survive process restart", restartedSettings.isAppLockEnabled)
        restartedAuthManager.onAppForegrounded(timestamp = 200_000L)
        assertTrue("Restarted app must keep protected content covered", restartedAuthManager.isAppLocked.value)
        assertTrue(restartedSettings.isAppLockEnabled)

        // 3. User enrolls device credential in settings and returns to Catbird
        shadowBiometricManager.setCanAuthenticate(true)
        restartedAuthManager.onAppForegrounded(timestamp = 210_000L)
        assertEquals(BiometricStatus.Available, restartedAuthManager.biometricStatus.value)
        assertTrue("Saved App Lock setting must survive later enrollment", restartedSettings.isAppLockEnabled)
        assertTrue("Content must remain locked until user authenticates", restartedAuthManager.isAppLocked.value)

        restartedAuthManager.unlockApp()
        assertFalse(restartedAuthManager.isAppLocked.value)
        assertTrue(restartedSettings.isAppLockEnabled)
    }

    @Test
    fun testMissingEnrollment_PreservesLockSettingAcrossRestartAndLaterEnrollment_PrivateChatsOnly() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.PRIVATE_CHATS_ONLY
        val frameworkBiometricManager =
            context.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
        val shadowBiometricManager = Shadow.extract<ShadowBiometricManager>(frameworkBiometricManager)
        shadowBiometricManager.setCanAuthenticate(false)

        // 1. Missing enrollment: both encrypted chats and Bluesky DMs stay covered and setting is preserved
        authManager.onAppForegrounded(timestamp = 100_000L)
        assertFalse(authManager.isAppLocked.value)
        assertTrue(authManager.isConversationLocked("convo_bsky_1", isMls = false))
        assertTrue(authManager.isConversationLocked("convo_mls_1", isMls = true))
        assertTrue("Saved App Lock setting must survive missing enrollment", settingsRepository.isAppLockEnabled)
        assertTrue(authManager.isCredentialEnrollmentMissing(authManager.biometricStatus.value))

        // 2. Simulated app restart while enrollment is still missing
        val restartedSettings = SettingsRepository(context)
        val restartedAuthManager = BiometricAuthManager(context, restartedSettings)
        assertTrue("Saved App Lock setting must survive process restart", restartedSettings.isAppLockEnabled)
        restartedAuthManager.onAppForegrounded(timestamp = 200_000L)
        assertTrue(restartedAuthManager.isConversationLocked("convo_bsky_1", isMls = false))
        assertTrue(restartedAuthManager.isConversationLocked("convo_mls_1", isMls = true))

        // 3. User enrolls device credential in settings and returns to Catbird
        shadowBiometricManager.setCanAuthenticate(true)
        assertEquals(BiometricStatus.Available, restartedAuthManager.refreshBiometricStatus())
        assertTrue("Saved App Lock setting must survive later enrollment", restartedSettings.isAppLockEnabled)
        assertTrue(restartedAuthManager.isConversationLocked("convo_bsky_1", isMls = false))
        assertTrue(restartedAuthManager.isConversationLocked("convo_mls_1", isMls = true))

        restartedAuthManager.unlockChat()
        assertFalse(restartedAuthManager.isConversationLocked("convo_bsky_1", isMls = false))
        assertFalse(restartedAuthManager.isConversationLocked("convo_mls_1", isMls = true))
        assertTrue(restartedSettings.isAppLockEnabled)
    }

    @Test
    fun testLockApp_PreservesLockSettingWhenCredentialsUnavailable() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.ENTIRE_APP
        val frameworkBiometricManager =
            context.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
        Shadow.extract<ShadowBiometricManager>(frameworkBiometricManager).setCanAuthenticate(false)

        authManager.lockApp()

        assertTrue(authManager.isAppLocked.value)
        assertTrue(settingsRepository.isAppLockEnabled)
        assertTrue(authManager.isCredentialEnrollmentMissing(authManager.biometricStatus.value))
    }

    @Test
    fun testPrivateChatsOnlyScope_ReLocksAfterBackgroundTimeout() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.PRIVATE_CHATS_ONLY
        settingsRepository.appLockTimeout = AppLockTimeout.ONE_MINUTE

        authManager.unlockChat()
        assertFalse(authManager.isConversationLocked("convo_mls_1", isMls = true))
        assertFalse(authManager.isConversationLocked("convo_bsky_1", isMls = false))

        // Within grace period -> stays unlocked
        authManager.onAppBackgrounded(timestamp = 100_000L)
        authManager.onAppForegrounded(timestamp = 130_000L)
        assertFalse(authManager.isAppLocked.value)
        assertFalse(authManager.isConversationLocked("convo_mls_1", isMls = true))
        assertFalse(authManager.isConversationLocked("convo_bsky_1", isMls = false))

        // Exceeds grace period -> re-locks private chats without locking entire app
        authManager.onAppBackgrounded(timestamp = 100_000L)
        authManager.onAppForegrounded(timestamp = 161_000L)
        assertFalse(authManager.isAppLocked.value)
        assertTrue(authManager.isConversationLocked("convo_mls_1", isMls = true))
        assertTrue(authManager.isConversationLocked("convo_bsky_1", isMls = false))
    }
}
