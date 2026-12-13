package blue.catbird.services.notifications

import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.LabelValue
import blue.catbird.domain.model.NotificationReason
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

    private val looseJson = Json { ignoreUnknownKeys = true }

    fun isSpamLabelValue(rawValue: String): Boolean =
        rawValue.trim().lowercase(Locale.ROOT) in SPAM_LABEL_VALUES

    fun isCatbirdSpamLabeler(did: String): Boolean {
        val normalized = canonicalDid(did) ?: return false
        return normalized in CATBIRD_SPAM_LABELER_DIDS
    }

    fun canonicalDid(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        val root = trimmed.substringBefore('#').trim()
        return root.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
    }

    fun canonicalAtUri(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.length <= 5 || !trimmed.startsWith("at://", ignoreCase = true)) return null
        val remainder = trimmed.substring(5)
        if (remainder.isEmpty()) return null
        val slashIndex = remainder.indexOf('/')
        return if (slashIndex >= 0) {
            val authority = remainder.substring(0, slashIndex).lowercase(Locale.ROOT)
            if (authority.isEmpty()) null else "at://$authority${remainder.substring(slashIndex)}"
        } else {
            "at://${remainder.lowercase(Locale.ROOT)}"
        }
    }

    fun atUriAuthority(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.length <= 5 || !trimmed.startsWith("at://", ignoreCase = true)) return null
        val remainder = trimmed.substring(5)
        val authority = remainder.substringBefore('/')
        return authority.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
    }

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
        val normalizedReason = reason.trim().lowercase(Locale.ROOT)
        val normPostUri = canonicalAtUri(postUri)
        val normParentUri = canonicalAtUri(replyParentUri)
        val normRootUri = canonicalAtUri(replyRootUri)

        if (normPostUri != null && (normParentUri == normPostUri || normRootUri == normPostUri)) {
            return NotificationSpamSignal.SelfUriReplyCloak
        }

        if (normalizedReason != "mention") return null
        if (isAuthorFollowed) return null

        val normAuthor = canonicalDid(authorDid) ?: atUriAuthority(postUri) ?: return null
        val normRecipient = canonicalDid(recipientDid)
        if (normRecipient != null) {
            if (normAuthor == normRecipient) return null
            if (atUriAuthority(replyRootUri) == normRecipient) return null
            if (atUriAuthority(replyParentUri) == normRecipient) return null
        }

        val parentAuthority = atUriAuthority(replyParentUri)
        if (parentAuthority != null) {
            return if (parentAuthority == normAuthor) NotificationSpamSignal.OwnRepoColdMentionCloak else null
        }

        val rootAuthority = atUriAuthority(replyRootUri)
        if (rootAuthority != null && rootAuthority == normAuthor) {
            return NotificationSpamSignal.OwnRepoColdMentionCloak
        }

        return null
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
        for (labels in labelSets) {
            val activeSpam = firstTrustedActiveSpamLabel(labels, moderationPrefs, now)
            if (activeSpam != null) {
                return NotificationSpamVerdict(NotificationSpamSignal.SpamLabel(activeSpam))
            }
        }

        val (replyParentUri, replyRootUri) = extractReplyUris(notification.record)
        val effectiveParent = replyParentUri ?: subjectPost?.reply?.parentUri
        val effectiveRoot = replyRootUri ?: subjectPost?.reply?.rootUri

        val signal =
            evaluateStructuralCloak(
                reason = notification.reason.apiValue,
                postUri = notification.uri,
                authorDid = notification.author.did,
                replyParentUri = effectiveParent,
                replyRootUri = effectiveRoot,
                recipientDid = viewerDid,
                isAuthorFollowed = notification.author.isFollowedByViewer,
            )
        return NotificationSpamVerdict(signal)
    }

    fun evaluatePushData(
        data: Map<String, String>,
        recipientDid: String? = null,
    ): NotificationSpamVerdict {
        if (data["suppressedForSpamCloak"]?.equals("true", ignoreCase = true) == true) {
            return NotificationSpamVerdict(NotificationSpamSignal.SpamLabel("spam"))
        }

        val rawType = (data["type"] ?: data["kind"])?.trim()?.lowercase(Locale.ROOT)
        if (rawType != null && rawType in EXEMPT_PUSH_TYPES) {
            return NotificationSpamVerdict.ALLOW
        }

        val activeSpamLabel = firstPushSpamLabel(data)
        if (activeSpamLabel != null) {
            return NotificationSpamVerdict(NotificationSpamSignal.SpamLabel(activeSpamLabel))
        }

        val reason = (data["reason"] ?: data["notification_type"] ?: data["type"])?.trim().orEmpty()
        if (reason.isEmpty() || reason.lowercase(Locale.ROOT) in EXEMPT_PUSH_TYPES) {
            return NotificationSpamVerdict.ALLOW
        }

        val actorDid = data["actorDid"] ?: data["actor_did"] ?: data["senderDid"] ?: data["sender_did"]
        val eventPath = data["eventPath"] ?: data["event_path"]
        val derivedEventUri =
            if (!actorDid.isNullOrBlank() && !eventPath.isNullOrBlank()) {
                "at://$actorDid/$eventPath"
            } else {
                null
            }
        val postUri =
            data["postUri"]
                ?: data["post_uri"]
                ?: data["uri"]
                ?: data["notifUri"]
                ?: derivedEventUri
                ?: data["subjectUri"]
                ?: data["subject_uri"]
                ?: data["subject"]

        val (recordParent, recordRoot) = extractReplyUrisFromJsonString(data["record"])
        val replyParentUri =
            data["replyParentUri"]
                ?: data["reply_parent_uri"]
                ?: data["parentUri"]
                ?: data["parent_uri"]
                ?: recordParent
        val replyRootUri =
            data["replyRootUri"]
                ?: data["reply_root_uri"]
                ?: data["threadRootUri"]
                ?: data["thread_root_uri"]
                ?: data["rootUri"]
                ?: data["root_uri"]
                ?: recordRoot

        val resolvedRecipient = recipientDid ?: data["recipientDid"] ?: data["recipient_did"] ?: data["did"]
        val isFollowed =
            listOf("actorFollowed", "actor_followed", "isFollowed", "is_followed").any { key ->
                val v = data[key]?.trim()?.lowercase(Locale.ROOT)
                v == "true" || v == "1"
            }

        val signal =
            evaluateStructuralCloak(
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

    private fun firstTrustedActiveSpamLabel(
        labels: List<LabelValue>,
        moderationPrefs: ModerationPrefs?,
        now: Instant,
    ): String? {
        if (labels.isEmpty()) return null

        data class Key(
            val src: String,
            val uri: String,
            val value: String,
        )

        val negated = HashSet<Key>()
        for (label in labels) {
            if (label.neg) {
                negated.add(Key(label.src.lowercase(Locale.ROOT), label.uri, label.value.lowercase(Locale.ROOT)))
            }
        }

        val subscribedLabelers =
            buildSet {
                add(BLUESKY_MODERATION_DID)
                moderationPrefs?.labelers?.forEach { add(it.lowercase(Locale.ROOT)) }
            }

        for (label in labels) {
            if (!label.isActive(now)) continue
            val value = label.value.trim().lowercase(Locale.ROOT)
            if (value !in SPAM_LABEL_VALUES) continue

            val srcLower = label.src.trim().lowercase(Locale.ROOT)
            if (Key(srcLower, label.uri, value) in negated) continue

            val isTrusted = srcLower in subscribedLabelers || isCatbirdSpamLabeler(srcLower)
            if (!isTrusted) continue

            val scopedPref = moderationPrefs?.labelersPrefs?.entries
                ?.firstOrNull { it.key.equals(srcLower, ignoreCase = true) }
                ?.value
                ?.get(value)
            val globalPref = moderationPrefs?.labels?.get(value)
            if ((scopedPref ?: globalPref) == LabelPreference.IGNORE) continue

            return value
        }
        return null
    }

    private fun extractReplyUris(record: Any?): Pair<String?, String?> {
        val obj = record as? JsonObject ?: return null to null
        val reply = obj["reply"] as? JsonObject ?: return null to null
        val parent = ((reply["parent"] as? JsonObject)?.get("uri") as? JsonPrimitive)?.contentOrNull
        val root = ((reply["root"] as? JsonObject)?.get("uri") as? JsonPrimitive)?.contentOrNull
        return parent to root
    }

    private fun extractReplyUrisFromJsonString(raw: String?): Pair<String?, String?> {
        if (raw.isNullOrBlank()) return null to null
        val parsed = runCatching { looseJson.parseToJsonElement(raw) }.getOrNull() as? JsonObject ?: return null to null
        return extractReplyUris(parsed)
    }

    private fun firstPushSpamLabel(data: Map<String, String>): String? {
        val keys = listOf("labels", "spamLabels", "spam_labels", "catbirdLabels", "catbird_labels", "spamLabel", "spam_label", "label")
        for (key in keys) {
            val raw = data[key]?.trim() ?: continue
            if (raw.isEmpty()) continue
            if (raw.startsWith("[")) {
                val arr = runCatching { looseJson.parseToJsonElement(raw) }.getOrNull() as? JsonArray
                if (arr != null) {
                    val negated = HashSet<String>()
                    val positives = mutableListOf<String>()
                    for (el in arr) {
                        when (el) {
                            is JsonPrimitive -> el.contentOrNull?.trim()?.lowercase(Locale.ROOT)?.let { positives.add(it) }
                            is JsonObject -> {
                                val valStr = (el["val"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase(Locale.ROOT) ?: continue
                                val isNeg = (el["neg"] as? JsonPrimitive)?.booleanOrNull == true
                                if (isNeg) negated.add(valStr) else positives.add(valStr)
                            }
                            else -> Unit
                        }
                    }
                    positives.firstOrNull { it !in negated && it in SPAM_LABEL_VALUES }?.let { return it }
                    continue
                }
            }
            for (part in raw.split(',')) {
                val token = part.trim().lowercase(Locale.ROOT)
                if (token in SPAM_LABEL_VALUES) return token
            }
        }
        return null
    }
}
