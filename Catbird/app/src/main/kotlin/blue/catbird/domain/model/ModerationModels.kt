package blue.catbird.domain.model

import android.os.Parcelable
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabel
import blue.catbird.services.moderation.ViewerRelation
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable

/**
 * Domain model representing a rich ATProto label.
 * `cid` present => the label targets a record; absent => it targets the account (uri is a did).
 */
@Serializable
data class LabelValue(
    val value: String,
    val src: String,
    val uri: String,
    val cid: String? = null,
    val cts: String,
    val exp: String? = null,
    val neg: Boolean = false,
) {
    internal fun isActive(now: java.time.Instant = java.time.Instant.now()): Boolean {
        val expires = exp?.let { raw -> runCatching { java.time.Instant.parse(extraFractionDigits.replaceFirst(raw, "$1")) }.getOrNull() }
        return !neg && (expires == null || expires.isAfter(now))
    }

    fun toAtprotoLabel(): ComAtprotoLabelDefsLabel {
        return ComAtprotoLabelDefsLabel(
            src = DID.parse(src),
            uri = URI.parse(uri),
            cid = cid?.let { CID(it) },
            `val` = value,
            neg = if (neg) true else null,
            cts = ATProtocolDate(cts),
            exp = exp?.let { ATProtocolDate(it) },
        )
    }
}

private val extraFractionDigits = Regex("""(\.\d{9})\d+""")

fun ComAtprotoLabelDefsLabel.toDomainModel(): LabelValue {
    return LabelValue(
        value = `val`,
        src = src.toString(),
        uri = uri.toString(),
        cid = cid?.toString(),
        cts = cts.toString(),
        exp = exp?.toString(),
        neg = neg == true,
    )
}

/**
 * Author-level moderation and graph relationship state.
 */
@Serializable
data class AuthorModerationState(
    val muted: Boolean = false,
    val mutedByListUri: String? = null,
    val mutedByListName: String? = null,
    val blockedBy: Boolean = false,
    val blockingUri: String? = null,
    val blockingByListUri: String? = null,
    val followingUri: String? = null,
    val labels: List<LabelValue> = emptyList(),
) {
    fun toViewerRelation(): ViewerRelation {
        return ViewerRelation(
            muted = muted,
            mutedByList = mutedByListUri != null,
            blocking = blockingUri ?: blockingByListUri,
            blockedBy = blockedBy,
            following = followingUri,
        )
    }
}

/** Preserves the moderation inputs of cached posts and lightweight thread parents. */
@Serializable
data class FeedModerationMetadata(
    val labels: List<LabelValue> = emptyList(),
    val author: AuthorModerationState = AuthorModerationState(),
    val recordTags: List<String> = emptyList(),
    val altTexts: List<String> = emptyList(),
)

/**
 * Subject for moderation reports and appeals.
 */
sealed class ReportSubject : Parcelable {
    @Parcelize data class Post(
        val uri: String,
        val cid: String,
    ) : ReportSubject()

    @Parcelize data class Account(
        val did: String,
    ) : ReportSubject()

    @Parcelize data class Record(
        val uri: String,
        val cid: String,
    ) : ReportSubject()

    @Parcelize data class ConvoMessage(
        val convoId: String,
        val messageId: String,
        val senderDid: String,
    ) : ReportSubject()

    // Backward compatibility alias for legacy chat reports
    @Parcelize data class ChatMessage(
        val did: String,
        val convoId: String,
        val messageId: String,
    ) : ReportSubject()
}

data class ReportModToolMeta(
    val videoTimestampSeconds: Int,
)

data class ModerationProfile(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?,
)

data class ProfilePage(
    val profiles: List<ModerationProfile>,
    val cursor: String?,
)
