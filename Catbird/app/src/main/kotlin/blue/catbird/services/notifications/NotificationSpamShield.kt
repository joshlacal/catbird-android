package blue.catbird.services.notifications

import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.LabelValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.time.Instant
import java.util.Locale

sealed interface NotificationSpamSignal {
    val reasonCode: String

    data class SpamLabel(
        val value: String,
    ) : NotificationSpamSignal {
        override val reasonCode: String = "spam_label"
    }

    data object SelfUriReplyCloak : NotificationSpamSignal {
        override val reasonCode: String = "self_uri_reply_cloak"
    }

    data object OwnRepoColdMentionCloak : NotificationSpamSignal {
        override val reasonCode: String = "own_repo_cold_mention_cloak"
    }
}

data class NotificationSpamVerdict(
    val signal: NotificationSpamSignal?,
) {
    val isSuppressed: Boolean get() = signal != null
    val reasonCode: String? get() = signal?.reasonCode

    companion object {
        val ALLOW = NotificationSpamVerdict(null)
    }
}

/**
 * Local zero-latency anti-spam label & structural reply-cloak shield for Android notifications
 * and FCM social pushes. Mirrors iOS/macOS `NotificationSpamShield` in `CatbirdShared`.
 */
object NotificationSpamShield {
    const val BLUESKY_MODERATION_DID = "did:plc:ar7c4by46qjdydhdevvrndac"

    val SPAM_LABEL_VALUES: Set<String> =
        setOf(
            "spam",
            "cloaked-reply",
            "mention-spam",
            "solicitation-funnel",
            "compromised-account",
            "catbird-spam",
        )

    val CATBIRD_SPAM_LABELER_DIDS: Set<String> =
        setOf(
            "did:web:labeler.catbird.blue",
            "did:web:intel.catbird.blue",
            "did:web:catbird.blue",
        )

    fun isSpamLabelValue(rawValue: String): Boolean = rawValue.trim().lowercase(Locale.ROOT) in SPAM_LABEL_VALUES

    fun isCatbirdSpamLabeler(did: String): Boolean {
        val normalized = canonicalDid(did)
        return normalized != null && normalized in CATBIRD_SPAM_LABELER_DIDS
    }

    fun canonicalDid(raw: String?): String? =
        raw
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.substringBefore('#')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.lowercase(Locale.ROOT)

    fun canonicalAtUri(raw: String?): String? {
        val remainder = extractAtUriRemainder(raw) ?: return null
        val slashIndex = remainder.indexOf('/')
        return if (slashIndex >= 0) {
            val authority = remainder.substring(0, slashIndex).lowercase(Locale.ROOT)
            if (authority.isEmpty()) null else "at://$authority${remainder.substring(slashIndex)}"
        } else {
            "at://${remainder.lowercase(Locale.ROOT)}"
        }
    }

    fun atUriAuthority(raw: String?): String? =
        extractAtUriRemainder(raw)
            ?.substringBefore('/')
            ?.takeIf { it.isNotEmpty() }
            ?.lowercase(Locale.ROOT)

    /**
     * Evaluates local zero-latency structural cloak signals:
     * - V1 (`SelfUriReplyCloak`): `reply.parent.uri == postUri` or `reply.root.uri == postUri`
     *   (fires even if followed).
     * - V2 (`OwnRepoColdMentionCloak`): `reason == "mention"`, author is NOT followed, reply parent
     *   (or thread root fallback on push payloads) belongs to `authorDid`, and recipient is neither
     *   the author nor the thread root author. Legitimate OP self-threads (`subscribed-post`,
     *   followed authors) and direct replies (`reply`) are preserved.
     */
    fun evaluateStructuralCloak(
        reason: String,
        postUri: String?,
        authorDid: String?,
        replyParentUri: String?,
        replyRootUri: String?,
        recipientDid: String?,
        isAuthorFollowed: Boolean,
    ): NotificationSpamSignal? {
        val normPostUri = canonicalAtUri(postUri)
        val isSelfCloak =
            normPostUri != null &&
                (canonicalAtUri(replyParentUri) == normPostUri || canonicalAtUri(replyRootUri) == normPostUri)
        return when {
            isSelfCloak -> NotificationSpamSignal.SelfUriReplyCloak
            isOwnRepoColdMention(
                reason = reason,
                postUri = postUri,
                authorDid = authorDid,
                replyParentUri = replyParentUri,
                replyRootUri = replyRootUri,
                recipientDid = recipientDid,
                isAuthorFollowed = isAuthorFollowed,
            ) -> NotificationSpamSignal.OwnRepoColdMentionCloak
            else -> null
        }
    }

