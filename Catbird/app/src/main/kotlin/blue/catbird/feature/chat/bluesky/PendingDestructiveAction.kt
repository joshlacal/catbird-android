package blue.catbird.feature.chat.bluesky

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

internal sealed interface PendingDestructiveAction : Parcelable {
    @Parcelize
    data object LeaveConversation : PendingDestructiveAction

    @Parcelize
    data object RejectRequest : PendingDestructiveAction

    @Parcelize
    data object BlockAndRejectRequest : PendingDestructiveAction

    @Parcelize
    data class DeleteMessage(
        val messageId: String,
    ) : PendingDestructiveAction
}
