package blue.catbird.feature.settings.prefs

import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.prefs.AccountPreferencesSnapshot
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.FeedViewPrefs
import blue.catbird.data.prefs.model.InterestCatalog
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.data.prefs.model.ThreadViewPrefs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InterestsSettingsViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
    private val authRepository = mockk<AuthRepository>(relaxed = true)
    private lateinit var preferencesFlow: MutableStateFlow<BskyPreferences>
    private lateinit var preferencesSnapshotFlow: MutableStateFlow<AccountPreferencesSnapshot?>
    private lateinit var authStateFlow: MutableStateFlow<AuthState>

    private fun createPreferences(interests: List<String> = emptyList()): BskyPreferences =
        BskyPreferences(
            moderationPrefs =
                ModerationPrefs(
                    adultContentEnabled = false,
                    labels = emptyMap(),
                    labelersPrefs = emptyMap(),
                    labelers = emptyList(),
                    mutedWords = emptyList(),
                    hiddenPosts = emptySet(),
                ),
            savedFeeds = emptyList(),
            feedViewPrefs = FeedViewPrefs(),
            threadViewPrefs = ThreadViewPrefs(sort = "hotness", treeViewEnabled = false),
            interests = interests,
            birthDate = null,
            verificationHideBadges = false,
            postInteractionSettings = null,
            passthrough = emptyList(),
        )

    private fun emitAccountPreferences(
        did: String,
        interests: List<String>,
    ) {
        val prefs = createPreferences(interests = interests)
        preferencesFlow.value = prefs
        preferencesSnapshotFlow.value = AccountPreferencesSnapshot(accountDid = did, preferences = prefs)
    }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        val initialPrefs = createPreferences()
        preferencesFlow = MutableStateFlow(initialPrefs)
        preferencesSnapshotFlow =
            MutableStateFlow(AccountPreferencesSnapshot(accountDid = ALICE_DID, preferences = initialPrefs))
        authStateFlow = MutableStateFlow(AuthState.Authenticated(ALICE_DID))
        every { preferencesRepository.preferences } returns preferencesFlow
        every { preferencesRepository.preferencesSnapshot } returns preferencesSnapshotFlow
        every { authRepository.authState } returns authStateFlow
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial load reflects saved interests from preferences`() =
        runTest(testDispatcher) {
            emitAccountPreferences(ALICE_DID, listOf("tech", "science", "music"))

            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, backgroundScope)
            backgroundScope.launch { vm.uiState.collect {} }
            advanceUntilIdle()

            assertEquals(setOf("tech", "science", "music"), vm.uiState.value.selectedInterests)
            assertFalse(vm.uiState.value.isLoading)
            assertTrue(
                vm.uiState.value.legacyInterests
                    .isEmpty(),
            )
            assertEquals(24, InterestCatalog.CANONICAL_TAGS.size)
            assertFalse("travel" in InterestCatalog.CANONICAL_TAG_IDS)
        }

    @Test
    fun `toggle updates optimistic state immediately and debounces setInterests by 1500ms`() =
        runTest(testDispatcher) {
            emitAccountPreferences(ALICE_DID, listOf("news"))
            coEvery { preferencesRepository.setInterests(any(), any()) } coAnswers {
                emitAccountPreferences(secondArg() ?: ALICE_DID, firstArg())
                Result.success(Unit)
            }

            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, backgroundScope)
            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()

            vm.toggleInterest("tech")
            runCurrent()
            assertEquals(setOf("news", "tech"), vm.uiState.value.selectedInterests)

            // Rapid second toggle before debounce window elapses should coalesce into a single save
            advanceTimeBy(1000L)
            coVerify(exactly = 0) { preferencesRepository.setInterests(any(), any()) }

            vm.toggleInterest("art")
            runCurrent()
            assertEquals(setOf("news", "tech", "art"), vm.uiState.value.selectedInterests)

            advanceTimeBy(1499L)
            runCurrent()
            coVerify(exactly = 0) { preferencesRepository.setInterests(any(), any()) }

            advanceTimeBy(1L)
            advanceUntilIdle()
            coVerify(exactly = 1) {
                preferencesRepository.setInterests(
                    listOf("news", "tech", "art"),
                    expectedDid = ALICE_DID,
                )
            }
            assertEquals(setOf("news", "tech", "art"), vm.uiState.value.selectedInterests)
        }

    @Test
    fun `failure rolls back optimistic state and emits toast event`() =
        runTest(testDispatcher) {
            emitAccountPreferences(ALICE_DID, listOf("news"))
            coEvery { preferencesRepository.setInterests(any(), any()) } returns
                Result.failure(RuntimeException("network error"))

            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, backgroundScope)
            val toasts = mutableListOf<String>()
            backgroundScope.launch { vm.uiState.collect {} }
            backgroundScope.launch { vm.toastEvents.collect { toasts.add(it) } }
            runCurrent()

            vm.toggleInterest("gaming")
            runCurrent()
            assertEquals(setOf("news", "gaming"), vm.uiState.value.selectedInterests)

            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()

            assertEquals(setOf("news"), vm.uiState.value.selectedInterests)
            assertEquals(listOf(InterestsSettingsViewModel.SAVE_ERROR_MESSAGE), toasts)
        }

    @Test
    fun `clearing all interests saves empty list`() =
        runTest(testDispatcher) {
            emitAccountPreferences(ALICE_DID, listOf("books"))
            coEvery { preferencesRepository.setInterests(any(), any()) } coAnswers {
                emitAccountPreferences(secondArg() ?: ALICE_DID, firstArg())
                Result.success(Unit)
            }

            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, backgroundScope)
            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()

            vm.toggleInterest("books")
            runCurrent()
            assertTrue(
                vm.uiState.value.selectedInterests
                    .isEmpty(),
            )

            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()

            coVerify(exactly = 1) {
                preferencesRepository.setInterests(emptyList(), expectedDid = ALICE_DID)
            }
            assertTrue(
                vm.uiState.value.selectedInterests
                    .isEmpty(),
            )
        }

    @Test
    fun `preserves unrecognized legacy tags when toggling canonical tags and allows removing them`() =
        runTest(testDispatcher) {
            emitAccountPreferences(ALICE_DID, listOf("travel", "news"))
            coEvery { preferencesRepository.setInterests(any(), any()) } coAnswers {
                emitAccountPreferences(secondArg() ?: ALICE_DID, firstArg())
                Result.success(Unit)
            }

            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, backgroundScope)
            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()

            assertEquals(listOf("travel"), vm.uiState.value.legacyInterests)

            vm.toggleInterest("tech")
            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()

            coVerify(exactly = 1) {
                preferencesRepository.setInterests(
                    listOf("travel", "news", "tech"),
                    expectedDid = ALICE_DID,
                )
            }
            assertEquals(setOf("travel", "news", "tech"), vm.uiState.value.selectedInterests)
            assertEquals(listOf("travel"), vm.uiState.value.legacyInterests)

            // User can also explicitly remove the legacy tag
            vm.toggleInterest("travel")
            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()

            coVerify(exactly = 1) {
                preferencesRepository.setInterests(
                    listOf("news", "tech"),
                    expectedDid = ALICE_DID,
                )
            }
            assertTrue(
                vm.uiState.value.legacyInterests
                    .isEmpty(),
            )
        }

    @Test
    fun `flushPendingSave persists debounced changes immediately on fast navigation away`() =
        runTest(testDispatcher) {
            emitAccountPreferences(ALICE_DID, listOf("music"))
            coEvery { preferencesRepository.setInterests(any(), any()) } coAnswers {
                emitAccountPreferences(secondArg() ?: ALICE_DID, firstArg())
                Result.success(Unit)
            }

            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, this)
            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()

            vm.toggleInterest("dev")
            advanceTimeBy(200L)
            coVerify(exactly = 0) { preferencesRepository.setInterests(any(), any()) }

            vm.flushPendingSave()
            advanceUntilIdle()

            coVerify(exactly = 1) {
                preferencesRepository.setInterests(
                    listOf("music", "dev"),
                    expectedDid = ALICE_DID,
                )
            }

            // Subsequent flush is a no-op
            vm.flushPendingSave()
            advanceUntilIdle()
            coVerify(exactly = 1) {
                preferencesRepository.setInterests(
                    listOf("music", "dev"),
                    expectedDid = ALICE_DID,
                )
            }
        }

    @Test
    fun `account switch during pending debounce discards stale edit and does not write to new account`() =
        runTest(testDispatcher) {
            emitAccountPreferences(ALICE_DID, listOf("news"))
            coEvery { preferencesRepository.setInterests(any(), any()) } returns Result.success(Unit)

            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, backgroundScope)
            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()

            vm.toggleInterest("tech")
            runCurrent()
            assertEquals(setOf("news", "tech"), vm.uiState.value.selectedInterests)

            // Switch to Bob before the 1500ms debounce timer fires
            advanceTimeBy(500L)
            authStateFlow.value = AuthState.Authenticated(BOB_DID)
            emitAccountPreferences(BOB_DID, listOf("art"))
            runCurrent()

            assertEquals(setOf("art"), vm.uiState.value.selectedInterests)

            // Advance well past the original debounce window
            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()

            coVerify(exactly = 0) { preferencesRepository.setInterests(any(), any()) }
            assertEquals(setOf("art"), vm.uiState.value.selectedInterests)
        }

    @Test
    fun `account switch during queued disposal flush discards stale write before execution`() =
        runTest(testDispatcher) {
            emitAccountPreferences(ALICE_DID, listOf("music"))
            coEvery { preferencesRepository.setInterests(any(), any()) } returns Result.success(Unit)

            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, this)
            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()

            vm.toggleInterest("dev")
            runCurrent()
            assertEquals(setOf("music", "dev"), vm.uiState.value.selectedInterests)

            // Queue app-scope flush (simulating disposal/back navigation), but do NOT run it yet
            vm.flushPendingSave()

            // Switch to Bob before the queued flush coroutine executes
            authStateFlow.value = AuthState.Authenticated(BOB_DID)
            emitAccountPreferences(BOB_DID, listOf("books"))

            advanceUntilIdle()

            coVerify(exactly = 0) { preferencesRepository.setInterests(any(), any()) }
            assertEquals(setOf("books"), vm.uiState.value.selectedInterests)
            assertFalse(vm.uiState.value.saving)
        }

    @Test
    fun `account switch during delayed completion ignores stale success and failure for new account`() =
        runTest(testDispatcher) {
            emitAccountPreferences(ALICE_DID, listOf("news"))
            val inFlightSave = CompletableDeferred<Result<Unit>>()
            coEvery {
                preferencesRepository.setInterests(listOf("news", "tech"), expectedDid = ALICE_DID)
            } coAnswers {
                inFlightSave.await()
            }

            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, backgroundScope)
            val toasts = mutableListOf<String>()
            backgroundScope.launch { vm.uiState.collect {} }
            backgroundScope.launch { vm.toastEvents.collect { toasts.add(it) } }
            runCurrent()

            vm.toggleInterest("tech")
            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            runCurrent()
            assertTrue(vm.uiState.value.saving)

            // Switch to Bob while Alice's save is still suspended in flight
            authStateFlow.value = AuthState.Authenticated(BOB_DID)
            emitAccountPreferences(BOB_DID, listOf("science"))
            runCurrent()

            assertFalse(vm.uiState.value.saving)
            assertEquals(setOf("science"), vm.uiState.value.selectedInterests)

            // Complete Alice's delayed save with a failure; Bob's UI and toasts must remain unaffected
            inFlightSave.complete(Result.failure(RuntimeException("stale network failure")))
            advanceUntilIdle()

            assertFalse(vm.uiState.value.saving)
            assertEquals(setOf("science"), vm.uiState.value.selectedInterests)
            assertTrue(toasts.isEmpty())
        }

    @Test
    fun `account switch during delayed success completion does not overwrite new account state`() =
        runTest(testDispatcher) {
            emitAccountPreferences(ALICE_DID, listOf("news"))
            val inFlightSave = CompletableDeferred<Result<Unit>>()
            coEvery {
                preferencesRepository.setInterests(listOf("news", "tech"), expectedDid = ALICE_DID)
            } coAnswers {
                inFlightSave.await()
            }
            coEvery {
                preferencesRepository.setInterests(listOf("science", "art"), expectedDid = BOB_DID)
            } coAnswers {
                emitAccountPreferences(BOB_DID, firstArg())
                Result.success(Unit)
            }

            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, backgroundScope)
            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()

            vm.toggleInterest("tech")
            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            runCurrent()
            assertTrue(vm.uiState.value.saving)

            // Switch to Bob and start a local edit for Bob while Alice's save is still in flight
            authStateFlow.value = AuthState.Authenticated(BOB_DID)
            emitAccountPreferences(BOB_DID, listOf("science"))
            runCurrent()
            vm.toggleInterest("art")
            runCurrent()
            assertEquals(setOf("science", "art"), vm.uiState.value.selectedInterests)

            // Complete Alice's delayed save with success; Bob's optimistic edit must remain intact
            inFlightSave.complete(Result.success(Unit))
            runCurrent()
            assertEquals(setOf("science", "art"), vm.uiState.value.selectedInterests)

            // Bob's debounce completes cleanly with Bob's DID
            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()
            coVerify(exactly = 1) {
                preferencesRepository.setInterests(listOf("science", "art"), expectedDid = BOB_DID)
            }
            assertEquals(setOf("science", "art"), vm.uiState.value.selectedInterests)
        }

    @Test
    fun `failed flushPendingSave reconciles optimistic UI state and emits error toast`() =
        runTest(testDispatcher) {
            emitAccountPreferences(ALICE_DID, listOf("music"))
            coEvery {
                preferencesRepository.setInterests(listOf("music", "dev"), expectedDid = ALICE_DID)
            } returns Result.failure(RuntimeException("flush network error"))

            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, this)
            val toasts = mutableListOf<String>()
            backgroundScope.launch { vm.uiState.collect {} }
            backgroundScope.launch { vm.toastEvents.collect { toasts.add(it) } }
            runCurrent()

            vm.toggleInterest("dev")
            runCurrent()
            assertEquals(setOf("music", "dev"), vm.uiState.value.selectedInterests)

            vm.flushPendingSave()
            advanceUntilIdle()

            coVerify(exactly = 1) {
                preferencesRepository.setInterests(listOf("music", "dev"), expectedDid = ALICE_DID)
            }
            assertFalse(vm.uiState.value.saving)
            assertEquals(setOf("music"), vm.uiState.value.selectedInterests)
            assertEquals(listOf(InterestsSettingsViewModel.SAVE_ERROR_MESSAGE), toasts)
        }

    @Test
    fun `delayed account switch load ignores edits until new account preferences arrive on timed save path`() =
        runTest(testDispatcher) {
            emitAccountPreferences(ALICE_DID, listOf("sports"))
            coEvery { preferencesRepository.setInterests(any(), any()) } coAnswers {
                emitAccountPreferences(secondArg() ?: BOB_DID, firstArg())
                Result.success(Unit)
            }

            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, backgroundScope)
            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()
            assertEquals(setOf("sports"), vm.uiState.value.selectedInterests)
            assertFalse(vm.uiState.value.isLoading)

            // Switch to Bob while preferencesFlow and snapshot still hold Alice's data
            authStateFlow.value = AuthState.Authenticated(BOB_DID)
            runCurrent()

            assertTrue(vm.uiState.value.isLoading)
            assertTrue(
                vm.uiState.value.selectedInterests
                    .isEmpty(),
            )

            // Tap music before Bob's preferences arrive
            vm.toggleInterest("music")
            runCurrent()
            assertTrue(vm.uiState.value.isLoading)
            assertTrue(
                vm.uiState.value.selectedInterests
                    .isEmpty(),
            )

            // Emit Bob's preferences containing art, then advance the save timer
            emitAccountPreferences(BOB_DID, listOf("art"))
            runCurrent()
            assertFalse(vm.uiState.value.isLoading)
            assertEquals(setOf("art"), vm.uiState.value.selectedInterests)

            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()

            // Must not overwrite Bob's art with Alice's sports + music
            coVerify(exactly = 0) { preferencesRepository.setInterests(any(), any()) }
            assertEquals(setOf("art"), vm.uiState.value.selectedInterests)

            // Tapping music after Bob's snapshot arrives writes [art, music] for Bob
            vm.toggleInterest("music")
            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()

            coVerify(exactly = 1) {
                preferencesRepository.setInterests(listOf("art", "music"), expectedDid = BOB_DID)
            }
            assertEquals(setOf("art", "music"), vm.uiState.value.selectedInterests)
        }

    @Test
    fun `delayed account switch load ignores edits on explicit flushPendingSave path`() =
        runTest(testDispatcher) {
            emitAccountPreferences(ALICE_DID, listOf("sports"))
            coEvery { preferencesRepository.setInterests(any(), any()) } coAnswers {
                emitAccountPreferences(secondArg() ?: BOB_DID, firstArg())
                Result.success(Unit)
            }

            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, this)
            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()

            // Switch to Bob without emitting Bob's snapshot yet
            authStateFlow.value = AuthState.Authenticated(BOB_DID)
            vm.toggleInterest("music")
            vm.flushPendingSave()
            advanceUntilIdle()

            coVerify(exactly = 0) { preferencesRepository.setInterests(any(), any()) }
            assertTrue(vm.uiState.value.isLoading)
            assertTrue(
                vm.uiState.value.selectedInterests
                    .isEmpty(),
            )

            // Emit Bob's snapshot and verify subsequent toggle + explicit flush writes Bob's list
            emitAccountPreferences(BOB_DID, listOf("art"))
            runCurrent()
            assertEquals(setOf("art"), vm.uiState.value.selectedInterests)

            vm.toggleInterest("music")
            vm.flushPendingSave()
            advanceUntilIdle()

            coVerify(exactly = 1) {
                preferencesRepository.setInterests(listOf("art", "music"), expectedDid = BOB_DID)
            }
            assertEquals(setOf("art", "music"), vm.uiState.value.selectedInterests)
        }

    @Test
    fun `delayed account switch load unlocks editing when snapshot confirms identical preferences`() =
        runTest(testDispatcher) {
            emitAccountPreferences(ALICE_DID, listOf("sports"))
            coEvery { preferencesRepository.setInterests(any(), any()) } coAnswers {
                emitAccountPreferences(secondArg() ?: BOB_DID, firstArg())
                Result.success(Unit)
            }

            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, backgroundScope)
            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()
            assertEquals(setOf("sports"), vm.uiState.value.selectedInterests)

            // Switch to Bob while Bob's cache is loading (snapshot clears to null)
            preferencesSnapshotFlow.value = null
            authStateFlow.value = AuthState.Authenticated(BOB_DID)
            runCurrent()
            assertTrue(vm.uiState.value.isLoading)
            assertTrue(
                vm.uiState.value.selectedInterests
                    .isEmpty(),
            )

            vm.toggleInterest("music")
            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()
            coVerify(exactly = 0) { preferencesRepository.setInterests(any(), any()) }

            // Bob's preferences happen to be identical ([sports]), confirmed via Bob's snapshot
            emitAccountPreferences(BOB_DID, listOf("sports"))
            runCurrent()
            assertFalse(vm.uiState.value.isLoading)
            assertEquals(setOf("sports"), vm.uiState.value.selectedInterests)

            vm.toggleInterest("music")
            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()
            coVerify(exactly = 1) {
                preferencesRepository.setInterests(listOf("sports", "music"), expectedDid = BOB_DID)
            }
        }

    @Test
    fun `fresh screen opened during account switch stays disabled on immediate flush until new account snapshot arrives`() =
        runTest(testDispatcher) {
            // Start with A's preferences containing sports
            emitAccountPreferences(ALICE_DID, listOf("sports"))
            coEvery { preferencesRepository.setInterests(any(), any()) } coAnswers {
                emitAccountPreferences(secondArg() ?: BOB_DID, firstArg())
                Result.success(Unit)
            }

            // Authenticate B and clear the snapshot while leaving the unverified preferences flow on A
            authStateFlow.value = AuthState.Authenticated(BOB_DID)
            preferencesSnapshotFlow.value = null

            // Open the interests screen for the first time during the switch
            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, this)
            assertTrue(vm.uiState.value.isLoading)
            assertTrue(
                vm.uiState.value.selectedInterests
                    .isEmpty(),
            )

            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()
            assertTrue(vm.uiState.value.isLoading)
            assertTrue(
                vm.uiState.value.selectedInterests
                    .isEmpty(),
            )

            // Tapping music and flushing immediately must not write [sports, music] for B
            vm.toggleInterest("music")
            vm.flushPendingSave()
            advanceUntilIdle()
            coVerify(exactly = 0) { preferencesRepository.setInterests(any(), any()) }
            assertTrue(vm.uiState.value.isLoading)
            assertTrue(
                vm.uiState.value.selectedInterests
                    .isEmpty(),
            )

            // A changed unverified preferences flow alone must not establish ownership for B
            preferencesFlow.value = createPreferences(interests = listOf("tech"))
            runCurrent()
            vm.toggleInterest("music")
            vm.flushPendingSave()
            advanceUntilIdle()
            coVerify(exactly = 0) { preferencesRepository.setInterests(any(), any()) }
            assertTrue(vm.uiState.value.isLoading)
            assertTrue(
                vm.uiState.value.selectedInterests
                    .isEmpty(),
            )

            // Once B's snapshot arrives with art, display unlocks and subsequent edits write [art, music]
            emitAccountPreferences(BOB_DID, listOf("art"))
            runCurrent()
            assertFalse(vm.uiState.value.isLoading)
            assertEquals(setOf("art"), vm.uiState.value.selectedInterests)

            vm.toggleInterest("music")
            vm.flushPendingSave()
            advanceUntilIdle()
            coVerify(exactly = 1) {
                preferencesRepository.setInterests(listOf("art", "music"), expectedDid = BOB_DID)
            }
            assertEquals(setOf("art", "music"), vm.uiState.value.selectedInterests)
        }

    @Test
    fun `fresh screen opened during account switch stays disabled on timer expiry until new account snapshot arrives`() =
        runTest(testDispatcher) {
            // Start with A's preferences containing sports
            emitAccountPreferences(ALICE_DID, listOf("sports"))
            coEvery { preferencesRepository.setInterests(any(), any()) } coAnswers {
                emitAccountPreferences(secondArg() ?: BOB_DID, firstArg())
                Result.success(Unit)
            }

            // Authenticate B and clear the snapshot while leaving preferencesFlow on A
            authStateFlow.value = AuthState.Authenticated(BOB_DID)
            preferencesSnapshotFlow.value = null

            // Open the interests screen for the first time during the switch
            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, backgroundScope)
            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()

            assertTrue(vm.uiState.value.isLoading)
            assertTrue(
                vm.uiState.value.selectedInterests
                    .isEmpty(),
            )

            // Tap music and let the debounce timer expire before B's preferences arrive
            vm.toggleInterest("music")
            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()

            coVerify(exactly = 0) { preferencesRepository.setInterests(any(), any()) }
            assertTrue(vm.uiState.value.isLoading)
            assertTrue(
                vm.uiState.value.selectedInterests
                    .isEmpty(),
            )

            // Emit B's snapshot with art and advance timer again — still no stale write
            emitAccountPreferences(BOB_DID, listOf("art"))
            runCurrent()
            assertFalse(vm.uiState.value.isLoading)
            assertEquals(setOf("art"), vm.uiState.value.selectedInterests)

            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()
            coVerify(exactly = 0) { preferencesRepository.setInterests(any(), any()) }

            // Subsequent edit for B writes [art, music]
            vm.toggleInterest("music")
            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()
            coVerify(exactly = 1) {
                preferencesRepository.setInterests(listOf("art", "music"), expectedDid = BOB_DID)
            }
            assertEquals(setOf("art", "music"), vm.uiState.value.selectedInterests)
        }

    @Test
    fun `fresh screen opened with stale previous-account snapshot stays disabled until identical new-account snapshot arrives`() =
        runTest(testDispatcher) {
            // Snapshot still belongs to Alice with sports while Bob is authenticated
            emitAccountPreferences(ALICE_DID, listOf("sports"))
            authStateFlow.value = AuthState.Authenticated(BOB_DID)
            coEvery { preferencesRepository.setInterests(any(), any()) } coAnswers {
                emitAccountPreferences(secondArg() ?: BOB_DID, firstArg())
                Result.success(Unit)
            }

            val vm = InterestsSettingsViewModel(preferencesRepository, authRepository, this)
            assertTrue(vm.uiState.value.isLoading)
            assertTrue(
                vm.uiState.value.selectedInterests
                    .isEmpty(),
            )

            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()
            vm.toggleInterest("music")
            vm.flushPendingSave()
            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()

            coVerify(exactly = 0) { preferencesRepository.setInterests(any(), any()) }
            assertTrue(vm.uiState.value.isLoading)
            assertTrue(
                vm.uiState.value.selectedInterests
                    .isEmpty(),
            )

            // Bob's snapshot arrives with identical [sports] choices
            emitAccountPreferences(BOB_DID, listOf("sports"))
            runCurrent()
            assertFalse(vm.uiState.value.isLoading)
            assertEquals(setOf("sports"), vm.uiState.value.selectedInterests)

            vm.toggleInterest("music")
            vm.flushPendingSave()
            advanceUntilIdle()
            coVerify(exactly = 1) {
                preferencesRepository.setInterests(listOf("sports", "music"), expectedDid = BOB_DID)
            }
            assertEquals(setOf("sports", "music"), vm.uiState.value.selectedInterests)
        }

    companion object {
        private const val ALICE_DID = "did:plc:alice"
        private const val BOB_DID = "did:plc:bob"
    }
}
