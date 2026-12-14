package blue.catbird.services.notifications

import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.domain.model.LabelValue
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.toDomainModel
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale

/**
 * Pure policy helper evaluating the `automated-funnel` ATProto label emitted by
 * `did:web:intel.catbird.blue` (or any user-subscribed labeler).
 *
 * Parity with Apple `AutomatedFunnelLabelPolicy`:
 * - Matches `val == "automated-funnel"` (case-insensitive, trimmed).
 * - Trusts Catbird labelers (`did:web:intel.catbird.blue`, `did:web:labeler.catbird.blue`,
 *   `did:web:catbird.blue`), Bluesky moderation, and user-subscribed labelers in [ModerationPrefs.labelers].
 * - Honors `neg == true` negation per `(src, uri, val)` tuple and `exp` expiry against [now].
 * - Honors explicit `LabelPreference.IGNORE` overrides in [ModerationPrefs].
 * - Exempts authors the viewer explicitly follows and the viewer's own account.
 */
object AutomatedFunnelLabelPolicy {
    const val LABEL_VALUE = "automated-funnel"
    const val INTEL_LABELER_DID = "did:web:intel.catbird.blue"

    const val PROFILE_BIO_CALLOUT_COPY =
        "Heads up: this account mass-replies across unrelated threads to drive clicks to an external link."

    fun threadDisclosureCopy(hiddenCount: Int): String =
        if (hiddenCount == 1) {
            "1 automated promo-funnel reply hidden"
        } else {
            "$hiddenCount automated promo-funnel replies hidden"
        }

    fun threadDisclosureExpandedCopy(hiddenCount: Int): String =
        if (hiddenCount == 1) {
            "Hide 1 automated promo-funnel reply"
        } else {
            "Hide $hiddenCount automated promo-funnel replies"
        }

    fun isAutomatedFunnelLabelValue(rawValue: String?): Boolean = rawValue?.trim()?.lowercase(Locale.ROOT) == LABEL_VALUE

    fun isTrustedLabeler(
        srcDid: String?,
        moderationPrefs: ModerationPrefs? = null,
    ): Boolean {
        val normalized = NotificationSpamShield.canonicalDid(srcDid) ?: return false
        return NotificationSpamShield.isCatbirdSpamLabeler(normalized) ||
            normalized == NotificationSpamShield.BLUESKY_MODERATION_DID ||
            moderationPrefs?.labelers?.any { NotificationSpamShield.canonicalDid(it) == normalized } == true
    }

    fun hasActiveAutomatedFunnelLabel(
        labels: List<LabelValue>,
        moderationPrefs: ModerationPrefs? = null,
        now: Instant = Instant.now(),
    ): Boolean {
        if (labels.isEmpty()) return false
        val negatedKeys =
            labels
                .asSequence()
                .filter { it.neg && isAutomatedFunnelLabelValue(it.value) }
                .mapNotNull { label ->
                    val srcDid = NotificationSpamShield.canonicalDid(label.src) ?: return@mapNotNull null
                    FunnelLabelKey(src = srcDid, uri = canonicalLabelTarget(label.uri))
                }.toSet()

        return labels.any { label ->
            isTrustedActiveLabel(
                label = label,
                negatedKeys = negatedKeys,
                moderationPrefs = moderationPrefs,
                now = now,
            )
        }
    }

    fun shouldSinkThreadReply(
        authorDid: String?,
        viewerDid: String?,
        isAuthorFollowed: Boolean,
        labels: List<LabelValue>,
        moderationPrefs: ModerationPrefs? = null,
        now: Instant = Instant.now(),
    ): Boolean =
        !isAuthorFollowed &&
            !isViewerSelf(authorDid, viewerDid) &&
            hasActiveAutomatedFunnelLabel(
                labels = labels,
                moderationPrefs = moderationPrefs,
                now = now,
            )

    fun shouldSinkThreadReply(
        post: AppBskyFeedDefsPostView?,
        viewerDid: String?,
        isAuthorFollowedOverride: Boolean? = null,
        moderationPrefs: ModerationPrefs? = null,
        now: Instant = Instant.now(),
    ): Boolean {
        if (post == null) return false
        val isFollowed = isAuthorFollowedOverride ?: (post.author.viewer?.following != null)
        val combinedLabels =
            buildList {
                post.labels?.forEach { add(it.toDomainModel()) }
                post.author.labels?.forEach { add(it.toDomainModel()) }
            }
        return shouldSinkThreadReply(
            authorDid = post.author.did.toString(),
            viewerDid = viewerDid,
            isAuthorFollowed = isFollowed,
            labels = combinedLabels,
            moderationPrefs = moderationPrefs,
            now = now,
        )
    }

