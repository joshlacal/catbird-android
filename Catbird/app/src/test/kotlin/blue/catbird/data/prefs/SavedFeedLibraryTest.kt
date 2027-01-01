package blue.catbird.data.prefs

import android.content.Context
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.AuthMode
import blue.catbird.petrel.client.gatewayAs
import blue.catbird.petrel.generated.AppBskyActorDefsSavedFeed
import blue.catbird.petrel.generated.AppBskyActorDefsSavedFeedsPrefV2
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
import io.mockk.unmockkStatic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import blue.catbird.petrel.generated.AppBskyActorDefsPreferencesPreferencesUnion as Preference

class SavedFeedLibraryTest {
    private val owner = "did:plc:reader"
    private val active = MutableStateFlow(AuthState.Authenticated(owner))
    private val client = mockk<ATProtoClient>(relaxed = true)
    private val auth = mockk<AuthRepository>()
    private val context = mockk<Context>(relaxed = true)
    private val first = AppBskyActorDefsSavedFeed("a", "feed", "at://a", true)
    private val second = AppBskyActorDefsSavedFeed("b", "list", "at://b", false)
    private val extra = Preference.Unexpected(buildJsonObject { put("future", "value") })
    private val library = SavedFeedLibrary.read(owner, listOf(section(first, second)))
    private var raw = listOf<Preference>(extra, section(first, second))
    private val write = slot<AppBskyActorPutPreferencesInput>()
    private val methods =
        arrayOf(
            "blue.catbird.petrel.client.ATProtoClientGatewayExtKt",
            "blue.catbird.petrel.generated.AppBskyActorGetPreferencesKt",
            "blue.catbird.petrel.generated.AppBskyActorPutPreferencesKt",
        )

    private fun section(vararg feeds: AppBskyActorDefsSavedFeed) =
        Preference.SavedFeedsPrefV2(AppBskyActorDefsSavedFeedsPrefV2(feeds.toList()))

    @Before
    fun setup() {
        mockkStatic(*methods)
        every { auth.authState } returns active
        every { auth.currentAuthenticatedDidOrNull() } answers { active.value.did }
        every { client.getDid() } answers { active.value.did }
        every { client.getAuthMode() } returns AuthMode.OAuth
        coEvery { client.networkService.withDirectOAuthAccount<Any?>(owner, any()) } coAnswers {
            secondArg<suspend () -> Any?>().invoke()
        }
        coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } coAnswers {
            ATProtoResponse(200, AppBskyActorGetPreferencesOutput(raw), null)
        }
        coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(capture(write)) } returns ATProtoResponse(200, Unit, null)
    }

    @After
    fun tearDown() {
        unmockkStatic(*methods)
    }

    @Test
    fun `gateway requests stay bound to the verified editor account`() =
        runTest {
            every { client.getAuthMode() } returns AuthMode.Gateway
            coEvery { client.gatewayAs<Any?>(owner, any()) } coAnswers {
                arg<suspend () -> Any?>(2).invoke()
            }
            val repo = PreferencesRepository(context, client, mockk(relaxed = true), auth, mockk(), TestScope())
            val snapshot = repo.loadFeedLibrary().getOrThrow()
            repo.overwriteSavedFeeds(snapshot, snapshot.feeds.take(1)).getOrThrow()
            assertEquals(owner, repo.preferencesSnapshot.value?.accountDid)
            assertEquals(listOf(extra, section(first)), write.captured.preferences)
            coVerify(exactly = 2) { client.gatewayAs<Any?>(owner, any()) }
        }

    @Test
    fun `only the edited section changes and the requests use the editor owner`() =
        runTest {
            val repo = PreferencesRepository(context, client, mockk(relaxed = true), auth, mockk(), TestScope())
            val loaded = repo.loadFeedLibrary().getOrThrow()
            assertEquals(library, loaded)
            repo.overwriteSavedFeeds(loaded, loaded.feeds.reversed()).getOrThrow()
            assertEquals(owner, repo.preferencesSnapshot.value?.accountDid)
            assertEquals(listOf(extra, section(second, first)), write.captured.preferences)
            coVerify(exactly = 2) { client.networkService.withDirectOAuthAccount<Any?>(owner, any()) }
        }

    @Test
    fun `reject an unsupported feed or ambiguous identity without writing`() {
        val unknown = first.copy(type = "future")
        assertThrows(IllegalStateException::class.java) { SavedFeedLibrary.read(owner, listOf(section(unknown))) }
        assertThrows(IllegalStateException::class.java) { SavedFeedLibrary.read(owner, listOf(section(first, first))) }
        assertThrows(IllegalStateException::class.java) { SavedFeedLibrary.read(owner, listOf(section(first), section(second))) }
    }

    @Test
    fun `changed server order value or pin state and new unsupported types block the write`() =
        runTest {
            val repo = PreferencesRepository(context, client, mockk(relaxed = true), auth, mockk(), TestScope())
            for (changed in listOf(
                section(second, first),
                section(first.copy(value = "at://changed"), second),
                section(first, second.copy(pinned = true)),
                section(first, second, first.copy(id = "new", type = "future")),
            )) {
                raw = listOf(changed)
                assertTrue(repo.overwriteSavedFeeds(library, library.feeds.reversed()).isFailure)
            }
            coVerify(exactly = 0) { any<ATProtoClient.App.Bsky.Actor>().putPreferences(any()) }
        }

    @Test
    fun `switch before save or during the fresh read blocks the write even for identical libraries`() =
        runTest {
            val repo = PreferencesRepository(context, client, mockk(relaxed = true), auth, mockk(), TestScope())
            active.value = AuthState.Authenticated("did:plc:other")
            assertTrue(repo.overwriteSavedFeeds(library, library.feeds.reversed()).isFailure)
            coVerify(exactly = 0) { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) }
            active.value = AuthState.Authenticated(owner)
            coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } coAnswers {
                active.value = AuthState.Authenticated("did:plc:other")
                ATProtoResponse(200, AppBskyActorGetPreferencesOutput(raw), null)
            }
            assertTrue(repo.overwriteSavedFeeds(library, library.feeds.reversed()).exceptionOrNull() is FeedLibraryChanged)
            coVerify(exactly = 0) { any<ATProtoClient.App.Bsky.Actor>().putPreferences(any()) }
        }
}
