package blue.catbird.data.repository

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.search.SearchFilters
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.petrel.network.NetworkService
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedSearchPostsV2Output
import blue.catbird.petrel.generated.searchPostsV2
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SearchRepositoryTest {

    private val client: ATProtoClient = mockk(relaxed = true)
    private val preferencesRepository: PreferencesRepository = mockk(relaxed = true)
    private val settingsRepository: SettingsRepository = mockk(relaxed = true)
    private lateinit var repo: SearchRepository

    @Before
    fun setup() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedSearchPostsV2Kt")
        val prefsFlow = MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        every { preferencesRepository.preferences } returns prefsFlow
        every { settingsRepository.contentLanguages } returns listOf("en", "ja")
        repo = SearchRepositoryImpl(client, preferencesRepository, settingsRepository)
    }

    private fun makePostView(uriStr: String): AppBskyFeedDefsPostView {
        val record = buildJsonObject {
            put("text", "Post content for $uriStr")
        }
        val author = AppBskyActorDefsProfileViewBasic(
            did = DID.parse("did:plc:author1"),
            handle = Handle("author.bsky.social"),
            displayName = "Author",
            avatar = null,
        )
        return AppBskyFeedDefsPostView(
            uri = ATProtocolURI(uriStr),
            cid = CID("bafyreigcid"),
            author = author,
            record = record,
            indexedAt = ATProtocolDate("2024-01-01T00:00:00Z"),
        )
    }

    @Test
    fun `searchPosts surfaces detected languages and dedupes`() = runTest {
        val output = AppBskyFeedSearchPostsV2Output(
            cursor = "next-cursor",
            hitsTotal = 2,
            posts = listOf(
                makePostView("at://did:plc:123/app.bsky.feed.post/1"),
                makePostView("at://did:plc:123/app.bsky.feed.post/1"), // Duplicate
                makePostView("at://did:plc:123/app.bsky.feed.post/2"),
            ),
            detectedQueryLanguages = listOf("ja"),
        )
        coEvery {
            client.app.bsky.feed.searchPostsV2(any())
        } returns ATProtoResponse(
            responseCode = 200,
            data = output,
        )

        val result = repo.searchPosts("こんにちは", SearchFilters(), sort = "top")
        assertTrue(result.isSuccess)
        val page = result.getOrThrow()
        assertEquals(listOf("at://did:plc:123/app.bsky.feed.post/1", "at://did:plc:123/app.bsky.feed.post/2"), page.posts.map { it.uri })
        assertEquals(listOf("ja"), page.detectedQueryLanguages)
        assertEquals("next-cursor", page.cursor)
        assertTrue(page.hasMore)
    }

    @Test
    fun `searchPosts propagates failure on non-200 or null data`() = runTest {
        coEvery {
            client.app.bsky.feed.searchPostsV2(any())
        } returns ATProtoResponse(
            responseCode = 500,
            data = null,
        )
        val result = repo.searchPosts("error query", SearchFilters())
        assertTrue(result.isFailure)
    }
}