    fun evaluateNotification(
        notification: AppNotification,
        subjectPost: FeedPost? = null,
        viewerDid: String? = null,
        moderationPrefs: ModerationPrefs? = null,
        now: Instant = Instant.now(),
    ): NotificationSpamVerdict {
        val labelSets =
            listOf(
                notification.labels,
                notification.author.labels,
                subjectPost?.labels.orEmpty(),
                subjectPost?.authorModeration?.labels.orEmpty(),
            )
        val activeSpam =
            labelSets.firstNotNullOfOrNull { labels ->
                firstTrustedActiveSpamLabel(labels, moderationPrefs, now)
            }
        if (activeSpam != null) {
            return NotificationSpamVerdict(NotificationSpamSignal.SpamLabel(activeSpam))
        }

        val (replyParentUri, replyRootUri) = extractReplyUris(notification.record)
        val signal =
            evaluateStructuralCloak(
                reason = notification.reason.apiValue,
                postUri = notification.uri,
                authorDid = notification.author.did,
                replyParentUri = replyParentUri ?: subjectPost?.reply?.parentUri,
                replyRootUri = replyRootUri ?: subjectPost?.reply?.rootUri,
                recipientDid = viewerDid,
                isAuthorFollowed = notification.author.isFollowedByViewer,
            )
        return NotificationSpamVerdict(signal)
    }

    fun evaluatePushData(
        data: Map<String, String>,
        recipientDid: String? = null,
    ): NotificationSpamVerdict =
        SpamPushEvaluator.precheckPushSpamVerdict(data) ?: SpamPushEvaluator.evaluatePushStructuralCloak(data, recipientDid)
}

private val EXEMPT_PUSH_TYPES: Set<String> =
    setOf(
        "chat",
        "chat_message",
        "mls_message",
        "mls_message_request",
        "mls_device_added",
        "deviceadded",
        "circle_activity",
    )

private val PUSH_LABEL_KEYS: List<String> =
    listOf(
        "labels",
        "spamLabels",
        "spam_labels",
        "catbirdLabels",
        "catbird_labels",
        "spamLabel",
        "spam_label",
        "label",
    )

private val PUSH_FOLLOWED_KEYS: List<String> =
    listOf("actorFollowed", "actor_followed", "isFollowed", "is_followed")

private val looseJson = Json { ignoreUnknownKeys = true }

private fun extractAtUriRemainder(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    val validPrefix = trimmed.length > 5 && trimmed.startsWith("at://", ignoreCase = true)
    return if (validPrefix) trimmed.substring(5).takeIf { it.isNotEmpty() } else null
}

private fun isOwnRepoColdMention(
    reason: String,
    postUri: String?,
    authorDid: String?,
    replyParentUri: String?,
    replyRootUri: String?,
    recipientDid: String?,
    isAuthorFollowed: Boolean,
): Boolean {
    val isColdMention = !isAuthorFollowed && reason.trim().lowercase(Locale.ROOT) == "mention"
    val normAuthor =
        if (isColdMention) {
            NotificationSpamShield.canonicalDid(authorDid) ?: NotificationSpamShield.atUriAuthority(postUri)
        } else {
            null
        }
    if (normAuthor == null || isViewerParticipant(normAuthor, recipientDid, replyParentUri, replyRootUri)) {
        return false
    }
    val targetAuthority =
        NotificationSpamShield.atUriAuthority(replyParentUri)
            ?: NotificationSpamShield.atUriAuthority(replyRootUri)
    return targetAuthority == normAuthor
}

