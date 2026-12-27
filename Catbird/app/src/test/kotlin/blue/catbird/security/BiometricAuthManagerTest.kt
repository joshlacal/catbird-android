package blue.catbird.security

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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class BiometricAuthManagerTest {
    private lateinit var context: Context
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var authManager: BiometricAuthManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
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
        settingsRepository.isMlsChatLockEnabled = true

        authManager.onAppForegrounded(timestamp = 100_000L)
        assertFalse("App-level overlay should not show when scope is private chats only", authManager.isAppLocked.value)

        // But MLS conversation is locked until unlocked
        assertTrue(authManager.isConversationLocked("convo_mls_1", isMls = true))
        assertFalse(authManager.isConversationLocked("convo_bsky_1", isMls = false))

        authManager.unlockChat()
        assertFalse(authManager.isConversationLocked("convo_mls_1", isMls = true))
    }

    @Test
    fun testPerConversationLocking() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.PRIVATE_CHATS_ONLY
        settingsRepository.isMlsChatLockEnabled = false
        settingsRepository.lockedConversationIds = setOf("secret_convo")

        authManager.lockChat()
        assertTrue(authManager.isConversationLocked("secret_convo", isMls = false))
        assertFalse(authManager.isConversationLocked("public_convo", isMls = false))

        authManager.unlockChat()
        assertFalse(authManager.isConversationLocked("secret_convo", isMls = false))
    }

    @Test
    fun testPrivateChatsOnlyScope_ReLocksAfterBackgroundTimeout() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.PRIVATE_CHATS_ONLY
        settingsRepository.isMlsChatLockEnabled = true
        settingsRepository.appLockTimeout = AppLockTimeout.ONE_MINUTE

        authManager.unlockChat()
        assertFalse(authManager.isConversationLocked("convo_mls_1", isMls = true))

        // Within grace period -> stays unlocked
        authManager.onAppBackgrounded(timestamp = 100_000L)
        authManager.onAppForegrounded(timestamp = 130_000L)
        assertFalse(authManager.isAppLocked.value)
        assertFalse(authManager.isConversationLocked("convo_mls_1", isMls = true))

        // Exceeds grace period -> re-locks private chats without locking entire app
        authManager.onAppBackgrounded(timestamp = 100_000L)
        authManager.onAppForegrounded(timestamp = 161_000L)
        assertFalse(authManager.isAppLocked.value)
        assertTrue(authManager.isConversationLocked("convo_mls_1", isMls = true))
    }
}
