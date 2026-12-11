package blue.catbird.services.moderation

import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.domain.model.toDomainModel
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabel
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ModerationEngineTest {
    private val labelerDefs = mockk<LabelerDefinitionsRepository>(relaxed = true)
    private val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
    private val authRepository = mockk<AuthRepository>(relaxed = true)

    private val myDid = "did:plc:me123"
    private val prefsFlow = MutableStateFlow<BskyPreferences>(PreferencesMapper.LOGGED_OUT_DEFAULTS)

    private lateinit var engine: ModerationEngine

    @Before
    fun setup() {
        every { authRepository.authState } returns MutableStateFlow(AuthState.Authenticated(myDid))
        every { preferencesRepository.preferences } returns prefsFlow
        every { labelerDefs.labelDefs } returns MutableStateFlow(emptyMap())

        engine = ModerationEngine(labelerDefs, preferencesRepository, authRepository)
    }

    @Test
    fun adult_content_off_forces_hide_on_adult_labels() {
        val prefs =
            PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(
                moderationPrefs =
                    ModerationPrefs(
                        adultContentEnabled = false,
                        labels = emptyMap(),
                        labelersPrefs = emptyMap(),
                        labelers = emptyList(),
                        mutedWords = emptyList(),
                        hiddenPosts = emptySet(),
                    ),
            )
        prefsFlow.value = prefs

        val post =
            ModerationSubjectPost(
                uri = "at://did:plc:author/app.bsky.feed.post/123",
                authorDid = "did:plc:author",
                text = "Adult media post",
                labels =
                    listOf(
                        ComAtprotoLabelDefsLabel(
                            src = DID.parse(BSKY_MODERATION_DID),
                            uri = URI.parse("at://did:plc:author/app.bsky.feed.post/123"),
                            `val` = "porn",
                            cts = ATProtocolDate("2026-01-01T00:00:00Z"),
                        ).toDomainModel(),
                    ),
            )

        val decision = engine.moderatePost(post)
        val listUi = decision.ui(ModerationContext.CONTENT_LIST)
        val mediaUi = decision.ui(ModerationContext.CONTENT_MEDIA)

        assertTrue("Adult content should be filtered from list when adultContentEnabled is false", listUi.filter)
        assertTrue("Adult media should be blurred", mediaUi.blur)
    }

    @Test
    fun muted_words_filter_from_content_list() {
        val prefs =
            PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(
                moderationPrefs =
                    ModerationPrefs(
                        adultContentEnabled = true,
                        labels = emptyMap(),
                        labelersPrefs = emptyMap(),
                        labelers = emptyList(),
                        mutedWords =
                            listOf(
                                MutedWord(
                                    id = "1",
                                    value = "spoiler",
                                    targets = setOf(MutedWordTarget.CONTENT),
                                    actorTarget = null,
                                    expiresAt = null,
                                ),
                            ),
                        hiddenPosts = emptySet(),
                    ),
            )
        prefsFlow.value = prefs

        val post =
            ModerationSubjectPost(
                uri = "at://did:plc:author/app.bsky.feed.post/123",
                authorDid = "did:plc:author",
                text = "Major spoiler for the movie!",
                labels = emptyList(),
            )

        val decision = engine.moderatePost(post)
        val listUi = decision.ui(ModerationContext.CONTENT_LIST)

        assertTrue("Post containing muted word should be filtered from content list", listUi.filter)
    }
}