    fun shouldShowProfileCallout(
        profileDid: String?,
        viewerDid: String?,
        isOwnProfile: Boolean,
        isFollowedByViewer: Boolean,
        labels: List<LabelValue>,
        moderationPrefs: ModerationPrefs? = null,
        now: Instant = Instant.now(),
    ): Boolean =
        !isOwnProfile &&
            !isFollowedByViewer &&
            !isViewerSelf(profileDid, viewerDid) &&
            hasActiveAutomatedFunnelLabel(
                labels = labels,
                moderationPrefs = moderationPrefs,
                now = now,
            )

    fun shouldShowProfileCallout(
        profile: ProfileDetailed?,
        viewerDid: String?,
        isOwnProfile: Boolean = false,
        moderationPrefs: ModerationPrefs? = null,
        now: Instant = Instant.now(),
    ): Boolean {
        if (profile == null) return false
        return shouldShowProfileCallout(
            profileDid = profile.did,
            viewerDid = viewerDid,
            isOwnProfile = isOwnProfile,
            isFollowedByViewer = profile.isFollowing,
            labels = profile.labelValues,
            moderationPrefs = moderationPrefs,
            now = now,
        )
    }
}

private data class FunnelLabelKey(
    val src: String,
    val uri: String,
)

private val funnelExtraFractionDigits = Regex("""(\.\d{9})\d+""")

private fun isTrustedActiveLabel(
    label: LabelValue,
    negatedKeys: Set<FunnelLabelKey>,
    moderationPrefs: ModerationPrefs?,
    now: Instant,
): Boolean {
    val srcDid = NotificationSpamShield.canonicalDid(label.src)
    return srcDid != null &&
        !label.neg &&
        AutomatedFunnelLabelPolicy.isAutomatedFunnelLabelValue(label.value) &&
        isNotExpired(label.exp, now) &&
        AutomatedFunnelLabelPolicy.isTrustedLabeler(srcDid, moderationPrefs) &&
        FunnelLabelKey(src = srcDid, uri = canonicalLabelTarget(label.uri)) !in negatedKeys &&
        !isIgnoredByUser(srcDid, moderationPrefs)
}

private fun isIgnoredByUser(
    srcDid: String,
    moderationPrefs: ModerationPrefs?,
): Boolean {
    val scopedPref =
        moderationPrefs
            ?.labelersPrefs
            ?.entries
            ?.firstOrNull { NotificationSpamShield.canonicalDid(it.key) == srcDid }
            ?.value
            ?.get(AutomatedFunnelLabelPolicy.LABEL_VALUE)
    val effectivePref = scopedPref ?: moderationPrefs?.labels?.get(AutomatedFunnelLabelPolicy.LABEL_VALUE)
    return effectivePref == LabelPreference.IGNORE
}

private fun isNotExpired(
    rawExp: String?,
    now: Instant,
): Boolean {
    val trimmed = rawExp?.trim()
    return if (trimmed.isNullOrEmpty()) {
        true
    } else {
        val normalized = funnelExtraFractionDigits.replaceFirst(trimmed, "$1")
        val expiresAt =
            runCatching { Instant.parse(normalized) }.getOrElse {
                runCatching { OffsetDateTime.parse(normalized).toInstant() }.getOrNull()
            }
        expiresAt != null && expiresAt.isAfter(now)
    }
}

private fun canonicalLabelTarget(rawUri: String?): String {
    val trimmed = rawUri?.trim().orEmpty()
    return when {
        trimmed.startsWith("at://", ignoreCase = true) -> NotificationSpamShield.canonicalAtUri(trimmed) ?: trimmed
        trimmed.startsWith("did:", ignoreCase = true) -> NotificationSpamShield.canonicalDid(trimmed) ?: trimmed
        else -> trimmed
    }
}

private fun isViewerSelf(
    actorDid: String?,
    viewerDid: String?,
): Boolean {
    val normActor = NotificationSpamShield.canonicalDid(actorDid)
    val normViewer = NotificationSpamShield.canonicalDid(viewerDid)
    return normActor != null && normActor == normViewer
}
