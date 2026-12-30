package blue.catbird.feature.settings

import blue.catbird.data.repository.NotificationPref
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.repository.PrefCategory
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.error.UiError
import blue.catbird.petrel.auth.gateway.GatewayException
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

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
        coEvery { prefsRepo.refresh() } returns Result.success(Unit)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `updatePref delegates to repository`() =
        runTest {
            val vm = NotificationSettingsViewModel(prefsRepo, settingsRepo)
            val pref = NotificationPref(push = true, list = false)

            coEvery { prefsRepo.update(any(), any()) } returns Result.success(Unit)

            vm.updatePref(PrefCategory.LIKE, pref)
            advanceUntilIdle()

            coVerify { prefsRepo.update(PrefCategory.LIKE, pref) }
            assertNull(vm.error.value)
        }

    @Test
    fun `error state is populated on update failure`() =
        runTest {
            val vm = NotificationSettingsViewModel(prefsRepo, settingsRepo)
            val pref = NotificationPref(push = true, list = false)

            coEvery { prefsRepo.update(any(), any()) } returns Result.failure(RuntimeException("Network error"))

            vm.updatePref(PrefCategory.LIKE, pref)
            advanceUntilIdle()

            assertNotNull(vm.error.value)
        }

    @Test
    fun `initial load with empty cache maps offline error and stops loading`() =
        runTest {
            prefsFlow.value = null
            coEvery { prefsRepo.refresh() } returns Result.failure(UnknownHostException("offline"))

            val vm = NotificationSettingsViewModel(prefsRepo, settingsRepo)
            advanceUntilIdle()

            assertFalse(vm.isLoading.value)
            assertFalse(vm.isRefreshing.value)
            assertEquals(UiError.Kind.OFFLINE, vm.loadError.value?.kind)
            assertTrue(vm.loadError.value?.isRetryable == true)
        }

    @Test
    fun `retry recovers from initial load failure and clears loadError`() =
        runTest {
            prefsFlow.value = null
            coEvery { prefsRepo.refresh() } returns Result.failure(SocketTimeoutException("timeout"))

            val vm = NotificationSettingsViewModel(prefsRepo, settingsRepo)
            advanceUntilIdle()

            assertEquals(UiError.Kind.TIMEOUT, vm.loadError.value?.kind)

            val loadedPrefs = mapOf(PrefCategory.LIKE to NotificationPref(push = true, list = true))
            coEvery { prefsRepo.refresh() } coAnswers {
                prefsFlow.value = loadedPrefs
                Result.success(Unit)
            }

            vm.retry()
            advanceUntilIdle()

            assertNull(vm.loadError.value)
            assertFalse(vm.isLoading.value)
            assertEquals(loadedPrefs, vm.preferences.value)
        }

    @Test
    fun `initial load maps session expired to non-retryable AUTH error`() =
        runTest {
            prefsFlow.value = null
            coEvery { prefsRepo.refresh() } returns Result.failure(GatewayException.SessionExpired())

            val vm = NotificationSettingsViewModel(prefsRepo, settingsRepo)
            advanceUntilIdle()

            assertFalse(vm.isLoading.value)
            assertEquals(UiError.Kind.AUTH, vm.loadError.value?.kind)
            assertEquals(false, vm.loadError.value?.isRetryable)
        }

    @Test
    fun `refresh with cached preferences preserves cache and sets dismissible loadError on failure`() =
        runTest {
            val cachedPrefs = mapOf(PrefCategory.LIKE to NotificationPref(push = true, list = true))
            prefsFlow.value = cachedPrefs
            val refreshDeferred = CompletableDeferred<Result<Unit>>()
            coEvery { prefsRepo.refresh() } coAnswers { refreshDeferred.await() }

            val vm = NotificationSettingsViewModel(prefsRepo, settingsRepo)
            advanceUntilIdle()
            assertFalse(vm.isLoading.value)

            vm.refresh()
            runCurrent()
            assertTrue(vm.isRefreshing.value)
            assertFalse(vm.isLoading.value)

            refreshDeferred.complete(Result.failure(IllegalStateException("HTTP 500")))
            advanceUntilIdle()

            assertFalse(vm.isRefreshing.value)
            assertEquals(cachedPrefs, vm.preferences.value)
            assertEquals(UiError.Kind.SERVER, vm.loadError.value?.kind)

            vm.dismissLoadError()
            assertNull(vm.loadError.value)
        }
}
