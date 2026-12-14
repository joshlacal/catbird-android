package blue.catbird.services.notifications

import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.domain.model.LabelValue
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileViewerState
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyActorDefsViewerState
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabel
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class AutomatedFunnelLabelPolicyTest {
    private val now = Instant.parse("2026-12-13T18:00:00Z")
    private val viewerDid = "did:plc:viewer123"
    private val botDid = "did:plc:expostoo"
    private val postUri = "at://$botDid/app.bsky.feed.post/reply1"

    private fun funnelLabel(
        src: String = AutomatedFunnelLabelPolicy.INTEL_LABELER_DID,
        uri: String = botDid,
        value: String = AutomatedFunnelLabelPolicy.LABEL_VALUE,
        cts: String = "2026-12-13T12:00:00Z",
        exp: String? = "2026-12-27T12:00:00Z",
        neg: Boolean = false,
    ): LabelValue =
        LabelValue(
            value = value,
            src = src,
            uri = uri,
            cts = cts,
            exp = exp,
            neg = neg,
        )

    private fun prefs(
        labelers: List<String> = emptyList(),
        labels: Map<String, LabelPreference> = emptyMap(),
        labelersPrefs: Map<String, Map<String, LabelPreference>> = emptyMap(),
    ): ModerationPrefs =
        ModerationPrefs(
            adultContentEnabled = true,
            labels = labels,
            labelersPrefs = labelersPrefs,
            labelers = labelers,
            mutedWords = emptyList(),
            hiddenPosts = emptySet(),
        )

    @Test
    fun activeIntelLabelMatchesAndNormalizesCaseAndWhitespace() {
        val active = listOf(funnelLabel(value = " AUTOMATED-FUNNEL "))
        assertTrue(AutomatedFunnelLabelPolicy.hasActiveAutomatedFunnelLabel(active, now = now))
        assertTrue(
            AutomatedFunnelLabelPolicy.shouldSinkThreadReply(
                authorDid = botDid,
                viewerDid = viewerDid,
                isAuthorFollowed = false,
                labels = active,
                now = now,
            ),
        )
        assertTrue(
            AutomatedFunnelLabelPolicy.shouldShowProfileCallout(
                profileDid = botDid,
                viewerDid = viewerDid,
                isOwnProfile = false,
                isFollowedByViewer = false,
                labels = active,
                now = now,
            ),
        )
    }

    @Test
    fun untrustedLabelerIsIgnoredUnlessUserSubscribed() {
        val customLabeler = "did:web:custom.labeler.example"
        val labels = listOf(funnelLabel(src = customLabeler))

        assertFalse(AutomatedFunnelLabelPolicy.hasActiveAutomatedFunnelLabel(labels, now = now))
        assertFalse(
            AutomatedFunnelLabelPolicy.hasActiveAutomatedFunnelLabel(
                labels = labels,
                moderationPrefs = prefs(labelers = listOf("did:web:other.labeler.example")),
                now = now,
            ),
        )
        assertTrue(
            AutomatedFunnelLabelPolicy.hasActiveAutomatedFunnelLabel(
                labels = labels,
                moderationPrefs = prefs(labelers = listOf(customLabeler)),
                now = now,
            ),
        )
    }

    @Test
    fun negatedLabelCancelsMatchingPositiveFromSameLabelerOnly() {
        val negatedSameSrc =
            listOf(
                funnelLabel(cts = "2026-12-13T10:00:00Z", neg = false),
                funnelLabel(cts = "2026-12-13T11:00:00Z", neg = true),
            )
        assertFalse(AutomatedFunnelLabelPolicy.hasActiveAutomatedFunnelLabel(negatedSameSrc, now = now))

        val negatedByStranger =
            listOf(
                funnelLabel(src = AutomatedFunnelLabelPolicy.INTEL_LABELER_DID, neg = false),
                funnelLabel(src = "did:web:stranger.test", neg = true),
            )
        assertTrue(AutomatedFunnelLabelPolicy.hasActiveAutomatedFunnelLabel(negatedByStranger, now = now))
    }

    @Test
    fun expiredLabelDoesNotTriggerAndFutureOffsetTimestampDoes() {
        val expiredPast = listOf(funnelLabel(exp = "2026-12-13T17:59:59Z"))
        val expiredExact = listOf(funnelLabel(exp = "2026-12-13T18:00:00Z"))
        val futureWithOffset = listOf(funnelLabel(exp = "2026-12-27T18:00:00+00:00"))
        val noExpiry = listOf(funnelLabel(exp = null))

        assertFalse(AutomatedFunnelLabelPolicy.hasActiveAutomatedFunnelLabel(expiredPast, now = now))
        assertFalse(AutomatedFunnelLabelPolicy.hasActiveAutomatedFunnelLabel(expiredExact, now = now))
        assertTrue(AutomatedFunnelLabelPolicy.hasActiveAutomatedFunnelLabel(futureWithOffset, now = now))
        assertTrue(AutomatedFunnelLabelPolicy.hasActiveAutomatedFunnelLabel(noExpiry, now = now))
    }

    @Test
    fun userIgnorePreferenceSuppressesLabelPolicy() {
        val labels = listOf(funnelLabel())

        val globalIgnore = prefs(labels = mapOf("automated-funnel" to LabelPreference.IGNORE))
        assertFalse(
            AutomatedFunnelLabelPolicy.hasActiveAutomatedFunnelLabel(
                labels = labels,
                moderationPrefs = globalIgnore,
                now = now,
            ),
        )

        val scopedIgnore =
            prefs(
                labelersPrefs =
                    mapOf(
                        AutomatedFunnelLabelPolicy.INTEL_LABELER_DID to
                            mapOf("automated-funnel" to LabelPreference.IGNORE),
                    ),
            )
        assertFalse(
            AutomatedFunnelLabelPolicy.hasActiveAutomatedFunnelLabel(
                labels = labels,
                moderationPrefs = scopedIgnore,
                now = now,
            ),
        )
    }

    @Test
    fun followedAuthorsAndViewerSelfAreExemptInThreadReplies() {
        val labels = listOf(funnelLabel())

        assertFalse(
            AutomatedFunnelLabelPolicy.shouldSinkThreadReply(
                authorDid = botDid,
                viewerDid = viewerDid,
                isAuthorFollowed = true,
                labels = labels,
                now = now,
            ),
        )
        assertFalse(
            AutomatedFunnelLabelPolicy.shouldSinkThreadReply(
                authorDid = viewerDid,
                viewerDid = viewerDid,
                isAuthorFollowed = false,
                labels = labels,
                now = now,
            ),
        )
    }

    @Test
    fun followedAndOwnProfilesAreExemptFromProfileCallout() {
        val labels = listOf(funnelLabel())
        val labeledProfile =
            ProfileDetailed(
                did = botDid,
                handle = "expostoo.bsky.social",
                displayName = "Teo Exposto",
                description = "Track calories at t.me/your_food_calories_bot",
                avatarUrl = null,
                bannerUrl = null,
                followersCount = 32,
                followsCount = 1,
                postsCount = 3300,
                viewer = ProfileViewerState(following = null),
                labels = listOf("automated-funnel"),
                labelValues = labels,
            )
        assertTrue(
            AutomatedFunnelLabelPolicy.shouldShowProfileCallout(
                profile = labeledProfile,
                viewerDid = viewerDid,
                isOwnProfile = false,
                now = now,
            ),
        )
        assertFalse(
            AutomatedFunnelLabelPolicy.shouldShowProfileCallout(
                profile = labeledProfile.copy(viewer = ProfileViewerState(following = "at://$viewerDid/app.bsky.graph.follow/1")),
                viewerDid = viewerDid,
                isOwnProfile = false,
                now = now,
            ),
        )
        assertFalse(
            AutomatedFunnelLabelPolicy.shouldShowProfileCallout(
                profile = labeledProfile,
                viewerDid = viewerDid,
                isOwnProfile = true,
                now = now,
            ),
        )
        assertFalse(
            AutomatedFunnelLabelPolicy.shouldShowProfileCallout(
                profile = labeledProfile.copy(did = viewerDid),
                viewerDid = viewerDid,
                isOwnProfile = false,
                now = now,
            ),
        )
    }

    @Test
    fun postViewOverloadInspectsBothPostAndAuthorLabelsAndFollowOverride() {
        val authorLabel =
            ComAtprotoLabelDefsLabel(
                src = DID.parse(AutomatedFunnelLabelPolicy.INTEL_LABELER_DID),
                uri = URI.parse(botDid),
                `val` = AutomatedFunnelLabelPolicy.LABEL_VALUE,
                cts = ATProtocolDate("2026-12-13T12:00:00Z"),
                exp = ATProtocolDate("2026-12-27T12:00:00Z"),
            )
        val postLabel =
            ComAtprotoLabelDefsLabel(
                src = DID.parse(AutomatedFunnelLabelPolicy.INTEL_LABELER_DID),
                uri = URI.parse(postUri),
                `val` = AutomatedFunnelLabelPolicy.LABEL_VALUE,
                cts = ATProtocolDate("2026-12-13T12:00:00Z"),
            )

        val authorLabeledPost =
            AppBskyFeedDefsPostView(
                uri = ATProtocolURI(postUri),
                cid = CID("bafyreitestauthor1"),
                author =
                    AppBskyActorDefsProfileViewBasic(
                        did = DID.parse(botDid),
                        handle = Handle("expostoo.bsky.social"),
                        labels = listOf(authorLabel),
                        viewer = AppBskyActorDefsViewerState(following = null),
                    ),
                record = buildJsonObject { put("text", "Looks delicious!") },
                indexedAt = ATProtocolDate("2026-12-13T15:00:00Z"),
            )
        assertTrue(
            AutomatedFunnelLabelPolicy.shouldSinkThreadReply(
                post = authorLabeledPost,
                viewerDid = viewerDid,
                now = now,
            ),
        )
        assertFalse(
            AutomatedFunnelLabelPolicy.shouldSinkThreadReply(
                post = authorLabeledPost,
                viewerDid = viewerDid,
                isAuthorFollowedOverride = true,
                now = now,
            ),
        )

        val postLabeledPost =
            authorLabeledPost.copy(
                author = authorLabeledPost.author.copy(labels = emptyList()),
                labels = listOf(postLabel),
            )
        assertTrue(
            AutomatedFunnelLabelPolicy.shouldSinkThreadReply(
                post = postLabeledPost,
                viewerDid = viewerDid,
                now = now,
            ),
        )
    }

    @Test
    fun copyMatchesCrossPlatformParityContract() {
        assertEquals(
            "1 automated promo-funnel reply hidden",
            AutomatedFunnelLabelPolicy.threadDisclosureCopy(1),
        )
        assertEquals(
            "4 automated promo-funnel replies hidden",
            AutomatedFunnelLabelPolicy.threadDisclosureCopy(4),
        )
        assertEquals(
            "Heads up: this account mass-replies across unrelated threads to drive clicks to an external link.",
            AutomatedFunnelLabelPolicy.PROFILE_BIO_CALLOUT_COPY,
        )
    }
}
