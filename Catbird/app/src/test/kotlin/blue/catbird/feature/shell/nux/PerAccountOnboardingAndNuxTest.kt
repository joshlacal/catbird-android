package blue.catbird.feature.shell.nux

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.settings.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PerAccountOnboardingAndNuxTest {
    @Test
    fun legacyGlobalOnboardingMigratesOnceToFirstAccountAndNotSecondAccount() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settings = SettingsRepository(context)

        // Simulate existing signed-in user before per-DID migration
        settings.onboardingCompleted = true

        assertTrue(
            "Existing account must migrate legacy global onboardingCompleted=true",
            settings.isOnboardingCompleted("did:plc:existing"),
        )
        assertFalse(
            "Second account added via ADD_ACCOUNT must NOT inherit legacy global onboardingCompleted",
            settings.isOnboardingCompleted("did:plc:second"),
        )

        // Completing onboarding for second account persists independently
        settings.setOnboardingCompleted("did:plc:second", true)
        assertTrue(settings.isOnboardingCompleted("did:plc:second"))
        assertTrue(settings.isOnboardingCompleted("did:plc:existing"))
        assertFalse(settings.isOnboardingCompleted("did:plc:third"))
    }

    @Test
    fun dismissNuxSnoozesForThreeHoursWithoutMarkingCompletedAndScopesByDid() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settings = SettingsRepository(context)

        var now = 1_000_000L
        var activeDid: String? = "did:plc:alice"
        val nuxManager =
            NuxManager(
                settingsRepository = settings,
                activeDidProvider = { activeDid },
                clock = { now },
            )

        assertEquals(NuxItem.BOOKMARKS, nuxManager.getNextEligibleNux())

        // Tapping Not Now calls dismissNux -> snoozes for 3 hours, does NOT mark completed
        nuxManager.dismissNux(NuxItem.BOOKMARKS)
        assertTrue(settings.getCompletedNuxs("did:plc:alice").isEmpty())
        assertNull("NUX should be suppressed during 3-hour snooze window", nuxManager.getNextEligibleNux())

        // Switching to Bob is unaffected by Alice's snooze
        activeDid = "did:plc:bob"
        assertEquals(NuxItem.BOOKMARKS, nuxManager.getNextEligibleNux())

        // Back to Alice: after 3 hours, BOOKMARKS is eligible again
        activeDid = "did:plc:alice"
        now += NuxManager.SNOOZE_DURATION_MS
        assertEquals(NuxItem.BOOKMARKS, nuxManager.getNextEligibleNux())

        // Tapping Got It marks BOOKMARKS completed and snoozes for 3 hours
        nuxManager.markNuxCompleted(NuxItem.BOOKMARKS)
        assertTrue(NuxItem.BOOKMARKS.key in settings.getCompletedNuxs("did:plc:alice"))
        assertNull(nuxManager.getNextEligibleNux())

        now += NuxManager.SNOOZE_DURATION_MS
        assertEquals(NuxItem.INVITE_FRIENDS, nuxManager.getNextEligibleNux())
    }
}