private fun isViewerParticipant(
    normAuthor: String,
    recipientDid: String?,
    replyParentUri: String?,
    replyRootUri: String?,
): Boolean {
    val normRecipient = NotificationSpamShield.canonicalDid(recipientDid) ?: return false
    return normAuthor == normRecipient ||
        NotificationSpamShield.atUriAuthority(replyRootUri) == normRecipient ||
        NotificationSpamShield.atUriAuthority(replyParentUri) == normRecipient
}

private object SpamPushEvaluator {
    fun precheckPushSpamVerdict(data: Map<String, String>): NotificationSpamVerdict? {
        val rawType = (data["type"] ?: data["kind"])?.trim()?.lowercase(Locale.ROOT)
        val activeSpamLabel = if (rawType !in EXEMPT_PUSH_TYPES) firstPushSpamLabel(data) else null
        val reason = data.firstPushValue("reason", "notification_type", "type")?.trim().orEmpty()
        return when {
            data["suppressedForSpamCloak"]?.equals("true", ignoreCase = true) == true ->
                NotificationSpamVerdict(NotificationSpamSignal.SpamLabel("spam"))
            rawType != null && rawType in EXEMPT_PUSH_TYPES -> NotificationSpamVerdict.ALLOW
            activeSpamLabel != null -> NotificationSpamVerdict(NotificationSpamSignal.SpamLabel(activeSpamLabel))
            reason.isEmpty() || reason.lowercase(Locale.ROOT) in EXEMPT_PUSH_TYPES -> NotificationSpamVerdict.ALLOW
            else -> null
        }
    }

    fun evaluatePushStructuralCloak(
        data: Map<String, String>,
        recipientDid: String?,
    ): NotificationSpamVerdict {
        val reason = data.firstPushValue("reason", "notification_type", "type")?.trim().orEmpty()
        val actorDid = data.firstPushValue("actorDid", "actor_did", "senderDid", "sender_did")
        val eventPath = data.firstPushValue("eventPath", "event_path")
        val derivedEventUri =
            if (!actorDid.isNullOrBlank() && !eventPath.isNullOrBlank()) "at://$actorDid/$eventPath" else null
        val postUri =
            data.firstPushValue("postUri", "post_uri", "uri", "notifUri")
                ?: derivedEventUri
                ?: data.firstPushValue("subjectUri", "subject_uri", "subject")
        val (recordParent, recordRoot) = extractReplyUrisFromJsonString(data["record"])
        val replyParentUri =
            data.firstPushValue("replyParentUri", "reply_parent_uri", "parentUri", "parent_uri") ?: recordParent
        val replyRootUri =
            data.firstPushValue(
                "replyRootUri",
                "reply_root_uri",
                "threadRootUri",
                "thread_root_uri",
                "rootUri",
                "root_uri",
            ) ?: recordRoot
        val resolvedRecipient = recipientDid ?: data.firstPushValue("recipientDid", "recipient_did", "did")
        val isFollowed =
            PUSH_FOLLOWED_KEYS.any { key ->
                val v = data[key]?.trim()?.lowercase(Locale.ROOT)
                v == "true" || v == "1"
            }
        val signal =
            NotificationSpamShield.evaluateStructuralCloak(
                reason = reason,
                postUri = postUri,
                authorDid = actorDid,
                replyParentUri = replyParentUri,
                replyRootUri = replyRootUri,
                recipientDid = resolvedRecipient,
                isAuthorFollowed = isFollowed,
            )
        return NotificationSpamVerdict(signal)
    }

    private fun Map<String, String>.firstPushValue(vararg keys: String): String? = keys.firstNotNullOfOrNull { this[it] }

    private fun firstPushSpamLabel(data: Map<String, String>): String? =
        PUSH_LABEL_KEYS.firstNotNullOfOrNull { key ->
            parsePushSpamLabelValue(data[key]?.trim().orEmpty())
        }

