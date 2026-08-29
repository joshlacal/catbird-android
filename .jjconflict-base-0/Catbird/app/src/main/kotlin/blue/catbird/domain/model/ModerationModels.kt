package blue.catbird.domain.model

import android.os.Parcelable
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabel
import blue.catbird.services.moderation.ViewerRelation
import kotlinx.parcelize.Parcelize

/**
 * Domain model representing a rich ATProto label.
 * `cid` present => the label targets a record; absent => it targets the account (uri is a did).
 */
data class LabelValue(
    val value: String,
    val src: String,
    val uri: String,
    val cid: String? = null,
    val cts: String,
    val exp: String? = null,
    val neg: Boolean = false,
) {
    fun toAtprotoLabel(): ComAtprotoLabelDefsLabel {
        return ComAtprotoLabelDefsLabel(
            src = DID.parse(src),
            uri = URI.parse(uri),
            cid = cid?.let { CID(it) },
            `val` = value,
            neg = if (neg) true else null,
            cts = ATProtocolDate(cts),
            exp = exp?.let { ATProtocolDate(it) }
        )
    }
}

fun ComAtprotoLabelDefsLabel.toDomainModel(): LabelValue {
    return LabelValue(
        value = `val`,
        src = src.toString(),
        uri = uri.toString(),
        cid = cid?.toString(),
        cts = cts.toString(),
        exp = exp?.toString(),
        neg = neg == true
    )
}

/**
 * Author-level moderation and graph relationship state.
 */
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
            following = followingUri
        )
    }
}

/**
 * Subject for moderation reports and appeals.
 */
sealed class ReportSubject : Parcelable {
    @Parcelize data class Post(val uri: String, val cid: String) : ReportSubject()
    @Parcelize data class Account(val did: String) : ReportSubject()
    @Parcelize data class Record(val uri: String, val cid: String) : ReportSubject()
    @Parcelize data class ConvoMessage(val convoId: String, val messageId: String, val senderDid: String) : ReportSubject()

    // Backward compatibility alias for legacy chat reports
    @Parcelize data class ChatMessage(val did: String, val convoId: String, val messageId: String) : ReportSubject()
}

data class ReportModToolMeta(val videoTimestampSeconds: Int)

data class ModerationProfile(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?
)

data class ProfilePage(
    val profiles: List<ModerationProfile>,
    val cursor: String?
)

@Deprecated("Use LabelValue instead", level = DeprecationLevel.WARNING)
data class Label(
    val value: String,
    val src: String,
    val uri: String,
    val cts: String,
    val neg: Boolean? = null
)

@Deprecated("Replaced by INFRA-1 BskyPreferences", level = DeprecationLevel.WARNING)
data class LabelPreference(
    val labelValue: String,
    val visibility: LabelVisibility
)

@Deprecated("Replaced by INFRA-1 BskyPreferences", level = DeprecationLevel.WARNING)
enum class LabelVisibility {
    SHOW, WARN, HIDE
}

@Deprecated("Replaced by INFRA-1 BskyPreferences", level = DeprecationLevel.WARNING)
data class LabelPreferences(
    val preferences: Map<String, LabelVisibility>
) {
    fun visibilityFor(labelValue: String): LabelVisibility =
        preferences[labelValue] ?: defaults[labelValue] ?: LabelVisibility.WARN

    companion object {
        val defaults: Map<String, LabelVisibility> = mapOf(
            "porn" to LabelVisibility.HIDE,
            "sexual" to LabelVisibility.WARN,
            "nudity" to LabelVisibility.WARN,
            "nsfl" to LabelVisibility.HIDE,
            "gore" to LabelVisibility.HIDE,
            "graphic-media" to LabelVisibility.WARN,
            "!hide" to LabelVisibility.HIDE,
            "!warn" to LabelVisibility.WARN,
            "!no-promote" to LabelVisibility.SHOW,
            "!no-unauthenticated" to LabelVisibility.SHOW,
            "dmca-violation" to LabelVisibility.HIDE,
            "doxxing" to LabelVisibility.HIDE,
            "spoiler" to LabelVisibility.WARN
        )

        val DEFAULT = LabelPreferences(defaults)
    }
}

@Deprecated("Replaced by ModerationUi", level = DeprecationLevel.WARNING)
sealed class ContentVisibility {
    data object Show : ContentVisibility()
    data class Warn(val message: String) : ContentVisibility()
    data object Hide : ContentVisibility()
}

@Deprecated("Replaced by Ozone report reasons", level = DeprecationLevel.WARNING)
data class ReportReason(
    val type: ReportType,
    val description: String? = null
)

@Deprecated("Replaced by ComAtprotoModerationDefsReasonType", level = DeprecationLevel.WARNING)
enum class ReportType(val apiValue: String, val displayName: String) {
    SPAM("com.atproto.moderation.defs#reasonSpam", "Spam"),
    VIOLATION("com.atproto.moderation.defs#reasonViolation", "Community Guidelines Violation"),
    MISLEADING("com.atproto.moderation.defs#reasonMisleading", "Misleading"),
    SEXUAL("com.atproto.moderation.defs#reasonSexual", "Unwanted Sexual Content"),
    RUDE("com.atproto.moderation.defs#reasonRude", "Rude or Harassing"),
    OTHER("com.atproto.moderation.defs#reasonOther", "Other")
}

@Deprecated("Replaced by blue.catbird.data.prefs.model.MutedWord", level = DeprecationLevel.WARNING)
data class MutedWord(
    val value: String,
    val targets: List<String> = listOf("content", "tag")
) {
    companion object {
        const val TARGET_CONTENT = "content"
        const val TARGET_TAG = "tag"
    }
}
