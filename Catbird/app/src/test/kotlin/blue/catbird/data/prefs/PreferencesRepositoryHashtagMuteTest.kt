package blue.catbird.data.prefs

import android.content.Context
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.local.dao.PreferencesCacheDao
import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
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
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalCoroutinesApi::class)
class PreferencesRepositoryHashtagMuteTest {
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

    private fun wireMutedWord(
        id: String?,
        value: String,
        targets: List<String>,
        actorTarget: String = "all",
        expiresAt: Instant? = null,
    ) = AppBskyActorDefsMutedWord(
        id = id,
        value = value,
        targets = targets.map(AppBskyActorDefsMutedWordTarget::fromValue),
        actorTarget = actorTarget,
        expiresAt = expiresAt?.let { ATProtocolDate(DateTimeFormatter.ISO_INSTANT.format(it)) },
    )

    @Test
    fun setHashtagMuted_unmute_preserves_mixed_targets_actor_scope_expiry_identity_and_same_value_legacy_rules() =
        runTest {
            val now = Instant.parse("2026-12-30T15:00:00Z")
            val future = now.plusSeconds(86_400)
            val past = now.minusSeconds(60)
            val initialWords =
                listOf(
                    wireMutedWord("id-mixed", "spoilers", listOf("content", "tag"), "exclude-following", future),
                    wireMutedWord(null, "spoilers", listOf("content")),
                    wireMutedWord(null, "spoilers", listOf("tag")),
                    wireMutedWord("id-expired", "spoilers", listOf("tag"), expiresAt = past),
                    wireMutedWord("id-cats", "cats", listOf("tag")),
                )
            val initialRaw =
                listOf(
                    AppBskyActorDefsPreferencesPreferencesUnion.MutedWordsPref(
                        AppBskyActorDefsMutedWordsPref(items = initialWords),
                    ),
                )
            coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } returns
                ATProtoResponse(responseCode = 200, data = AppBskyActorGetPreferencesOutput(preferences = initialRaw), errorBody = null)

            val putSlot = slot<AppBskyActorPutPreferencesInput>()
            coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(capture(putSlot)) } returns
                ATProtoResponse(responseCode = 200, data = Unit, errorBody = null)

            val repo =
                PreferencesRepository(context, atProtoClient, dao, authRepository, settingsRepository, testScope)

            repo.setHashtagMuted("#Spoilers", muted = false, now = now).getOrThrow()

            val expected =
                listOf(
                    MutedWord("id-mixed", "spoilers", setOf(MutedWordTarget.CONTENT), "exclude-following", future),
                    MutedWord(null, "spoilers", setOf(MutedWordTarget.CONTENT), "all", null),
                    MutedWord("id-expired", "spoilers", setOf(MutedWordTarget.TAG), "all", past),
                    MutedWord("id-cats", "cats", setOf(MutedWordTarget.TAG), "all", null),
                )
            val writtenWords = PreferencesMapper.fromUnion(putSlot.captured.preferences).moderationPrefs.mutedWords
            assertEquals(expected, writtenWords)
            assertEquals(expected, repo.preferences.value.moderationPrefs.mutedWords)
            assertFalse(HashtagMuteRules.isTagMuted(writtenWords, "spoilers", now))
        }

    @Test
    fun setHashtagMuted_mute_ignores_expired_rule_and_preserves_legacy_rules() =
        runTest {
            val now = Instant.parse("2026-12-30T15:00:00Z")
            val past = now.minusSeconds(60)
            val initialWords =
                listOf(
                    wireMutedWord(null, "spoilers", listOf("content")),
                    wireMutedWord(null, "spoilers", listOf("tag"), "exclude-following", past),
                )
            val initialRaw =
                listOf(
                    AppBskyActorDefsPreferencesPreferencesUnion.MutedWordsPref(
                        AppBskyActorDefsMutedWordsPref(items = initialWords),
                    ),
                )
            coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } returns
                ATProtoResponse(responseCode = 200, data = AppBskyActorGetPreferencesOutput(preferences = initialRaw), errorBody = null)

            val putSlot = slot<AppBskyActorPutPreferencesInput>()
            coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(capture(putSlot)) } returns
                ATProtoResponse(responseCode = 200, data = Unit, errorBody = null)

            val repo =
                PreferencesRepository(context, atProtoClient, dao, authRepository, settingsRepository, testScope)

            repo.setHashtagMuted("#Spoilers", muted = true, now = now).getOrThrow()

            val writtenWords = PreferencesMapper.fromUnion(putSlot.captured.preferences).moderationPrefs.mutedWords
            assertEquals(3, writtenWords.size)
            assertEquals(MutedWord(null, "spoilers", setOf(MutedWordTarget.CONTENT), "all", null), writtenWords[0])
            assertEquals(MutedWord(null, "spoilers", setOf(MutedWordTarget.TAG), "exclude-following", past), writtenWords[1])
            assertEquals("spoilers", writtenWords[2].value)
            assertEquals(setOf(MutedWordTarget.TAG), writtenWords[2].targets)
            assertEquals("all", writtenWords[2].actorTarget)
            assertEquals(null, writtenWords[2].expiresAt)
            assertTrue(!writtenWords[2].id.isNullOrBlank())
            assertTrue(HashtagMuteRules.isTagMuted(writtenWords, "spoilers", now))
        }
}
