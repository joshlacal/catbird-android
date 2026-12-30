package blue.catbird.data.repository

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.settings.SettingsRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FollowProgressGuideRepositoryTest {
    @Test
    fun unhydratedAccountDefaultsToHiddenUntilSynced() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val settingsRepository = SettingsRepository(context)
            val currentDid = MutableStateFlow<String?>("did:plc:unhydrated")
            val accountManager = mockk<AccountManager>(relaxed = true)
            every { accountManager.currentDid } returns currentDid

            val repository = FollowProgressGuideRepository(settingsRepository, accountManager)

            val initial = repository.observeState().first()
            assertEquals(0, initial.followCount)
            assertFalse("Unhydrated account must not show 0/10 card", initial.isHydrated)
            assertFalse("Unhydrated account must have isVisible == false", initial.isVisible)
            assertFalse(initial.isDismissed)

            val current = repository.currentState()
            assertFalse(current.isHydrated)
            assertFalse(current.isVisible)
        }

    @Test
    fun syncFollowCount_handlesEstablishedAndNewAccountsAndUnfollow() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val settingsRepository = SettingsRepository(context)
            val currentDid = MutableStateFlow<String?>("did:plc:established")
            val accountManager = mockk<AccountManager>(relaxed = true)
            every { accountManager.currentDid } returns currentDid

            val repository = FollowProgressGuideRepository(settingsRepository, accountManager)

            val established = repository.syncFollowCount("did:plc:established", 25)
            assertEquals(10, established.followCount)
            assertTrue(established.isHydrated)
            assertTrue(established.isComplete)
            assertTrue(established.isDismissed)
            assertFalse(established.isVisible)

            // Switching to a new account keeps it hidden until its profile is synced
            currentDid.value = "did:plc:newuser"
            val beforeSync = repository.observeState().first()
            assertFalse(beforeSync.isHydrated)
            assertFalse(beforeSync.isVisible)

            val synced = repository.syncFollowCount("did:plc:newuser", 4)
            assertEquals(4, synced.followCount)
            assertTrue(synced.isHydrated)
            assertFalse(synced.isDismissed)
            assertTrue(synced.isVisible)

            val observed = repository.observeState().first()
            assertEquals(4, observed.followCount)
            assertTrue(observed.isVisible)

            val afterUnfollow = repository.recordUnfollow("did:plc:newuser")
            assertEquals(3, afterUnfollow.followCount)
            assertTrue(afterUnfollow.isVisible)

            repeat(5) {
                repository.recordUnfollow("did:plc:newuser")
            }
            val floored = repository.currentState("did:plc:newuser")
            assertEquals(0, floored.followCount)
            assertTrue(floored.isHydrated)
            assertTrue(floored.isVisible)
        }

    @Test
    fun recordFollow_incrementsPerDidAndAutoDismissesAtTen() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val settingsRepository = SettingsRepository(context)
            val currentDid = MutableStateFlow<String?>("did:plc:alice")
            val accountManager = mockk<AccountManager>(relaxed = true)
            every { accountManager.currentDid } returns currentDid

            val repository = FollowProgressGuideRepository(settingsRepository, accountManager)

            val initial = repository.syncFollowCount("did:plc:alice", 0)
            assertEquals(0, initial.followCount)
            assertTrue(initial.isHydrated)
            assertTrue(initial.isVisible)
            assertFalse(initial.isDismissed)

            repeat(9) { index ->
                val state = repository.recordFollow()
                assertEquals(index + 1, state.followCount)
                assertTrue("Guide should remain visible before 10 follows", state.isVisible)
                assertFalse(state.isDismissed)
            }

            val tenth = repository.recordFollow()
            assertEquals(10, tenth.followCount)
            assertTrue(tenth.isComplete)
            assertTrue(tenth.isDismissed)
            assertFalse("Guide should auto-dismiss at 10 follows", tenth.isVisible)

            // Switching to a second account starts unhydrated and independent
            currentDid.value = "did:plc:bob"
            val bobInitial = repository.observeState().first()
            assertEquals(0, bobInitial.followCount)
            assertFalse(bobInitial.isHydrated)
            assertFalse(bobInitial.isVisible)

            repository.syncFollowCount("did:plc:bob", 2)
            val bobHydrated = repository.observeState().first()
            assertEquals(2, bobHydrated.followCount)
            assertTrue(bobHydrated.isVisible)

            // Dismissing Bob does not affect Alice's count
            repository.dismiss()
            val bobDismissed = repository.observeState().first()
            assertFalse(bobDismissed.isVisible)
            assertTrue(bobDismissed.isDismissed)
            assertEquals(10, repository.currentState("did:plc:alice").followCount)
        }
}
