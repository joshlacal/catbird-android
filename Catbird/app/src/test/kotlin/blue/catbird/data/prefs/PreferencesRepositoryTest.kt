package blue.catbird.data.prefs

import android.content.Context
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.local.dao.PreferencesCacheDao
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.generated.AppBskyActorDefsAdultContentPref
import blue.catbird.petrel.generated.AppBskyActorDefsContentLabelPref
import blue.catbird.petrel.generated.AppBskyActorDefsInterestsPref
import blue.catbird.petrel.generated.AppBskyActorDefsMutedWord
import blue.catbird.petrel.generated.AppBskyActorDefsMutedWordTarget
import blue.catbird.petrel.generated.AppBskyActorDefsMutedWordsPref
import blue.catbird.petrel.generated.AppBskyActorDefsPreferencesPreferencesUnion
import blue.catbird.petrel.generated.AppBskyActorGetPreferencesOutput
import blue.catbird.petrel.generated.AppBskyActorPutPreferencesInput
import blue.catbird.petrel.generated.getPreferences
import blue.catbird.petrel.generated.putPreferences
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class PreferencesRepositoryTest {
    private val context = mockk<Context>(relaxed = true)
    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val dao = mockk<PreferencesCacheDao>(relaxed = true)
    private val authRepository = mockk<AuthRepository>(relaxed = true)
    private val settingsRepository = mockk<SettingsRepository>(relaxed = true)
    private val testDispatcher = UnconfinedTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private val authFlow = MutableStateFlow<AuthState>(AuthState.Authenticated("did:plc:testuser123"))

    @Before
    fun setup() {
        every { authRepository.authState } returns authFlow
        mockkStatic("blue.catbird.petrel.generated.AppBskyActorGetPreferencesKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyActorPutPreferencesKt")
    }

    private fun createRepository(
        initialRaw: List<AppBskyActorDefsPreferencesPreferencesUnion>,
    ): Pair<PreferencesRepository, io.mockk.CapturingSlot<AppBskyActorPutPreferencesInput>> {
        val getOutput = AppBskyActorGetPreferencesOutput(preferences = initialRaw)
        val getResp = ATProtoResponse(responseCode = 200, data = getOutput, errorBody = null)
        coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } returns getResp

        val putSlot = slot<AppBskyActorPutPreferencesInput>()
        val putResp = ATProtoResponse<Unit>(responseCode = 200, data = Unit, errorBody = null)
        coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(capture(putSlot)) } returns putResp

        val repo =
            PreferencesRepository(
                context = context,
                atProtoClient = atProtoClient,
                dao = dao,
                authRepository = authRepository,
                settingsRepository = settingsRepository,
                scope = testScope,
            )
        return repo to putSlot
    }

    private fun mutedWordItems(written: List<AppBskyActorDefsPreferencesPreferencesUnion>): List<AppBskyActorDefsMutedWord> =
        written
            .filterIsInstance<AppBskyActorDefsPreferencesPreferencesUnion.MutedWordsPref>()
            .flatMap { it.value.items }

    private fun rawMutedWord(
        id: String?,
        value: String,
        targets: List<String> = listOf("content"),
        actorTarget: String = "all",
        expiresAt: ATProtocolDate? = null,
    ): AppBskyActorDefsMutedWord =
        AppBskyActorDefsMutedWord(
            id = id,
            value = value,
            targets = targets.map { AppBskyActorDefsMutedWordTarget.fromValue(it) },
            actorTarget = actorTarget,
            expiresAt = expiresAt,
        )

    private fun mutedWordsPref(vararg items: AppBskyActorDefsMutedWord): List<AppBskyActorDefsPreferencesPreferencesUnion> =
        listOf(
            AppBskyActorDefsPreferencesPreferencesUnion.MutedWordsPref(
                AppBskyActorDefsMutedWordsPref(items = items.toList()),
            ),
        )

    @Test
    fun setContentLabelPref_round_trips_through_putPreferences_and_preserves_unknown_prefs() =
        runTest {
            val unknown =
                AppBskyActorDefsPreferencesPreferencesUnion.Unexpected(
                    buildJsonObject { put("customField", "xyz") },
                )
            val initialRaw =
                listOf(
                    AppBskyActorDefsPreferencesPreferencesUnion.AdultContentPref(
                        AppBskyActorDefsAdultContentPref(enabled = false),
                    ),
                    unknown,
                )

            val (repo, putSlot) = createRepository(initialRaw)

            repo.setContentLabelPref("nudity", LabelPreference.HIDE, labelerDid = null).getOrThrow()

            val written = putSlot.captured.preferences
            assertTrue(
                "Unexpected preference should survive mutation",
                written.any { it is AppBskyActorDefsPreferencesPreferencesUnion.Unexpected },
            )
            val contentLabels = written.filterIsInstance<AppBskyActorDefsPreferencesPreferencesUnion.ContentLabelPref>()
            val nudityLabel = contentLabels.find { it.value.label == "nudity" }
            assertEquals("hide", nudityLabel?.value?.visibility)
        }

    @Test
    fun setInterests_with_expectedDid_writes_for_matching_account_and_preserves_legacy_tags_and_unknown_prefs() =
        runTest {
            val unknown =
                AppBskyActorDefsPreferencesPreferencesUnion.Unexpected(
                    buildJsonObject { put("customField", "keep-me") },
                )
            val initialRaw =
                listOf(
                    AppBskyActorDefsPreferencesPreferencesUnion.InterestsPref(
                        AppBskyActorDefsInterestsPref(tags = listOf("travel", "news")),
                    ),
                    unknown,
                )
            val (repo, putSlot) = createRepository(initialRaw)

            val result = repo.setInterests(listOf("travel", "news", "tech"), expectedDid = "did:plc:testuser123")
            assertTrue(result.isSuccess)
            val writtenInterests =
                putSlot.captured.preferences
                    .filterIsInstance<AppBskyActorDefsPreferencesPreferencesUnion.InterestsPref>()
                    .single()
                    .value
                    .tags
            assertEquals(listOf("travel", "news", "tech"), writtenInterests)
            assertTrue(putSlot.captured.preferences.any { it is AppBskyActorDefsPreferencesPreferencesUnion.Unexpected })
        }

    @Test
    fun setInterests_with_expectedDid_aborts_when_account_switches_before_acquiring_write_mutex() =
        runTest {
            val serverPrefs =
                listOf(
                    AppBskyActorDefsPreferencesPreferencesUnion.ContentLabelPref(
                        AppBskyActorDefsContentLabelPref(label = "nsfw", visibility = "warn"),
                    ),
                )
            val firstGetStarted = CompletableDeferred<Unit>()
            val releaseFirstWrite = CompletableDeferred<Unit>()
            var getCalls = 0

            coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } coAnswers {
                getCalls++
                if (getCalls == 2) {
                    // Call 1 is init refresh(); call 2 is the first mutation holding writeMutex.
                    firstGetStarted.complete(Unit)
                    releaseFirstWrite.await()
                }
                ATProtoResponse(200, AppBskyActorGetPreferencesOutput(serverPrefs), null)
            }
            val putInputs = mutableListOf<AppBskyActorPutPreferencesInput>()
            coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(capture(putInputs)) } returns
                ATProtoResponse(200, Unit, null)

            val repo =
                PreferencesRepository(
                    context = context,
                    atProtoClient = atProtoClient,
                    dao = dao,
                    authRepository = authRepository,
                    settingsRepository = settingsRepository,
                    scope = testScope,
                )

            val holderWrite = async { repo.setAdultContentEnabled(true) }
            firstGetStarted.await()

            // Queue Alice's interests write behind writeMutex
            val queuedInterestsWrite =
                async {
                    repo.setInterests(listOf("tech"), expectedDid = "did:plc:testuser123")
                }

            // Switch active account to Bob before writeMutex is released
            authFlow.value = AuthState.Authenticated("did:plc:otheruser456")
            releaseFirstWrite.complete(Unit)

            assertTrue(holderWrite.await().isSuccess)
            val queuedResult = queuedInterestsWrite.await()
            assertTrue(queuedResult.isFailure)
            val queuedError = queuedResult.exceptionOrNull()
            assertTrue(queuedError is PreferencesAccountChangedException)
            assertFalse(queuedError?.message?.contains("did:plc:") == true)
            // Only the holder write called putPreferences; Alice's stale setInterests never wrote to Bob
            coVerify(exactly = 1) { any<ATProtoClient.App.Bsky.Actor>().putPreferences(any()) }
            assertTrue(
                putInputs.none { input ->
                    input.preferences.any { it is AppBskyActorDefsPreferencesPreferencesUnion.InterestsPref }
                },
            )
        }

    @Test
    fun setInterests_with_expectedDid_aborts_before_putPreferences_when_account_switches_during_getPreferences() =
        runTest {
            val serverPrefs =
                listOf(
                    AppBskyActorDefsPreferencesPreferencesUnion.ContentLabelPref(
                        AppBskyActorDefsContentLabelPref(label = "nsfw", visibility = "warn"),
                    ),
                )
            var getCalls = 0
            coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } coAnswers {
                getCalls++
                if (getCalls == 2) {
                    authFlow.value = AuthState.Authenticated("did:plc:otheruser456")
                }
                ATProtoResponse(200, AppBskyActorGetPreferencesOutput(serverPrefs), null)
            }
            coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(any()) } returns
                ATProtoResponse(200, Unit, null)

            val repo =
                PreferencesRepository(
                    context = context,
                    atProtoClient = atProtoClient,
                    dao = dao,
                    authRepository = authRepository,
                    settingsRepository = settingsRepository,
                    scope = testScope,
                )

            val result = repo.setInterests(listOf("gaming"), expectedDid = "did:plc:testuser123")
            assertTrue(result.isFailure)
            val error = result.exceptionOrNull()
            assertTrue(error is PreferencesAccountChangedException)
            assertFalse(error?.message?.contains("did:plc:") == true)
            coVerify(exactly = 0) { any<ATProtoClient.App.Bsky.Actor>().putPreferences(any()) }
        }

    @Test
    fun setInterests_with_expectedDid_skips_publish_when_account_switches_during_putPreferences() =
        runTest {
            val bobRaw =
                listOf(
                    AppBskyActorDefsPreferencesPreferencesUnion.InterestsPref(
                        AppBskyActorDefsInterestsPref(tags = listOf("science")),
                    ),
                )
            coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } coAnswers {
                val activeDid = (authFlow.value as? AuthState.Authenticated)?.did
                val raw = if (activeDid == "did:plc:otheruser456") bobRaw else emptyList()
                ATProtoResponse(200, AppBskyActorGetPreferencesOutput(raw), null)
            }
            coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(any()) } coAnswers {
                authFlow.value = AuthState.Authenticated("did:plc:otheruser456")
                ATProtoResponse(200, Unit, null)
            }

            val repo =
                PreferencesRepository(
                    context = context,
                    atProtoClient = atProtoClient,
                    dao = dao,
                    authRepository = authRepository,
                    settingsRepository = settingsRepository,
                    scope = testScope,
                )

            val result = repo.setInterests(listOf("gaming"), expectedDid = "did:plc:testuser123")
            assertTrue(result.isFailure)
            val error = result.exceptionOrNull()
            assertTrue(error is PreferencesAccountChangedException)
            assertFalse(error?.message?.contains("did:plc:") == true)
            assertEquals(listOf("science"), repo.preferences.value.interests)
        }

    @Test
    fun upsertMutedWords_preserves_multiple_legacy_null_id_entries_and_assigns_distinct_tids() =
        runTest {
            val initialRaw =
                mutedWordsPref(
                    rawMutedWord(id = null, value = "spoiler", targets = listOf("content")),
                    rawMutedWord(id = null, value = "crypto", targets = listOf("tag"), actorTarget = "exclude-following"),
                    rawMutedWord(id = "   ", value = "spoiler", targets = listOf("tag"), actorTarget = "exclude-following"),
                )

            val (repo, putSlot) = createRepository(initialRaw)

            repo
                .upsertMutedWords(
                    listOf(
                        MutedWord(
                            id = null,
                            value = "politics",
                            targets = setOf(MutedWordTarget.CONTENT, MutedWordTarget.TAG),
                            actorTarget = "all",
                            expiresAt = null,
                        ),
                    ),
                ).getOrThrow()

            val items = mutedWordItems(putSlot.captured.preferences)
            assertEquals(4, items.size)
            val ids = items.map { it.id }
            assertTrue("All muted words should have non-blank IDs", ids.all { !it.isNullOrBlank() })
            assertEquals("All migrated and new IDs should be distinct", 4, ids.toSet().size)
            assertEquals(listOf("spoiler", "crypto", "spoiler", "politics"), items.map { it.value })
        }

    @Test
    fun updateMutedWord_updates_only_matched_legacy_null_id_entry_and_migrates_others() =
        runTest {
            val existingExpiry = ATProtocolDate("2026-01-01T00:00:00Z")
            val renewedExpiry = Instant.parse("2027-01-01T00:00:00Z")
            val initialRaw =
                mutedWordsPref(
                    rawMutedWord(id = null, value = "spoiler", targets = listOf("content", "tag"), expiresAt = existingExpiry),
                    rawMutedWord(
                        id = null,
                        value = "spoiler",
                        targets = listOf("tag"),
                        actorTarget = "exclude-following",
                        expiresAt = existingExpiry,
                    ),
                    rawMutedWord(id = null, value = "crypto", targets = listOf("content")),
                )

            val (repo, putSlot) = createRepository(initialRaw)

            repo
                .updateMutedWord(
                    MutedWord(
                        id = null,
                        value = "spoiler",
                        targets = setOf(MutedWordTarget.TAG),
                        actorTarget = "exclude-following",
                        expiresAt = renewedExpiry,
                    ),
                ).getOrThrow()

            val items = mutedWordItems(putSlot.captured.preferences)
            assertEquals(3, items.size)
            assertTrue(items.all { !it.id.isNullOrBlank() })
            assertEquals(3, items.map { it.id }.toSet().size)

            assertEquals("spoiler", items[0].value)
            assertEquals("all", items[0].actorTarget)
            assertEquals("2026-01-01T00:00:00Z", items[0].expiresAt?.value)

            assertEquals("spoiler", items[1].value)
            assertEquals("exclude-following", items[1].actorTarget)
            assertEquals("2027-01-01T00:00:00Z", items[1].expiresAt?.value)

            assertEquals("crypto", items[2].value)
            assertNull(items[2].expiresAt)
        }

    @Test
    fun updateMutedWord_falls_back_to_value_when_legacy_entry_targets_changed() =
        runTest {
            val initialRaw =
                mutedWordsPref(
                    rawMutedWord(id = null, value = "spoiler", targets = listOf("content", "tag")),
                    rawMutedWord(id = null, value = "crypto", targets = listOf("content")),
                )

            val (repo, putSlot) = createRepository(initialRaw)

            repo
                .updateMutedWord(
                    MutedWord(
                        id = null,
                        value = "spoiler",
                        targets = setOf(MutedWordTarget.TAG),
                        actorTarget = "exclude-following",
                        expiresAt = null,
                    ),
                ).getOrThrow()

            val items = mutedWordItems(putSlot.captured.preferences)
            assertEquals(2, items.size)
            assertNotNull(items[0].id)
            assertNotNull(items[1].id)
            assertEquals(2, items.map { it.id }.toSet().size)
            assertEquals(listOf("tag"), items[0].targets.map { it.value })
            assertEquals("exclude-following", items[0].actorTarget)
            assertEquals("crypto", items[1].value)
            assertEquals("all", items[1].actorTarget)
        }

    @Test
    fun removeMutedWords_handles_null_and_blank_ids_safely() =
        runTest {
            val initialRaw =
                mutedWordsPref(
                    rawMutedWord(id = "tid-keep", value = "keep-id"),
                    rawMutedWord(id = "tid-drop", value = "drop-id"),
                    rawMutedWord(id = "", value = "drop-blank"),
                    rawMutedWord(id = null, value = "keep-null"),
                )

            val (repo, putSlot) = createRepository(initialRaw)

            repo
                .removeMutedWords(
                    listOf(
                        MutedWord(
                            id = "tid-drop",
                            value = "drop-id",
                            targets = setOf(MutedWordTarget.CONTENT),
                            actorTarget = "all",
                            expiresAt = null,
                        ),
                        MutedWord(
                            id = "   ",
                            value = "drop-blank",
                            targets = setOf(MutedWordTarget.CONTENT),
                            actorTarget = "all",
                            expiresAt = null,
                        ),
                    ),
                ).getOrThrow()

            val items = mutedWordItems(putSlot.captured.preferences)
            assertEquals(listOf("keep-id", "keep-null"), items.map { it.value })
            assertEquals("tid-keep", items[0].id)
            assertTrue("Surviving legacy row should be migrated to a non-blank ID", !items[1].id.isNullOrBlank())
        }

    @Test
    fun updateMutedWord_edits_only_selected_original_legacy_row_when_same_value_rows_exist() =
        runTest {
            val initialRaw =
                mutedWordsPref(
                    rawMutedWord(id = null, value = "spoiler", targets = listOf("tag"), actorTarget = "all"),
                    rawMutedWord(id = null, value = "spoiler", targets = listOf("content", "tag"), actorTarget = "all"),
                )

            val (repo, putSlot) = createRepository(initialRaw)

            val originalSecondRow =
                MutedWord(
                    id = null,
                    value = "spoiler",
                    targets = setOf(MutedWordTarget.CONTENT, MutedWordTarget.TAG),
                    actorTarget = "all",
                    expiresAt = null,
                )
            val editedSecondRow =
                originalSecondRow.copy(
                    targets = setOf(MutedWordTarget.TAG),
                    actorTarget = "exclude-following",
                )

            repo.updateMutedWord(word = editedSecondRow, original = originalSecondRow).getOrThrow()

            val items = mutedWordItems(putSlot.captured.preferences)
            assertEquals(2, items.size)
            assertTrue(items.all { !it.id.isNullOrBlank() })
            assertEquals(2, items.map { it.id }.toSet().size)

            assertEquals("spoiler", items[0].value)
            assertEquals(listOf("tag"), items[0].targets.map { it.value })
            assertEquals("all", items[0].actorTarget)

            assertEquals("spoiler", items[1].value)
            assertEquals(listOf("tag"), items[1].targets.map { it.value })
            assertEquals("exclude-following", items[1].actorTarget)
        }

    @Test
    fun removeMutedWords_removes_only_selected_legacy_row_when_same_value_rows_exist() =
        runTest {
            val initialRaw =
                mutedWordsPref(
                    rawMutedWord(id = null, value = "spoiler", targets = listOf("tag"), actorTarget = "all"),
                    rawMutedWord(id = null, value = "spoiler", targets = listOf("content", "tag"), actorTarget = "all"),
                )

            val (repo, putSlot) = createRepository(initialRaw)

            val secondRow =
                MutedWord(
                    id = null,
                    value = "spoiler",
                    targets = setOf(MutedWordTarget.CONTENT, MutedWordTarget.TAG),
                    actorTarget = "all",
                    expiresAt = null,
                )

            repo.removeMutedWords(listOf(secondRow)).getOrThrow()

            val items = mutedWordItems(putSlot.captured.preferences)
            assertEquals(1, items.size)
            assertTrue("Surviving legacy row should be assigned a stable ID", !items[0].id.isNullOrBlank())
            assertEquals("spoiler", items[0].value)
            assertEquals(listOf("tag"), items[0].targets.map { it.value })
            assertEquals("all", items[0].actorTarget)
        }

    @Test
    fun updateMutedWord_reconciles_unique_exact_migrated_row_and_preserves_new_id() =
        runTest {
            val migratedRow =
                rawMutedWord(
                    id = "tid-migrated",
                    value = "spoiler",
                    targets = listOf("content"),
                    actorTarget = "all",
                )
            val otherSameValueRow =
                rawMutedWord(
                    id = "tid-other",
                    value = "spoiler",
                    targets = listOf("tag"),
                    actorTarget = "all",
                )
            val (repo, putSlot) = createRepository(mutedWordsPref(otherSameValueRow, migratedRow))

            val original =
                MutedWord(
                    id = null,
                    value = "spoiler",
                    targets = setOf(MutedWordTarget.CONTENT),
                    actorTarget = "all",
                    expiresAt = null,
                )
            val edited = original.copy(actorTarget = "exclude-following")

            repo.updateMutedWord(word = edited, original = original).getOrThrow()

            val items = mutedWordItems(putSlot.captured.preferences)
            assertEquals(2, items.size)
            assertEquals("tid-other", items[0].id)
            assertEquals(listOf("tag"), items[0].targets.map { it.value })
            assertEquals("all", items[0].actorTarget)

            assertEquals("tid-migrated", items[1].id)
            assertEquals("spoiler", items[1].value)
            assertEquals(listOf("content"), items[1].targets.map { it.value })
            assertEquals("exclude-following", items[1].actorTarget)
        }

    @Test
    fun removeMutedWords_reconciles_unique_exact_migrated_row_with_idless_original() =
        runTest {
            val migratedRow =
                rawMutedWord(
                    id = "tid-migrated",
                    value = "spoiler",
                    targets = listOf("content"),
                    actorTarget = "all",
                )
            val otherSameValueRow =
                rawMutedWord(
                    id = "tid-other",
                    value = "spoiler",
                    targets = listOf("tag"),
                    actorTarget = "all",
                )
            val (repo, putSlot) = createRepository(mutedWordsPref(otherSameValueRow, migratedRow))

            val original =
                MutedWord(
                    id = null,
                    value = "spoiler",
                    targets = setOf(MutedWordTarget.CONTENT),
                    actorTarget = "all",
                    expiresAt = null,
                )

            repo.removeMutedWords(listOf(original)).getOrThrow()

            val items = mutedWordItems(putSlot.captured.preferences)
            assertEquals(1, items.size)
            assertEquals("tid-other", items[0].id)
            assertEquals(listOf("tag"), items[0].targets.map { it.value })
            assertEquals("all", items[0].actorTarget)
        }

    @Test
    fun updateMutedWord_and_removeMutedWords_return_conflict_and_reload_when_only_different_same_value_row_exists() =
        runTest {
            val legacyRow = rawMutedWord(id = null, value = "spoiler", targets = listOf("content"), actorTarget = "all")
            val (repo, _) = createRepository(mutedWordsPref(legacyRow))
            assertEquals(
                listOf(null),
                repo.preferences.value.moderationPrefs.mutedWords
                    .map { it.id },
            )

            val differentSameValueRow =
                rawMutedWord(
                    id = "tid-other",
                    value = "spoiler",
                    targets = listOf("tag"),
                    actorTarget = "all",
                )
            coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = AppBskyActorGetPreferencesOutput(preferences = mutedWordsPref(differentSameValueRow)),
                    errorBody = null,
                )
            val conflictPutSlot = slot<AppBskyActorPutPreferencesInput>()
            coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(capture(conflictPutSlot)) } returns
                ATProtoResponse(responseCode = 200, data = Unit, errorBody = null)

            val original =
                MutedWord(
                    id = null,
                    value = "spoiler",
                    targets = setOf(MutedWordTarget.CONTENT),
                    actorTarget = "all",
                    expiresAt = null,
                )
            val edited = original.copy(actorTarget = "exclude-following")

            val updateResult = repo.updateMutedWord(word = edited, original = original)
            assertTrue(updateResult.isFailure)
            assertTrue(updateResult.exceptionOrNull() is MutedWordConflictException)
            assertFalse("Conflict should not write preferences", conflictPutSlot.isCaptured)
            assertEquals(
                listOf("tid-other"),
                repo.preferences.value.moderationPrefs.mutedWords
                    .map { it.id },
            )

            val removeResult = repo.removeMutedWords(listOf(original))
            assertTrue(removeResult.isFailure)
            assertTrue(removeResult.exceptionOrNull() is MutedWordConflictException)
            assertFalse("Conflict should not write preferences", conflictPutSlot.isCaptured)
        }

    @Test
    fun updateMutedWord_and_removeMutedWords_return_conflict_and_reload_when_migrated_rows_are_ambiguous() =
        runTest {
            val legacyRow = rawMutedWord(id = null, value = "spoiler", targets = listOf("content"), actorTarget = "all")
            val (ambiguousRepo, _) = createRepository(mutedWordsPref(legacyRow))

            val duplicateA = rawMutedWord(id = "tid-1", value = "spoiler", targets = listOf("content"), actorTarget = "all")
            val duplicateB = rawMutedWord(id = "tid-2", value = "spoiler", targets = listOf("content"), actorTarget = "all")
            coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = AppBskyActorGetPreferencesOutput(preferences = mutedWordsPref(duplicateA, duplicateB)),
                    errorBody = null,
                )
            val ambiguousPutSlot = slot<AppBskyActorPutPreferencesInput>()
            coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(capture(ambiguousPutSlot)) } returns
                ATProtoResponse(responseCode = 200, data = Unit, errorBody = null)

            val original =
                MutedWord(
                    id = null,
                    value = "spoiler",
                    targets = setOf(MutedWordTarget.CONTENT),
                    actorTarget = "all",
                    expiresAt = null,
                )
            val edited = original.copy(actorTarget = "exclude-following")

            val ambiguousUpdate = ambiguousRepo.updateMutedWord(word = edited, original = original)
            assertTrue(ambiguousUpdate.isFailure)
            val ambiguousUpdateError = ambiguousUpdate.exceptionOrNull()
            assertTrue(ambiguousUpdateError is MutedWordConflictException)
            assertFalse(ambiguousUpdateError?.message?.contains("spoiler", ignoreCase = true) == true)
            assertFalse(ambiguousPutSlot.isCaptured)
            assertEquals(
                listOf("tid-1", "tid-2"),
                ambiguousRepo.preferences.value.moderationPrefs.mutedWords
                    .map { it.id },
            )

            val ambiguousRemove = ambiguousRepo.removeMutedWords(listOf(original))
            assertTrue(ambiguousRemove.isFailure)
            val ambiguousRemoveError = ambiguousRemove.exceptionOrNull()
            assertTrue(ambiguousRemoveError is MutedWordConflictException)
            assertFalse(ambiguousRemoveError?.message?.contains("spoiler", ignoreCase = true) == true)
            assertFalse(ambiguousPutSlot.isCaptured)

            val missingIdRemove = ambiguousRepo.removeMutedWords(listOf(original.copy(id = "tid-missing")))
            assertTrue(missingIdRemove.isFailure)
            val missingIdRemoveError = missingIdRemove.exceptionOrNull()
            assertTrue(missingIdRemoveError is MutedWordConflictException)
            assertFalse(missingIdRemoveError?.message?.contains("spoiler", ignoreCase = true) == true)
            assertFalse(ambiguousPutSlot.isCaptured)
        }
}
