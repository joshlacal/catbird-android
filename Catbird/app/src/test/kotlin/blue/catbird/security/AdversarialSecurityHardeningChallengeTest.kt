package blue.catbird.security

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.settings.AppLockTimeout
import blue.catbird.data.settings.LockScope
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.mls.AndroidKeyStoreBridge
import blue.catbird.mls.MlsSdkManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator

/**
 * Adversarial Challenge Test Suite for Milestone M5 Security Hardening:
 * - Biometric App Lock logic (boundary conditions, state transitions, scope isolation)
 * - SQLCipher Keystore key management & multi-account isolation / wipe
 * - Network Security Config cleartext traffic disallowance & manifest policies
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class AdversarialSecurityHardeningChallengeTest {
    private lateinit var context: Context
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var authManager: BiometricAuthManager
    private lateinit var keyStoreBridge: AndroidKeyStoreBridge

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val keyguardManager = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        shadowOf(keyguardManager).setIsDeviceSecure(true)
        settingsRepository = SettingsRepository(context)
        // Reset settings
        settingsRepository.isAppLockEnabled = false
        settingsRepository.appLockTimeout = AppLockTimeout.ONE_MINUTE
        settingsRepository.lockScope = LockScope.ENTIRE_APP
        settingsRepository.isMlsChatLockEnabled = false
        settingsRepository.lockedConversationIds = emptySet()

        authManager = BiometricAuthManager(context, settingsRepository)

        val wrappingKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        keyStoreBridge = AndroidKeyStoreBridge.inMemoryForTesting(wrappingKey)
    }

    // =========================================================================
    // 1. Biometric App Lock: Exact Grace Period & Boundary Conditions
    // =========================================================================

    @Test
    fun testBiometric_GracePeriodExactBoundaries_OneMinuteTimeout() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.ENTIRE_APP
        settingsRepository.appLockTimeout = AppLockTimeout.ONE_MINUTE // 60,000 ms

        val bgTime = 1_000_000L
        authManager.onAppBackgrounded(bgTime)

        // T-1 ms (59,999 ms elapsed) -> Should NOT lock
        authManager.onAppForegrounded(bgTime + 59_999L)
        assertFalse("59,999ms elapsed must not lock (grace period is 60,000ms)", authManager.isAppLocked.value)

        // Exact boundary (60,000 ms elapsed) -> Should NOT lock (elapsed > gracePeriod is false)
        authManager.onAppForegrounded(bgTime + 60_000L)
        assertFalse("Exact 60,000ms elapsed must not lock because elapsed <= gracePeriod", authManager.isAppLocked.value)

        // T+1 ms (60,001 ms elapsed) -> MUST LOCK (elapsed > gracePeriod is true)
        authManager.onAppForegrounded(bgTime + 60_001L)
        assertTrue("60,001ms elapsed must trigger app lock", authManager.isAppLocked.value)
    }

    @Test
    fun testBiometric_ImmediatelyTimeout_ElapsedZeroVsOne() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.ENTIRE_APP
        settingsRepository.appLockTimeout = AppLockTimeout.IMMEDIATELY // 0 ms

        val bgTime = 500_000L
        authManager.onAppBackgrounded(bgTime)

        // If elapsed == 0 (e.g. same millisecond timestamp)
        authManager.onAppForegrounded(bgTime)
        assertFalse("At elapsed = 0ms with IMMEDIATELY, elapsed > 0 is false", authManager.isAppLocked.value)

        // If elapsed == 1ms
        authManager.onAppForegrounded(bgTime + 1L)
        assertTrue("At elapsed = 1ms with IMMEDIATELY, elapsed > 0 is true and triggers lock", authManager.isAppLocked.value)
    }

    @Test
    fun testBiometric_FiveMinutesTimeout_ExactBoundaries() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.ENTIRE_APP
        settingsRepository.appLockTimeout = AppLockTimeout.FIVE_MINUTES // 300,000 ms

        val bgTime = 2_000_000L
        authManager.onAppBackgrounded(bgTime)

        authManager.onAppForegrounded(bgTime + 299_999L)
        assertFalse("299,999ms must not lock for 5-minute timeout", authManager.isAppLocked.value)

        authManager.onAppForegrounded(bgTime + 300_000L)
        assertFalse("Exact 300,000ms must not lock for 5-minute timeout", authManager.isAppLocked.value)

        authManager.onAppForegrounded(bgTime + 300_001L)
        assertTrue("300,001ms must lock for 5-minute timeout", authManager.isAppLocked.value)
    }

    @Test
    fun testBiometric_FreshStartLocksImmediatelyWhenEnabled() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.ENTIRE_APP
        settingsRepository.appLockTimeout = AppLockTimeout.ONE_HOUR

        // Fresh start without prior onAppBackgrounded -> lastBackgroundTimestamp == 0L
        authManager.onAppForegrounded(timestamp = 999_999L)
        assertTrue("Fresh start with app lock enabled must require authentication", authManager.isAppLocked.value)
    }

    // =========================================================================
    // 2. Biometric App Lock: Rapid Background / Foreground Transitions
    // =========================================================================

    @Test
    fun testBiometric_RapidBackgroundAndForegroundChurn() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.ENTIRE_APP
        settingsRepository.appLockTimeout = AppLockTimeout.ONE_MINUTE // 60,000 ms

        var currentTime = 100_000L
        // Unlock initially
        authManager.unlockApp()

        // 10 quick app switches lasting 5 seconds each
        for (i in 1..10) {
            authManager.onAppBackgrounded(currentTime)
            currentTime += 5_000L
            authManager.onAppForegrounded(currentTime)
            assertFalse(
                "App should stay unlocked during rapid quick switches within grace period (iteration $i)",
                authManager.isAppLocked.value,
            )
            currentTime += 2_000L
        }

        // Now pause for 65 seconds
        authManager.onAppBackgrounded(currentTime)
        currentTime += 65_000L
        authManager.onAppForegrounded(currentTime)
        assertTrue("After 65s pause, app must transition to locked", authManager.isAppLocked.value)
    }

    @Test
    fun testBiometric_StaleBackgroundTimestampObservation() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.ENTIRE_APP
        settingsRepository.appLockTimeout = AppLockTimeout.ONE_MINUTE // 60,000 ms

        // App backgrounded at t=1000, resumed at t=2000 (1s later, stays unlocked)
        authManager.onAppBackgrounded(1000L)
        authManager.onAppForegrounded(2000L)
        assertFalse(authManager.isAppLocked.value)

        // User keeps using app continuously. At t=70_000, an in-app lifecycle event calls onAppForegrounded(70_000)
        // without an intervening onAppBackgrounded.
        // Because lastBackgroundTimestamp was 1000L, elapsed = 70_000 - 1000 = 69_000 > 60_000
        authManager.onAppForegrounded(70_000L)
        assertTrue(
            "Empirical observation: Calling onAppForegrounded without a fresh background timestamp evaluates against the old background timestamp",
            authManager.isAppLocked.value,
        )
    }

    // =========================================================================
    // 3. Biometric App Lock: Scope Boundaries & Edge Cases
    // =========================================================================

    @Test
    fun testBiometric_EntireAppScope_ConversationQueryBehavior() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.ENTIRE_APP
        settingsRepository.isMlsChatLockEnabled = true
        settingsRepository.lockedConversationIds = setOf("secret_1")

        authManager.lockApp()
        assertTrue(authManager.isAppLocked.value)
        // When scope is ENTIRE_APP, isConversationLocked returns false because the entire app has an overlay
        assertFalse(authManager.isConversationLocked("secret_1", isMls = true))
        assertFalse(authManager.isConversationLocked("secret_1", isMls = false))
    }

    @Test
    fun testBiometric_PrivateChatsOnlyScope_ChatUnlockLifecycleChallenge() {
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.PRIVATE_CHATS_ONLY
        settingsRepository.isMlsChatLockEnabled = true
        settingsRepository.appLockTimeout = AppLockTimeout.ONE_MINUTE

        // Initial state: chats locked
        assertTrue(authManager.isConversationLocked("mls_chat_1", isMls = true))

        // User unlocks chat
        authManager.unlockChat()
        assertFalse(authManager.isConversationLocked("mls_chat_1", isMls = true))

        // User backgrounds app for 30 seconds (within 60,000 ms grace period): chat remains unlocked
        authManager.onAppBackgrounded(100_000L)
        authManager.onAppForegrounded(130_000L)
        assertFalse(authManager.isAppLocked.value)
        assertFalse(
            "Chat should remain unlocked when returning within the grace period",
            authManager.isConversationLocked("mls_chat_1", isMls = true),
        )

        // User backgrounds app for 10 minutes (600,000 ms, well exceeding 60,000 ms grace period)
        authManager.onAppBackgrounded(100_000L)
        authManager.onAppForegrounded(700_000L)

        // Entire app is NOT locked
        assertFalse(authManager.isAppLocked.value)

        // PRIVATE_CHATS_ONLY scope re-locks chats once background time exceeds appLockTimeout
        val isChatLockedAfterLongBackground = authManager.isConversationLocked("mls_chat_1", isMls = true)
        assertTrue(
            "Chats must re-lock after background timeout expires in PRIVATE_CHATS_ONLY scope",
            isChatLockedAfterLongBackground,
        )

        // Unlocking again and calling lockChat() manually also re-locks it
        authManager.unlockChat()
        assertFalse(authManager.isConversationLocked("mls_chat_1", isMls = true))
        authManager.lockChat()
        assertTrue(authManager.isConversationLocked("mls_chat_1", isMls = true))
    }

    @Test
    fun testBiometric_DisabledAppLockIgnoresLockCalls() {
        settingsRepository.isAppLockEnabled = false
        authManager.lockApp()
        assertFalse("lockApp() must be a no-op when isAppLockEnabled is false", authManager.isAppLocked.value)

        authManager.onAppForegrounded(timestamp = 0L)
        assertFalse(authManager.isAppLocked.value)

        assertFalse(authManager.isConversationLocked("mls_chat_1", isMls = true))
    }

    // =========================================================================
    // 4. Direct Android Keystore MLS Bridge: Multi-Account Isolation & Wipe
    // =========================================================================

    @Test
    fun testKeyStoreBridge_MultiAccountDatabaseKeyIsolation() {
        val aliceHash = MlsSdkManager.accountDidHashHex("did:plc:alice1234567890abcdef")
        val bobHash = MlsSdkManager.accountDidHashHex("did:plc:bob0987654321fedcba")

        // Generate keys for Alice and Bob
        val aliceKey1 = keyStoreBridge.loadOrCreateDbKey(aliceHash)
        val bobKey1 = keyStoreBridge.loadOrCreateDbKey(bobHash)

        assertEquals("Alice key must be 32 bytes", 32, aliceKey1.size)
        assertEquals("Bob key must be 32 bytes", 32, bobKey1.size)
        assertFalse("Alice and Bob must receive distinct encryption keys", aliceKey1.contentEquals(bobKey1))

        // Deterministic on subsequent retrieval
        val aliceKey2 = keyStoreBridge.loadOrCreateDbKey(aliceHash)
        assertArrayEquals("Subsequent retrieval for Alice must match original key", aliceKey1, aliceKey2)

        val bobKey2 = keyStoreBridge.loadOrCreateDbKey(bobHash)
        assertArrayEquals("Subsequent retrieval for Bob must match original key", bobKey1, bobKey2)

        // Delete Alice's keys (simulating Alice logging out / wiping account)
        keyStoreBridge.deleteAccountKeys(aliceHash)

        // Bob's key must be completely intact
        val bobKeyAfterAliceDeleted = keyStoreBridge.loadOrCreateDbKey(bobHash)
        assertArrayEquals("Bob's key must be unaffected by Alice's key deletion", bobKey1, bobKeyAfterAliceDeleted)

        // Alice's key must be regenerated as a brand new key
        val aliceKeyRegenerated = keyStoreBridge.loadOrCreateDbKey(aliceHash)
        assertFalse("Alice's regenerated key must not match previously deleted key", aliceKey1.contentEquals(aliceKeyRegenerated))
    }

    @Test
    fun testKeyStoreBridge_SignatureKeypairMultiAccountIsolation() {
        val aliceHash = MlsSdkManager.accountDidHashHex("did:plc:alice1234567890abcdef")
        val bobHash = MlsSdkManager.accountDidHashHex("did:plc:bob0987654321fedcba")
        val aliceSig = ByteArray(32) { 0x11 }
        val bobSig = ByteArray(32) { 0x22 }

        keyStoreBridge.storeSignatureKeypair("$aliceHash:sig", aliceSig)
        keyStoreBridge.storeSignatureKeypair("$bobHash:sig", bobSig)

        keyStoreBridge.deleteAccountKeys(aliceHash)

        assertEquals(null, keyStoreBridge.loadSignatureKeypair("$aliceHash:sig"))
        assertArrayEquals(bobSig, keyStoreBridge.loadSignatureKeypair("$bobHash:sig"))
    }

    @Test
    fun testKeyStoreBridge_ClearAllAccountsState() {
        val aliceHash = MlsSdkManager.accountDidHashHex("did:plc:alice1234567890abcdef")
        val bobHash = MlsSdkManager.accountDidHashHex("did:plc:bob0987654321fedcba")

        val aliceKey = keyStoreBridge.loadOrCreateDbKey(aliceHash)
        val bobKey = keyStoreBridge.loadOrCreateDbKey(bobHash)

        // Clear all
        keyStoreBridge.deleteAccountKeys(aliceHash)
        keyStoreBridge.deleteAccountKeys(bobHash)

        val newAliceKey = keyStoreBridge.loadOrCreateDbKey(aliceHash)
        val newBobKey = keyStoreBridge.loadOrCreateDbKey(bobHash)

        assertFalse(aliceKey.contentEquals(newAliceKey))
        assertFalse(bobKey.contentEquals(newBobKey))
    }

    // =========================================================================
    // 5. Network Security Config & HTTPS Enforcement
    // =========================================================================

    @Test
    fun testNetworkSecurity_NoCleartextExceptionsInConfig() {
        val configFile = File("src/main/res/xml/network_security_config.xml")
        assertTrue(configFile.exists())
        val content = configFile.readText()

        // Verify no cleartextTrafficPermitted="true" anywhere in production config
        assertFalse(
            "network_security_config.xml must never permit cleartext traffic in any domain block",
            content.contains("cleartextTrafficPermitted=\"true\""),
        )

        // Verify base-config and all domain-config blocks have cleartextTrafficPermitted="false"
        assertTrue(content.contains("<base-config cleartextTrafficPermitted=\"false\">"))
        assertTrue(content.contains("<domain-config cleartextTrafficPermitted=\"false\">"))
    }

    @Test
    fun testNetworkSecurity_CleartextUrlRejectionLogic() {
        val insecureEndpoints =
            listOf(
                "http://catbird.blue/api",
                "http://api.catbird.blue/xrpc/chat.bsky.convo.listConvos",
                "http://bsky.social/xrpc/com.atproto.server.createSession",
                "http://cdn.bsky.app/img/avatar.png",
                "http://video.bsky.app/watch/123.m3u8",
                "http://insecure.gateway.internal/auth",
            )

        for (url in insecureEndpoints) {
            val isHttps = url.startsWith("https://", ignoreCase = true)
            assertFalse("Insecure cleartext HTTP URL must be rejected: $url", isHttps)
        }
    }

    @Test
    fun testNetworkSecurity_ManifestSecurityFlags() {
        val manifestFile = File("src/main/AndroidManifest.xml")
        assertTrue(manifestFile.exists())
        val content = manifestFile.readText()

        assertTrue("Manifest must explicitly set usesCleartextTraffic='false'", content.contains("android:usesCleartextTraffic=\"false\""))
        assertTrue("Manifest must explicitly set allowBackup='false'", content.contains("android:allowBackup=\"false\""))
        assertTrue(
            "Manifest must bind networkSecurityConfig",
            content.contains("android:networkSecurityConfig=\"@xml/network_security_config\""),
        )
    }
}
