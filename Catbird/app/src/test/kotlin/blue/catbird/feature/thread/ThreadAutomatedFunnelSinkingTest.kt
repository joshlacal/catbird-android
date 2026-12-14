package blue.catbird.feature.thread

import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyActorDefsViewerState
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsViewerState
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabel
import blue.catbird.services.moderation.LabelerDefinitionsRepository
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.PostModeration
import blue.catbird.services.notifications.AutomatedFunnelLabelPolicy
import blue.catbird.util.postFixtureUri
import blue.catbird.util.recordFixtureCid
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ThreadAutomatedFunnelSinkingTest {
    private val now = Instant.parse("2026-12-13T18:00:00Z")
    private val viewerDid = "did:plc:viewer123"

    private fun funnelAtprotoLabel(
        uri: String,
        src: String = AutomatedFunnelLabelPolicy.INTEL_LABELER_DID,
        exp: String? = "2026-12-27T12:00:00Z",
        neg: Boolean = false,
    ): ComAtprotoLabelDefsLabel =
        ComAtprotoLabelDefsLabel(
            src = DID.parse(src),
            uri = URI.parse(uri),
            `val` = AutomatedFunnelLabelPolicy.LABEL_VALUE,
            neg = if (neg) true else null,
            cts = ATProtocolDate("2026-12-13T12:00:00Z"),
            exp = exp?.let { ATProtocolDate(it) },
        )

    private fun makeItem(
        name: String,
        depth: Int,
        authorDid: String = "did:plc:$name",
        isFollowed: Boolean = false,
        isMuted: Boolean = false,
        authorLabels: List<ComAtprotoLabelDefsLabel> = emptyList(),
        postLabels: List<ComAtprotoLabelDefsLabel> = emptyList(),
        parentName: String? = null,
        moreParents: Boolean = false,
    ): ThreadItemV2 {
        val uri = postFixtureUri(name)
        val record =
            buildJsonObject {
                put("text", "Reply $name")
                if (parentName != null) {
                    val parentUri = postFixtureUri(parentName)
                    putJsonObject("reply") {
                        putJsonObject("parent") { put("uri", parentUri) }
                        putJsonObject("root") { put("uri", parentUri) }
                    }
                }
            }
        return ThreadItemV2(
            uri = uri,
            depth = depth,
            post =
                AppBskyFeedDefsPostView(
                    uri = ATProtocolURI(uri),
                    cid = CID(recordFixtureCid(uri)),
                    author =
                        AppBskyActorDefsProfileViewBasic(
                            did = DID.parse(authorDid),
                            handle = Handle("$name.bsky.social"),
                            viewer =
                                AppBskyActorDefsViewerState(
                                    muted = isMuted,
                                    following = if (isFollowed) ATProtocolURI("at://$viewerDid/app.bsky.graph.follow/$name") else null,
                                ),
                            labels = authorLabels.ifEmpty { null },
                        ),
                    record = record,
                    indexedAt = ATProtocolDate("2026-12-13T15:00:00Z"),
                    viewer = AppBskyFeedDefsViewerState(),
                    labels = postLabels.ifEmpty { null },
                ),
            moreParents = moreParents,
        )
    }

    private fun mixedFunnelThreadItems(): List<ThreadItemV2> =
        listOf(
            makeItem("anchor", depth = 0, authorDid = "did:plc:op"),
            makeItem(
                name = "bot1",
                depth = 1,
                authorDid = "did:plc:bot1",
                authorLabels = listOf(funnelAtprotoLabel(uri = "did:plc:bot1")),
            ),
            makeItem("human1", depth = 1, authorDid = "did:plc:human1"),
            makeItem(
                name = "bot2",
                depth = 1,
                authorDid = "did:plc:bot2",
                postLabels = listOf(funnelAtprotoLabel(uri = postFixtureUri("bot2"))),
            ),
            makeItem("human2", depth = 1, authorDid = "did:plc:human2"),
        )

    @Test
    fun sinksLabeledRepliesCollapsedBelowHumanReplies() {
        val collapsed =
            buildThreadDisplay(
                items = mixedFunnelThreadItems(),
                view = ThreadViewOption.TREE,
                viewerDid = viewerDid,
                hiddenPostUris = emptySet(),
                threadgateHiddenReplies = emptySet(),
                automatedFunnel = ThreadAutomatedFunnelOptions(expanded = false, now = now),
            )

        assertEquals(
            listOf(postFixtureUri("anchor"), postFixtureUri("human1"), postFixtureUri("human2")),
            collapsed.filterIsInstance<ThreadDisplayItem.Post>().map { it.item.uri },
        )
        val disclosure = collapsed.filterIsInstance<ThreadDisplayItem.AutomatedFunnelDisclosure>().single()
        assertEquals(2, disclosure.hiddenCount)
        assertFalse(disclosure.isExpanded)
        assertTrue(collapsed.indexOf(disclosure) > collapsed.indexOfLast { it is ThreadDisplayItem.Post })
        assertEquals(collapsed.size, collapsed.map { it.key }.toSet().size)
    }

    @Test
    fun expandsSunkLabeledRepliesInlineWithUniqueKeys() {
        val expanded =
            buildThreadDisplay(
                items = mixedFunnelThreadItems(),
                view = ThreadViewOption.TREE,
                viewerDid = viewerDid,
                hiddenPostUris = emptySet(),
                threadgateHiddenReplies = emptySet(),
                automatedFunnel = ThreadAutomatedFunnelOptions(expanded = true, now = now),
            )

        val disclosure = expanded.filterIsInstance<ThreadDisplayItem.AutomatedFunnelDisclosure>().single()
        assertEquals(2, disclosure.hiddenCount)
        assertTrue(disclosure.isExpanded)
        assertEquals(
            listOf(
                postFixtureUri("anchor"),
                postFixtureUri("human1"),
                postFixtureUri("human2"),
                postFixtureUri("bot1"),
                postFixtureUri("bot2"),
            ),
            expanded.filterIsInstance<ThreadDisplayItem.Post>().map { it.item.uri },
        )
        val disclosureIdx = expanded.indexOf(disclosure)
        val bot1Idx = expanded.indexOfFirst { it is ThreadDisplayItem.Post && it.item.uri == postFixtureUri("bot1") }
        val human2Idx = expanded.indexOfFirst { it is ThreadDisplayItem.Post && it.item.uri == postFixtureUri("human2") }
        assertTrue(human2Idx < disclosureIdx && disclosureIdx < bot1Idx)
        assertEquals(expanded.size, expanded.map { it.key }.toSet().size)
    }

    @Test
    fun followedViewerSelfNegatedAndExpiredRepliesAreNotSunk() {
        val anchor = makeItem("anchor", depth = 0, authorDid = "did:plc:op")
        val followedBot =
            makeItem(
                name = "followed",
                depth = 1,
                authorDid = "did:plc:followed",
                isFollowed = true,
                authorLabels = listOf(funnelAtprotoLabel(uri = "did:plc:followed")),
            )
        val viewerSelf =
            makeItem(
                name = "self",
                depth = 1,
                authorDid = viewerDid,
                authorLabels = listOf(funnelAtprotoLabel(uri = viewerDid)),
            )
        val negatedBot =
            makeItem(
                name = "negated",
                depth = 1,
                authorDid = "did:plc:negated",
                authorLabels =
                    listOf(
                        funnelAtprotoLabel(uri = "did:plc:negated", neg = false),
                        funnelAtprotoLabel(uri = "did:plc:negated", neg = true),
                    ),
            )
        val expiredBot =
            makeItem(
                name = "expired",
                depth = 1,
                authorDid = "did:plc:expired",
                authorLabels = listOf(funnelAtprotoLabel(uri = "did:plc:expired", exp = "2026-12-13T17:00:00Z")),
            )

        val display =
            buildThreadDisplay(
                items = listOf(anchor, followedBot, viewerSelf, negatedBot, expiredBot),
                view = ThreadViewOption.LINEAR,
                viewerDid = viewerDid,
                hiddenPostUris = emptySet(),
                threadgateHiddenReplies = emptySet(),
                automatedFunnel = ThreadAutomatedFunnelOptions(now = now),
            )

        assertTrue(display.filterIsInstance<ThreadDisplayItem.AutomatedFunnelDisclosure>().isEmpty())
        assertEquals(
            listOf(
                postFixtureUri("anchor"),
                postFixtureUri("followed"),
                postFixtureUri("self"),
                postFixtureUri("negated"),
                postFixtureUri("expired"),
            ),
            display.filterIsInstance<ThreadDisplayItem.Post>().map { it.item.uri },
        )
    }

    @Test
    fun sunkFunnelSubtreeKeepsChildrenTogetherAndPreservesMutedOtherPrecedence() {
        val anchor = makeItem("anchor", depth = 0, authorDid = "did:plc:op")
        val bot =
            makeItem(
                name = "bot",
                depth = 1,
                authorDid = "did:plc:bot",
                authorLabels = listOf(funnelAtprotoLabel(uri = "did:plc:bot")),
            )
        val mutedChild = makeItem("mutedchild", depth = 2, authorDid = "did:plc:muted", isMuted = true)
        val siblingChild = makeItem("siblingchild", depth = 2, authorDid = "did:plc:humanchild")
        val mutedBot =
            makeItem(
                name = "mutedbot",
                depth = 1,
                authorDid = "did:plc:mutedbot",
                isMuted = true,
                authorLabels = listOf(funnelAtprotoLabel(uri = "did:plc:mutedbot")),
            )
        val human = makeItem("human", depth = 1, authorDid = "did:plc:human")

        val display =
            buildThreadDisplay(
                items = listOf(anchor, bot, mutedChild, siblingChild, mutedBot, human),
                view = ThreadViewOption.TREE,
                viewerDid = viewerDid,
                hiddenPostUris = emptySet(),
                threadgateHiddenReplies = emptySet(),
                automatedFunnel = ThreadAutomatedFunnelOptions(expanded = true, now = now),
            )

        // Normal replies remain clean; siblingChild stays inside bot's sunk subtree, not leaked to mainReplies.
        val disclosure = display.filterIsInstance<ThreadDisplayItem.AutomatedFunnelDisclosure>().single()
        assertEquals(2, disclosure.hiddenCount)
        assertTrue(display.any { it is ThreadDisplayItem.ShowOtherReplies })
        assertEquals(
            listOf(
                postFixtureUri("anchor"),
                postFixtureUri("human"),
                postFixtureUri("bot"),
                postFixtureUri("siblingchild"),
            ),
            display.filterIsInstance<ThreadDisplayItem.Post>().map { it.item.uri },
        )
        assertEquals(display.size, display.map { it.key }.toSet().size)
    }

    @Test
    fun preservesCollapsedCycleAndReadMoreUpBehaviorAlongsideFunnelSinking() {
        val cyclicItems =
            listOf(
                makeItem("spam", depth = -2, parentName = "spam", moreParents = true),
                makeItem("spam", depth = -1, parentName = "spam"),
                makeItem("spam", depth = 0, parentName = "spam"),
                makeItem(
                    name = "funnel",
                    depth = 1,
                    authorDid = "did:plc:funnel",
                    authorLabels = listOf(funnelAtprotoLabel(uri = "did:plc:funnel")),
                ),
                makeItem("human", depth = 1, authorDid = "did:plc:human"),
            )

        val cyclicDisplay =
            buildThreadDisplay(
                items = cyclicItems,
                view = ThreadViewOption.LINEAR,
                viewerDid = viewerDid,
                hiddenPostUris = emptySet(),
                threadgateHiddenReplies = emptySet(),
                automatedFunnel = ThreadAutomatedFunnelOptions(expanded = false, now = now),
            )

        assertFalse(cyclicDisplay.any { it is ThreadDisplayItem.ReadMoreUp })
        assertEquals(1, cyclicDisplay.filterIsInstance<ThreadDisplayItem.CollapsedCycle>().size)
        assertEquals(1, cyclicDisplay.filterIsInstance<ThreadDisplayItem.AutomatedFunnelDisclosure>().single().hiddenCount)
        assertEquals(
            listOf(postFixtureUri("spam"), postFixtureUri("human")),
            cyclicDisplay.filterIsInstance<ThreadDisplayItem.Post>().map { it.item.uri },
        )
        assertEquals(cyclicDisplay.size, cyclicDisplay.map { it.key }.toSet().size)

        val validParentItems =
            listOf(
                makeItem("root", depth = -1, moreParents = true),
                makeItem("anchor", depth = 0, parentName = "root"),
                makeItem(
                    name = "funnel2",
                    depth = 1,
                    authorDid = "did:plc:funnel2",
                    authorLabels = listOf(funnelAtprotoLabel(uri = "did:plc:funnel2")),
                ),
            )
        val validDisplay =
            buildThreadDisplay(
                items = validParentItems,
                view = ThreadViewOption.LINEAR,
                viewerDid = viewerDid,
                hiddenPostUris = emptySet(),
                threadgateHiddenReplies = emptySet(),
                automatedFunnel = ThreadAutomatedFunnelOptions(expanded = false, now = now),
            )
        assertTrue(validDisplay.any { it is ThreadDisplayItem.ReadMoreUp })
        assertTrue(validDisplay.filterIsInstance<ThreadDisplayItem.CollapsedCycle>().isEmpty())
        assertEquals(1, validDisplay.filterIsInstance<ThreadDisplayItem.AutomatedFunnelDisclosure>().single().hiddenCount)
    }

    @Test
    fun moderationEngineDoesNotBlurExpandedAutomatedFunnelRepliesByDefault() {
        val labelerDefs = mockk<LabelerDefinitionsRepository>(relaxed = true)
        val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
        val authRepository = mockk<AuthRepository>(relaxed = true)
        every { labelerDefs.labelDefs } returns MutableStateFlow(emptyMap())
        every { preferencesRepository.preferences } returns
            MutableStateFlow(
                PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(
                    moderationPrefs =
                        ModerationPrefs(
                            adultContentEnabled = true,
                            labels = emptyMap(),
                            labelersPrefs = emptyMap(),
                            labelers = listOf(AutomatedFunnelLabelPolicy.INTEL_LABELER_DID),
                            mutedWords = emptyList(),
                            hiddenPosts = emptySet(),
                        ),
                ),
            )
        every { authRepository.authState } returns MutableStateFlow(AuthState.Authenticated(viewerDid))

        val engine = ModerationEngine(labelerDefs, preferencesRepository, authRepository)
        val botReply =
            makeItem(
                name = "bot",
                depth = 1,
                authorDid = "did:plc:bot",
                authorLabels = listOf(funnelAtprotoLabel(uri = "did:plc:bot")),
            )

        val decisions = mutableMapOf<String, PostModeration>()
        engine.moderateThreadItems(listOf(botReply), decisions)
        val moderation = decisions[botReply.uri]
        if (moderation != null) {
            assertFalse(moderation.list.blur)
            assertFalse(moderation.list.filter)
            assertFalse(moderation.view.blur)
        }
    }
}
