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
    fun recordFollow_incrementsPerDidAndAutoDismissesAtTen() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val settingsRepository = SettingsRepository(context)
            val currentDid = MutableStateFlow<String?>("did:plc:alice")
            val accountManager = mockk<AccountManager>(relaxed = true)
            every { accountManager.currentDid } returns currentDid

            val repository = FollowProgressGuideRepository(settingsRepository, accountManager)

            val initial = repository.observeState().first()
            assertEquals(0, initial.followCount)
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

            // Switching to a second account starts with independent progress at 0
            currentDid.value = "did:plc:bob"
            val bobState = repository.observeState().first()
            assertEquals(0, bobState.followCount)
            assertTrue(bobState.isVisible)
            assertFalse(bobState.isDismissed)

            // Dismissing Bob does not affect Alice's count
            repository.dismiss()
            val bobDismissed = repository.observeState().first()
            assertFalse(bobDismissed.isVisible)
            assertTrue(bobDismissed.isDismissed)
            assertEquals(10, repository.currentState("did:plc:alice").followCount)
        }
}
