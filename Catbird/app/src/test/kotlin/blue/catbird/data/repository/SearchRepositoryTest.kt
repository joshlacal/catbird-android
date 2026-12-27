package blue.catbird.data.repository

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.search.SearchFilters
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedSearchPostsV2Output
import blue.catbird.petrel.generated.AppBskyFeedSearchPostsV2Parameters
import blue.catbird.petrel.generated.searchPostsV2
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.petrel.network.NetworkService
import blue.catbird.services.moderation.ModerationCause
import blue.catbird.services.moderation.ModerationContext
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.ModerationUi
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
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
    private val moderation: ModerationEngine = mockk()
    private lateinit var repo: SearchRepository

    @Before
    fun setup() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedSearchPostsV2Kt")
        val prefsFlow = MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        every { preferencesRepository.preferences } returns prefsFlow
        every { settingsRepository.contentLanguages } returns listOf("en", "ja")
        every { moderation.moderatePost(any()) } returns ModerationDecision(emptyList(), isMe = false)
        repo = SearchRepositoryImpl(client, preferencesRepository, settingsRepository, moderation)
    }

    private fun makePostView(uriStr: String): AppBskyFeedDefsPostView {
        val record =
            buildJsonObject {
                put("text", "Post content for $uriStr")
            }
        val author =
            AppBskyActorDefsProfileViewBasic(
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
    fun `author search filters hidden posts and retains media warnings`() =
        runTest {
            val hidden = makePostView("at://did:plc:123/app.bsky.feed.post/hidden")
            val warning = makePostView("at://did:plc:123/app.bsky.feed.post/warning")
            val media = ModerationUi(false, true, false, false, false, ModerationCause.Muted)
            val decision = mockk<ModerationDecision>()
            every { moderation.moderatePost(match { it.uri.endsWith("/hidden") }) } returns
                ModerationDecision(listOf(ModerationCause.HiddenPost), false)
            every { moderation.moderatePost(match { it.uri.endsWith("/warning") }) } returns decision
            every { decision.allCauses } returns listOf(ModerationCause.Muted)
            every { decision.ui(ModerationContext.CONTENT_LIST) } returns ModerationUi(false, false, false, false, false, null)
            every { decision.ui(ModerationContext.CONTENT_MEDIA) } returns media
            coEvery {
                client.app.bsky.feed
                    .searchPostsV2(any())
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = AppBskyFeedSearchPostsV2Output(posts = listOf(hidden, warning), cursor = "next"),
                )

            val page = repo.searchPosts("from:author.bsky.social", SearchFilters(author = "author.bsky.social")).getOrThrow()
            assertEquals(listOf(warning.uri.toString()), page.posts.map { it.uri })
            assertEquals(media, page.posts.single().moderationMediaUi)
            assertEquals("next", page.cursor)
        }

    @Test
    fun `searchPosts surfaces detected languages and dedupes`() =
        runTest {
            val output =
                AppBskyFeedSearchPostsV2Output(
                    cursor = "next-cursor",
                    hitsTotal = 2,
                    posts =
                        listOf(
                            makePostView("at://did:plc:123/app.bsky.feed.post/1"),
                            makePostView("at://did:plc:123/app.bsky.feed.post/1"), // Duplicate
                            makePostView("at://did:plc:123/app.bsky.feed.post/2"),
                        ),
                    detectedQueryLanguages = listOf("ja"),
                )
            coEvery {
                client.app.bsky.feed
                    .searchPostsV2(any())
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = output,
                )

            val result = repo.searchPosts("こんにちは", SearchFilters(), sort = "top")
            assertTrue(result.isSuccess)
            val page = result.getOrThrow()
            assertEquals(
                listOf("at://did:plc:123/app.bsky.feed.post/1", "at://did:plc:123/app.bsky.feed.post/2"),
                page.posts.map { it.uri },
            )
            assertEquals(listOf("ja"), page.detectedQueryLanguages)
            assertEquals("next-cursor", page.cursor)
            assertTrue(page.hasMore)
        }

    @Test
    fun `searchPosts propagates failure on non-200 or null data`() =
        runTest {
            coEvery {
                client.app.bsky.feed
                    .searchPostsV2(any())
            } returns
                ATProtoResponse(
                    responseCode = 500,
                    data = null,
                )
            val result = repo.searchPosts("error query", SearchFilters())
            assertTrue(result.isFailure)
        }

    private val service = mockk<NetworkService>()
    private val sent = slot<Any>()

    private fun declared(
        output: AppBskyFeedSearchPostsV2Output?,
        code: Int = 200,
    ) {
        every { client.networkService } returns service
        coEvery {
            service.performRequestInternal<AppBskyFeedSearchPostsV2Output>(
                typeInfo = any(),
                method = "GET",
                endpoint = "app.bsky.feed.searchPostsV2",
                queryParams = null,
                headers = mapOf("Accept" to "application/json"),
                body = null,
                queryItems = capture(sent),
            )
        } returns ATProtoResponse(responseCode = code, data = output)
    }

    private fun topicPost(
        key: String,
        topic: JsonElement,
    ) = makePostView("at://did:plc:123/app.bsky.feed.post/$key").copy(
        record =
            buildJsonObject {
                put("text", "Unrelated text")
                put("topic", topic)
            },
    )

    private fun topicValue(value: String) = buildJsonObject { put("value", value) }

    @Test
    fun `declared topic uses the exact wire filter and only accepts matching metadata`() =
        runTest {
            val hit = topicPost("hit", topicValue("C++ & 日本"))
            val hidden = topicPost("hidden", topicValue("c++ & 日本"))
            every { moderation.moderatePost(match { it.uri.endsWith("/hidden") }) } returns
                ModerationDecision(listOf(ModerationCause.HiddenPost), false)
            val posts =
                listOf(
                    hit,
                    hit,
                    hidden,
                    topicPost("partial", topicValue("c++ & 日本語")),
                    topicPost("string", JsonPrimitive("c++ & 日本")),
                    makePostView("at://did:plc:123/app.bsky.feed.post/other"),
                )
            declared(AppBskyFeedSearchPostsV2Output(posts = posts, cursor = "next"))
            val result = repo.searchTopicPosts("c++ & 日本", "recent", "abc", TopicSearchMode.DECLARED).getOrThrow()
            assertEquals(
                listOf("cursor" to "abc", "limit" to "25", "sort" to "recent", "topics" to "c++ & 日本"),
                sent.captured,
            )
            assertEquals(TopicSearchMode.DECLARED, result.mode)
            assertEquals("next", result.page.cursor)
            assertEquals(listOf(hit.uri.toString()), result.page.posts.map { it.uri })
            coVerify(exactly = 0) {
                client.app.bsky.feed
                    .searchPostsV2(any())
            }
        }

    @Test
    fun `only a raw empty first page starts literal keyword search and its own cursor chain`() =
        runTest {
            declared(AppBskyFeedSearchPostsV2Output(posts = emptyList()))
            val queries = mutableListOf<AppBskyFeedSearchPostsV2Parameters>()
            val post = makePostView("at://did:plc:123/app.bsky.feed.post/other")
            coEvery {
                client.app.bsky.feed
                    .searchPostsV2(capture(queries))
            } returns
                ATProtoResponse(200, AppBskyFeedSearchPostsV2Output(posts = listOf(post), cursor = "kw"))
            val result = repo.searchTopicPosts("from:birds", "top", null, TopicSearchMode.DECLARED).getOrThrow()
            assertEquals(listOf("limit" to "25", "sort" to "top", "topics" to "from:birds"), sent.captured)
            assertEquals(TopicSearchMode.KEYWORD, result.mode)
            assertEquals(
                post.uri.toString(),
                result.page.posts
                    .single()
                    .uri,
            )
            repo.searchTopicPosts("from:birds", "top", result.page.cursor, result.mode).getOrThrow()
            val first = AppBskyFeedSearchPostsV2Parameters(query = "from:birds", sort = "top", limit = 25)
            assertEquals(listOf(first, first.copy(cursor = "kw")), queries)
            coVerify(exactly = 1) {
                service.performRequestInternal<AppBskyFeedSearchPostsV2Output>(any(), any(), any(), any(), any(), any(), any())
            }
        }

    @Test
    fun `ignored filters and all hidden pages never trigger keyword fallback`() =
        runTest {
            val malformed = topicPost("malformed", buildJsonObject { put("value", 42) })
            declared(AppBskyFeedSearchPostsV2Output(posts = listOf(malformed)))
            assertTrue(repo.searchTopicPosts("42", "top", null, TopicSearchMode.DECLARED).isFailure)
            every { moderation.moderatePost(any()) } returns ModerationDecision(listOf(ModerationCause.HiddenPost), false)
            declared(AppBskyFeedSearchPostsV2Output(posts = listOf(topicPost("hidden", topicValue("42")))))
            val hidden = repo.searchTopicPosts("42", "top", null, TopicSearchMode.DECLARED).getOrThrow()
            assertEquals(TopicSearchMode.DECLARED, hidden.mode)
            assertTrue(hidden.page.posts.isEmpty())
            coVerify(exactly = 0) {
                client.app.bsky.feed
                    .searchPostsV2(any())
            }
        }

    @Test
    fun `errors pagination and empty pages with more hits never trigger keyword fallback`() =
        runTest {
            val empty = AppBskyFeedSearchPostsV2Output(posts = emptyList())
            for (code in listOf(400, 401, 403, 429, 500)) {
                declared(empty, code)
                assertTrue(repo.searchTopicPosts("art", "top", null, TopicSearchMode.DECLARED).isFailure)
            }
            declared(null)
            assertTrue(repo.searchTopicPosts("art", "top", null, TopicSearchMode.DECLARED).isFailure)
            declared(empty)
            repo.searchTopicPosts("art", "top", "next", TopicSearchMode.DECLARED).getOrThrow()
            for (output in listOf(empty.copy(cursor = "next"), empty.copy(hitsTotal = 2))) {
                declared(output)
                val result = repo.searchTopicPosts("art", "top", null, TopicSearchMode.DECLARED).getOrThrow()
                assertEquals(TopicSearchMode.DECLARED, result.mode)
                assertEquals(output.cursor, result.page.cursor)
            }
            coVerify(exactly = 0) {
                client.app.bsky.feed
                    .searchPostsV2(any())
            }
        }

    @Test
    fun `cancelled request stays cancelled without a keyword request`() =
        runTest {
            every { client.networkService } returns service
            coEvery {
                service.performRequestInternal<AppBskyFeedSearchPostsV2Output>(any(), any(), any(), any(), any(), any(), any())
            } throws CancellationException()
            val failure = runCatching { repo.searchTopicPosts("birds", "top", null, TopicSearchMode.DECLARED) }.exceptionOrNull()
            assertTrue(failure is CancellationException)
            coVerify(exactly = 0) {
                client.app.bsky.feed
                    .searchPostsV2(any())
            }
        }
}
