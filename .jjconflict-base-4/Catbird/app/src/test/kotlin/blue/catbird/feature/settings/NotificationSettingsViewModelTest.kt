package blue.catbird.feature.settings

import blue.catbird.data.repository.NotificationPref
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.repository.PrefCategory
import blue.catbird.data.settings.SettingsRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationSettingsViewModelTest {

    private val prefsRepo = mockk<NotificationPrefsRepository>(relaxed = true)
    private val settingsRepo = mockk<SettingsRepository>(relaxed = true)
    private val testDispatcher = StandardTestDispatcher()

    private val prefsFlow = MutableStateFlow<Map<PrefCategory, NotificationPref>?>(emptyMap())

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { prefsRepo.preferences } returns prefsFlow
        every { settingsRepo.observeNotifyDirectMessages() } returns flowOf(true)
        every { settingsRepo.notifyDirectMessages } returns true
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `updatePref delegates to repository`() = runTest {
        val vm = NotificationSettingsViewModel(prefsRepo, settingsRepo)
        val pref = NotificationPref(push = true, list = false)

        coEvery { prefsRepo.update(any(), any()) } returns Result.success(Unit)

        vm.updatePref(PrefCategory.LIKE, pref)
        advanceUntilIdle()

        coVerify { prefsRepo.update(PrefCategory.LIKE, pref) }
        assertNull(vm.error.value)
    }

    @Test
    fun `error state is populated on update failure`() = runTest {
        val vm = NotificationSettingsViewModel(prefsRepo, settingsRepo)
        val pref = NotificationPref(push = true, list = false)

        coEvery { prefsRepo.update(any(), any()) } returns Result.failure(RuntimeException("Network error"))

        vm.updatePref(PrefCategory.LIKE, pref)
        advanceUntilIdle()

        assertNotNull(vm.error.value)
    }
}
