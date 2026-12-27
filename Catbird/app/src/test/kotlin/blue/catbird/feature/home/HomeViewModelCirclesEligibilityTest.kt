package blue.catbird.feature.home

import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.Account
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.feed.SavedFeedsHydrator
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.circles.data.CircleAvailability
import blue.catbird.feature.circles.data.CircleCapabilitiesInfo
import blue.catbird.feature.circles.data.CircleReadRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelCirclesEligibilityTest {
    private val dispatcher = StandardTestDispatcher()
    private val authState = MutableStateFlow<AuthState>(AuthState.Loading)
    private val scopeUpgradeVersion = MutableStateFlow(0L)
    private val pdsSupportsSpacesByDid = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    private val mlsChatEnabled = MutableStateFlow(true)
    private val accounts = MutableStateFlow<List<Account>>(emptyList())
    private val currentDid = MutableStateFlow<String?>(null)
    private val observedCapsByDid = mutableMapOf<String, MutableStateFlow<CircleCapabilitiesInfo?>>()

    private val hydrator = mockk<SavedFeedsHydrator>()
    private val settingsRepository = mockk<SettingsRepository>(relaxed = true)
    private val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
    private val accountManager = mockk<AccountManager>(relaxed = true)
    private val authRepository = mockk<AuthRepository>()
    private val profileRepository = mockk<ProfileRepository>(relaxed = true)
    private val circleReadRepository = mockk<CircleReadRepository>(relaxed = true)

    private var viewModel: HomeViewModel? = null

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { hydrator.pinnedFeedInfos() } returns flowOf(Result.success(emptyList()))
        every { hydrator.savedFeedInfos() } returns flowOf(Result.success(emptyList()))
        every { accountManager.accounts } returns accounts
        every { accountManager.currentDid } returns currentDid
        every { authRepository.authState } returns authState
        every { authRepository.scopeUpgradeVersion } returns scopeUpgradeVersion
        every { authRepository.pdsSupportsSpacesByDid } returns pdsSupportsSpacesByDid
        every { settingsRepository.observeMlsChatEnabled() } returns mlsChatEnabled
        every { circleReadRepository.observeCapabilities(any()) } answers {
            observedFlowFor(firstArg())
        }
        coEvery { profileRepository.getProfile(any()) } returns Result.failure(IllegalStateException("unused"))
    }

    @After
    fun tearDown() {
        viewModel?.viewModelScope?.cancel()
        Dispatchers.resetMain()
    }

    private fun observedFlowFor(did: String): MutableStateFlow<CircleCapabilitiesInfo?> =
        observedCapsByDid.getOrPut(did) { MutableStateFlow(null) }

    private fun createViewModel(): HomeViewModel =
        HomeViewModel(
            hydrator = hydrator,
            settingsRepository = settingsRepository,
            preferencesRepository = preferencesRepository,
            accountManager = accountManager,
            authRepository = authRepository,
            profileRepository = profileRepository,
            circleReadRepository = circleReadRepository,
        ).also { viewModel = it }

    @Test
    fun startsHiddenAndShowsWhenAvailableOrAccessRequired() =
        runTest(dispatcher) {
            val did = "did:plc:supportedaccount"
            val available = CircleCapabilitiesInfo(CircleAvailability.Available)
            coEvery { circleReadRepository.resolveCapabilities(did, null, false) } coAnswers {
                observedFlowFor(did).value = available
                available
            }
            val vm = createViewModel()
            assertFalse(vm.uiState.value.circlesEntryVisible)

            authState.value = AuthState.Authenticated(did)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.circlesEntryVisible)

            // AccessRequired accounts still see the Circles entry so they can opt in.
            val accessRequired = CircleCapabilitiesInfo(CircleAvailability.AccessRequired)
            observedFlowFor(did).value = accessRequired
            advanceUntilIdle()
            assertTrue(vm.uiState.value.circlesEntryVisible)
        }

    @Test
    fun staysHiddenForUnsupportedDisabledAndErrors() =
        runTest(dispatcher) {
            val unsupportedDid = "did:plc:standardbsky"
            val disabledDid = "did:plc:disabledcircles"
            val errorDid = "did:plc:networkerror"
            coEvery { circleReadRepository.resolveCapabilities(unsupportedDid, null, false) } coAnswers {
                CircleCapabilitiesInfo(CircleAvailability.Unsupported).also { observedFlowFor(unsupportedDid).value = it }
            }
            coEvery { circleReadRepository.resolveCapabilities(disabledDid, null, false) } coAnswers {
                CircleCapabilitiesInfo(CircleAvailability.Disabled).also { observedFlowFor(disabledDid).value = it }
            }
            coEvery { circleReadRepository.resolveCapabilities(errorDid, null, false) } throws IllegalStateException("offline")

            val vm = createViewModel()

            authState.value = AuthState.Authenticated(unsupportedDid)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.circlesEntryVisible)

            authState.value = AuthState.Authenticated(disabledDid)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.circlesEntryVisible)

            authState.value = AuthState.Authenticated(errorDid)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.circlesEntryVisible)
        }

    @Test
    fun reusesFalsePdsSpacesEvidenceWithoutBlocking() =
        runTest(dispatcher) {
            val did = "did:plc:bskystandard"
            pdsSupportsSpacesByDid.value = mapOf(did to false)
            coEvery { circleReadRepository.resolveCapabilities(did, false, false) } returns
                CircleCapabilitiesInfo(CircleAvailability.Unsupported)

            val vm = createViewModel()
            authState.value = AuthState.Authenticated(did)
            advanceUntilIdle()

            assertFalse(vm.uiState.value.circlesEntryVisible)
            coVerify(exactly = 1) { circleReadRepository.resolveCapabilities(did, false, false) }
        }

    @Test
    fun switchingAccountsImmediatelyHidesShortcutCancelsInFlightProbeAndInvalidatesPriorDid() =
        runTest(dispatcher) {
            val supportedDid = "did:plc:supported1"
            val unsupportedDid = "did:plc:unsupported2"
            val available = CircleCapabilitiesInfo(CircleAvailability.Available)
            val pendingProbe = CompletableDeferred<CircleCapabilitiesInfo>()

            coEvery { circleReadRepository.resolveCapabilities(supportedDid, null, false) } coAnswers {
                observedFlowFor(supportedDid).value = available
                available
            }
            coEvery { circleReadRepository.resolveCapabilities(unsupportedDid, null, false) } coAnswers {
                pendingProbe.await()
            }

            val vm = createViewModel()
            authState.value = AuthState.Authenticated(supportedDid)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.circlesEntryVisible)

            // Switch to unsupported account whose probe is still in-flight: shortcut hides immediately.
            authState.value = AuthState.Authenticated(unsupportedDid)
            runCurrent()
            assertFalse(vm.uiState.value.circlesEntryVisible)
            verify { circleReadRepository.invalidateCapabilities(supportedDid) }

            // Complete the probe as Unsupported; shortcut remains hidden.
            pendingProbe.complete(CircleCapabilitiesInfo(CircleAvailability.Unsupported))
            advanceUntilIdle()
            assertFalse(vm.uiState.value.circlesEntryVisible)
        }

    @Test
    fun scopeUpgradeInvalidatesCacheAndReprobes() =
        runTest(dispatcher) {
            val did = "did:plc:upgrading"
            val initial = CircleCapabilitiesInfo(CircleAvailability.Unsupported)
            val upgraded = CircleCapabilitiesInfo(CircleAvailability.Available)
            var callCount = 0
            coEvery { circleReadRepository.resolveCapabilities(did, null, false) } coAnswers {
                val result = if (callCount++ == 0) initial else upgraded
                observedFlowFor(did).value = result
                result
            }

            val vm = createViewModel()
            authState.value = AuthState.Authenticated(did)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.circlesEntryVisible)

            scopeUpgradeVersion.value = 1L
            advanceUntilIdle()
            verify { circleReadRepository.invalidateCapabilities(did) }
            assertTrue(vm.uiState.value.circlesEntryVisible)
        }

    @Test
    fun doesNotProbeSpacesWhenMlsOptInDisabledUntilEnabled() =
        runTest(dispatcher) {
            val did = "did:plc:defaultoff"
            mlsChatEnabled.value = false
            val available = CircleCapabilitiesInfo(CircleAvailability.Available)
            coEvery { circleReadRepository.resolveCapabilities(did, null, false) } coAnswers {
                observedFlowFor(did).value = available
                available
            }

            val vm = createViewModel()
            authState.value = AuthState.Authenticated(did)
            advanceUntilIdle()

            assertFalse(vm.uiState.value.circlesEntryVisible)
            coVerify(exactly = 0) { circleReadRepository.resolveCapabilities(any(), any(), any()) }

            // Enabling MLS/Spaces opt-in resolves capabilities and reveals Circles if available.
            mlsChatEnabled.value = true
            advanceUntilIdle()
            coVerify(exactly = 1) { circleReadRepository.resolveCapabilities(did, null, false) }
            assertTrue(vm.uiState.value.circlesEntryVisible)
        }
}
