package blue.catbird.ui.moderation

import android.content.res.Resources
import blue.catbird.services.moderation.BSKY_MODERATION_DID
import blue.catbird.services.moderation.GlobalLabels
import blue.catbird.services.moderation.LabelTarget
import blue.catbird.services.moderation.LabelerView
import blue.catbird.services.moderation.ModerationCause

/**
 * Pure cause -> (name, description, source, isSubjectAccount). Unit-testable, no Compose.
 */
object ModerationCauseStrings {
    data class Description(
        val name: String,
        val description: String,
        val source: String?,
        val isSubjectAccount: Boolean,
    )

    fun describe(
        cause: ModerationCause?,
        labelers: List<LabelerView> = emptyList(),
        currentDid: String? = null,
        res: Resources? = null,
    ): Description {
        if (cause == null) {
            return Description(
                name = "Sensitive Content",
                description = "This content has been flagged by moderation rules.",
                source = null,
                isSubjectAccount = false
            )
        }

        return when (cause) {
            is ModerationCause.Blocking -> Description(
                name = "User Blocked",
                description = "You have blocked this user.",
                source = null,
                isSubjectAccount = true
            )
            is ModerationCause.BlockedBy -> Description(
                name = "User Blocking You",
                description = "This user has blocked you.",
                source = null,
                isSubjectAccount = true
            )
            is ModerationCause.Muted -> Description(
                name = "Account Muted",
                description = "You have muted this account.",
                source = null,
                isSubjectAccount = true
            )
            is ModerationCause.MutedWord -> Description(
                name = "Post Hidden by Muted Word",
                description = "This post contains a word from your muted words list: \"${cause.word}\".",
                source = null,
                isSubjectAccount = false
            )
            is ModerationCause.HiddenPost -> Description(
                name = "Post Hidden by You",
                description = "You chose to hide this post.",
                source = null,
                isSubjectAccount = false
            )
            is ModerationCause.Label -> {
                val isAccount = cause.target == LabelTarget.ACCOUNT || cause.target == LabelTarget.PROFILE
                val labeler = labelers.firstOrNull { it.did == cause.labelerDid }
                val sourceName = when {
                    cause.labelerDid == null -> "the author"
                    cause.labelerDid == BSKY_MODERATION_DID -> "@bsky.app"
                    labeler != null -> "@${labeler.handle}"
                    else -> "an unknown labeler"
                }

                val displayName = when (cause.label) {
                    "porn", "sexual" -> "Adult Content"
                    "graphic-media", "gore" -> "Graphic Media"
                    "nudity" -> "Non-sexual Nudity"
                    else -> cause.def.localizedName ?: cause.label
                }

                val desc = cause.def.localizedDescription
                    ?: GlobalLabels.DEFS[cause.label]?.localizedDescription
                    ?: "This content was flagged as $displayName."

                Description(
                    name = if (isAccount) "$displayName (Account)" else displayName,
                    description = desc,
                    source = sourceName,
                    isSubjectAccount = isAccount
                )
            }
        }
    }
}
