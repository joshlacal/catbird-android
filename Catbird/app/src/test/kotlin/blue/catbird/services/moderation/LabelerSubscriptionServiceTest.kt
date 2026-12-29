package blue.catbird.services.moderation

import android.content.Context
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileAssociated
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewDetailed
import blue.catbird.petrel.generated.AppBskyActorGetProfilesOutput
import blue.catbird.petrel.generated.getProfiles
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LabelerSubscriptionServiceTest {
    private val testDispatcher = StandardTestDispatcher()
    private val context = mockk<Context>(relaxed = true)
    private val definitionsRepository = mockk<LabelerDefinitionsRepository>(relaxed = true)
    private val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)

    private fun prefsWithLabelers(dids: List<String>) =
        PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(
            moderationPrefs =
                ModerationPrefs(
                    adultContentEnabled = false,
                    labels = emptyMap(),
                    labelersPrefs = emptyMap(),
                    labelers = dids,
                    mutedWords = emptyList(),
                    hiddenPosts = emptySet(),
                ),
        )

    private fun sampleProfile(
        did: String,
        isLabeler: Boolean,
    ) = AppBskyActorDefsProfileViewDetailed(
        did = DID.parse(did),
        handle = Handle("user.test"),
        associated = AppBskyActorDefsProfileAssociated(labeler = isLabeler),
        labels = emptyList(),
    )

    private lateinit var service: LabelerSubscriptionService

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        io.mockk.mockkStatic("blue.catbird.petrel.generated.AppBskyActorGetProfilesKt")
        service =
            LabelerSubscriptionService(
                context,
                definitionsRepository,
                preferencesRepository,
                atProtoClient,
                CoroutineScope(testDispatcher),
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `subscribe past twenty labelers throws MaxLabelersException`() =
        runTest {
            val twentyDids = (1..20).map { "did:plc:l$it" }
            every { preferencesRepository.preferences } returns MutableStateFlow(prefsWithLabelers(twentyDids))
            coEvery {
                atProtoClient.app.bsky.actor
                    .getProfiles(any())
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = AppBskyActorGetProfilesOutput(profiles = twentyDids.map { sampleProfile(it, true) }),
                )

            val res = service.subscribe("did:plc:new")
            assertTrue(res.exceptionOrNull() is MaxLabelersException)
            coVerify(exactly = 0) { preferencesRepository.addLabeler("did:plc:new") }
        }

    @Test
    fun `unsubscribe from BSKY_MODERATION_DID throws IllegalArgumentException`() =
        runTest {
            val res = service.unsubscribe(BSKY_MODERATION_DID)
            assertTrue(res.exceptionOrNull() is IllegalArgumentException)
        }

    @Test
    fun `refreshLabelers delegates to definitionsRepository refresh`() =
        runTest {
            coEvery { definitionsRepository.refresh() } returns Result.success(Unit)

            val res = service.refreshLabelers()

            assertTrue(res.isSuccess)
            coVerify(exactly = 1) { definitionsRepository.refresh() }
        }
}