    private fun parsePushSpamLabelValue(raw: String): String? {
        if (raw.isEmpty()) return null
        val parsedArray =
            if (raw.startsWith("[")) {
                runCatching { looseJson.parseToJsonElement(raw) }.getOrNull() as? JsonArray
            } else {
                null
            }
        return if (parsedArray != null) {
            firstSpamLabelInJsonArray(parsedArray)
        } else {
            raw
                .split(',')
                .asSequence()
                .map { it.trim().lowercase(Locale.ROOT) }
                .firstOrNull { it in NotificationSpamShield.SPAM_LABEL_VALUES }
        }
    }

    private fun firstSpamLabelInJsonArray(arr: JsonArray): String? {
        val negated = HashSet<String>()
        val positives = mutableListOf<String>()
        for (el in arr) {
            collectJsonSpamToken(el, positives, negated)
        }
        return positives.firstOrNull { it !in negated && it in NotificationSpamShield.SPAM_LABEL_VALUES }
    }

    private fun collectJsonSpamToken(
        element: kotlinx.serialization.json.JsonElement,
        positives: MutableList<String>,
        negated: MutableSet<String>,
    ) {
        when (element) {
            is JsonPrimitive ->
                element.contentOrNull
                    ?.trim()
                    ?.lowercase(Locale.ROOT)
                    ?.let(positives::add)
            is JsonObject -> {
                val valStr = (element["val"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase(Locale.ROOT)
                if (valStr != null) {
                    val isNeg = (element["neg"] as? JsonPrimitive)?.booleanOrNull == true
                    if (isNeg) negated.add(valStr) else positives.add(valStr)
                }
            }
            else -> Unit
        }
    }
}

private data class SpamLabelKey(
    val src: String,
    val uri: String,
    val value: String,
)

private fun firstTrustedActiveSpamLabel(
    labels: List<LabelValue>,
    moderationPrefs: ModerationPrefs?,
    now: Instant,
): String? {
    if (labels.isEmpty()) return null
    val negated =
        labels
            .asSequence()
            .filter { it.neg }
            .map { SpamLabelKey(it.src.lowercase(Locale.ROOT), it.uri, it.value.lowercase(Locale.ROOT)) }
            .toSet()
    val subscribedLabelers =
        buildSet {
            add(NotificationSpamShield.BLUESKY_MODERATION_DID)
            moderationPrefs?.labelers?.forEach { add(it.lowercase(Locale.ROOT)) }
        }
    return labels.firstNotNullOfOrNull { label ->
        trustedSpamLabelValueOrNull(label, negated, subscribedLabelers, moderationPrefs, now)
    }
}

private fun trustedSpamLabelValueOrNull(
    label: LabelValue,
    negated: Set<SpamLabelKey>,
    subscribedLabelers: Set<String>,
    moderationPrefs: ModerationPrefs?,
    now: Instant,
): String? {
    val value = label.value.trim().lowercase(Locale.ROOT)
    val srcLower = label.src.trim().lowercase(Locale.ROOT)
    val isCandidate =
        label.isActive(now) &&
            value in NotificationSpamShield.SPAM_LABEL_VALUES &&
            SpamLabelKey(srcLower, label.uri, value) !in negated &&
            (srcLower in subscribedLabelers || NotificationSpamShield.isCatbirdSpamLabeler(srcLower))
    if (!isCandidate) return null
    val scopedPref =
        moderationPrefs
            ?.labelersPrefs
            ?.entries
            ?.firstOrNull { it.key.equals(srcLower, ignoreCase = true) }
            ?.value
            ?.get(value)
    val effectivePref = scopedPref ?: moderationPrefs?.labels?.get(value)
    return if (effectivePref == LabelPreference.IGNORE) null else value
}

private fun extractReplyUris(record: Any?): Pair<String?, String?> {
    val reply = (record as? JsonObject)?.get("reply") as? JsonObject
    val parent = ((reply?.get("parent") as? JsonObject)?.get("uri") as? JsonPrimitive)?.contentOrNull
    val root = ((reply?.get("root") as? JsonObject)?.get("uri") as? JsonPrimitive)?.contentOrNull
    return parent to root
}

private fun extractReplyUrisFromJsonString(raw: String?): Pair<String?, String?> {
    val parsed =
        raw
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { looseJson.parseToJsonElement(it) }.getOrNull() as? JsonObject }
    return extractReplyUris(parsed)
}
