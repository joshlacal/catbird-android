package blue.catbird.services.moderation

import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.feed.FeedPager
import blue.catbird.data.feed.FeedPagerDeps
import blue.catbird.data.local.entities.toEntity
import blue.catbird.data.local.entities.toReadablePost
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.repository.toDomainModel
import blue.catbird.data.repository.toThreadContext
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.feed.FeedTuner
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedImage
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.domain.model.ThreadSliceKind
import blue.catbird.feature.thread.moderateThreadItems
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyActorDefsViewerState
import blue.catbird.petrel.generated.AppBskyFeedDefsFeedViewPost
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabel
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.util.recordFixtureCid
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class FeedModerationSubjectTest {
    private val author = DID.parse("did:plc:alice")
    private val uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.post/1")
    private val date = ATProtocolDate("2025-12-01T00:00:00Z")
    private val label =
        ComAtprotoLabelDefsLabel(
            src = DID.parse("did:plc:labeler"),
            uri = URI.parse(uri.value),
            `val` = "spoiler",
            cts = date,
        )
    private val view =
        AppBskyFeedDefsPostView(
            uri = uri,
            cid = CID(recordFixtureCid("moderated-post")),
            author =
                AppBskyActorDefsProfileViewBasic(
                    did = author,
                    handle = Handle("alice.example"),
                    labels = listOf(label.copy(uri = URI.parse(author.value))),
                    viewer = AppBskyActorDefsViewerState(muted = true),
                ),
            labels = listOf(label),
            record =
                buildJsonObject {
                    put("text", "hello")
                    putJsonArray("tags") { add("film") }
                },
            indexedAt = date,
        )

    @Test
    fun liveAndCachedPostsPreserveIssuerAudienceTagsAndMediaText() {
        val post =
            checkNotNull(AppBskyFeedDefsFeedViewPost(post = view).toDomainModel()).copy(
                facets = listOf(RichTextFacet(0, 5, FacetFeature.Hashtag("movie"))),
                embed = FeedEmbed.Images(listOf(FeedImage("thumb", "image", "ending", null))),
            )
        val live = post.toModerationSubject()
        assertEquals(listOf("film", "movie"), live.tags)
        assertEquals(listOf("ending"), live.altTexts)
        assertEquals("did:plc:labeler", live.labels.single().src)
        assertEquals(author.value, live.authorLabels.single().uri)
        assertEquals(true, live.authorViewer?.muted)
        assertEquals(live, post.toEntity("home", "viewer", 0).toDomainModel().toModerationSubject())
        val parent =
            view.toThreadContext().copy(
                moderation = view.toThreadContext().moderation.copy(altTexts = listOf("video description")),
            )
        val reply = post.copy(uri = uri.value + "reply", parentPost = parent, sliceKind = ThreadSliceKind.PARENT_REPLY)
        val cachedReply = reply.toEntity("home", "viewer", 0).toDomainModel()
        val context =
            FeedTuner()
                .tune(listOf(cachedReply))
                .single()
                .items
                .first()
                .toModerationSubject()
        assertEquals(live.labels, context.labels)
        assertEquals(live.authorViewer, context.authorViewer)
        assertEquals(listOf("film"), context.tags)
        assertEquals(listOf("video description"), context.altTexts)
    }

    @Test
    fun issuerPreferenceAppliesToTheLivePagerAndThreadAndMalformedThreadRecordsBecomeUnavailable() =
        runTest {
            val default = PreferencesMapper.LOGGED_OUT_DEFAULTS
            val prefs = MutableStateFlow(default)
            val repository = mockk<PreferencesRepository> { every { preferences } returns prefs }
            val auth = mockk<AuthRepository> { every { authState } returns MutableStateFlow(AuthState.Unauthenticated) }
            val labelers = mockk<LabelerDefinitionsRepository> { every { labelDefs } returns MutableStateFlow(emptyMap()) }
            val engine = ModerationEngine(labelers, repository, auth)
            val pager =
                FeedPager(
                    backgroundScope,
                    FeedDescriptor.Following,
                    FeedPagerDeps(
                        mockk(relaxed = true),
                        repository,
                        mockk(relaxed = true),
                        engine,
                        PostShadowManager(),
                        ProfileShadowManager(),
                    ),
                )
            val visible = view.copy(author = view.author.copy(viewer = null, labels = emptyList()))
            val post = checkNotNull(AppBskyFeedDefsFeedViewPost(post = visible).toDomainModel())

            fun visibleSlices() = pager.recalculateRows(listOf(post), default.feedViewPrefs, emptySet(), emptySet(), emptySet()).first
            prefs.value =
                default.copy(
                    moderationPrefs =
                        default.moderationPrefs.copy(
                            labelersPrefs = mapOf(label.src.value to mapOf("spoiler" to LabelPreference.HIDE)),
                        ),
                )
            assertTrue(visibleSlices().isEmpty())
            prefs.value = default.copy(moderationPrefs = default.moderationPrefs.copy(labels = mapOf("spoiler" to LabelPreference.WARN)))
            assertEquals(
                true,
                visibleSlices()
                    .single()
                    .post.moderationListUi
                    ?.blur,
            )
            val thread = ThreadItemV2(uri.value, 0, visible)
            val decisions = mutableMapOf<String, PostModeration>()
            val rows =
                engine.moderateThreadItems(
                    listOf(thread, thread.copy(uri = "invalid", post = visible.copy(record = JsonPrimitive(1)))),
                    decisions,
                )
            assertEquals(true, decisions[uri.value]?.view?.blur)
            assertTrue(rows.last().isNotFound)
            assertNull(rows.last().post)
        }

    @Test
    fun legacyLabelsKeepGlobalValueWithoutInventingIssuerAndDamagedRowsAreSkipped() {
        val post = checkNotNull(AppBskyFeedDefsFeedViewPost(post = view).toDomainModel())
        val row = post.toEntity("home", "viewer", 0)
        val oldLabel =
            row
                .copy(labelsJson = """["!hide"]""")
                .toDomainModel()
                .toModerationSubject()
                .labels
                .single()
        assertEquals("!hide", oldLabel.value)
        assertTrue(oldLabel.src.isEmpty())
        assertNull(row.copy(labelsJson = """{"labels":42}""").toReadablePost())
        val now = Instant.parse("2025-12-01T00:00:01Z")
        assertFalse(oldLabel.copy(exp = "2025-12-01T01:00:01.00000000000+01:00").isActive(now))
        assertFalse(oldLabel.copy(neg = true).isActive(now))
        assertTrue(oldLabel.copy(exp = "2025-12-01T00:00:02Z").isActive(now))
    }
}
