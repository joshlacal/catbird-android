package blue.catbird.feature.chat

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.mls.MLSImageSender
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.ByteArrayOutputStream

/** A reviewed attachment never becomes part of the text draft or public post queue. */
sealed interface ChatPhotoSelection {
    class Gallery(
        val uri: Uri,
    ) : ChatPhotoSelection

    class Bluemoji internal constructor(
        internal val ownerDid: String,
        internal val png: ByteArray,
        internal val width: Int,
        internal val height: Int,
        internal val alt: String,
    ) : ChatPhotoSelection
}

// Chat uses a still image. Bound the decoded size before allocation and strip
// metadata while preserving alpha. Preview and send the same in-memory PNG.
internal fun prepareChatBluemoji(
    ownerDid: String,
    item: BluemojiItem,
    bytes: ByteArray,
): ChatPhotoSelection.Bluemoji {
    val limit = if (item.stickerUrl != null) 512_000 else 262_144
    require(ownerDid.isNotBlank() && bytes.size in 1..limit)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    require(bounds.outWidth in 1..1024 && bounds.outHeight in 1..1024)
    val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    try {
        val output = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output) && output.size() in 1..1_000_000)
        return ChatPhotoSelection.Bluemoji(
            ownerDid = ownerDid,
            png = output.toByteArray(),
            width = bitmap.width,
            height = bitmap.height,
            alt = item.alt?.takeIf { it.isNotBlank() } ?: item.name,
        )
    } finally {
        bitmap.recycle()
    }
}

internal fun ChatPhotoSelection.belongsTo(did: String): Boolean = this !is ChatPhotoSelection.Bluemoji || ownerDid == did

private fun unavailablePhotoSendReason(state: ConversationDetailUiState): String? =
    when {
        state.isPendingInvitation -> "Accept this invitation before sending messages."
        state.quarantine != null -> "Conversation paused. Reset to continue."
        state.isPendingDeviceAccess -> "Approve this device before sending messages."
        else -> null
    }

internal fun ConversationDetailUiState.reviewingPhoto(
    selection: ChatPhotoSelection?,
    did: String,
): ConversationDetailUiState {
    val canStage = photoForReview == null && unavailablePhotoSendReason(this) == null
    return when {
        isSending -> this
        selection != null && (!canStage || !selection.belongsTo(did)) -> this
        else -> copy(photoForReview = selection, photoSendError = null)
    }
}

// Claim the reviewed image once, even if two confirmations race a conversation update.
internal fun MutableStateFlow<ConversationDetailUiState>.beginPhotoSend(did: String): ChatPhotoSelection? {
    while (true) {
        val state = value
        val selection = state.photoForReview?.takeUnless { state.isSending } ?: return null
        val unavailable = unavailablePhotoSendReason(state)
        val next =
            when {
                !selection.belongsTo(did) -> state.copy(photoForReview = null, photoSendError = null)
                unavailable != null -> state.copy(photoSendError = unavailable)
                else -> state.copy(isSending = true, photoSendError = null)
            }
        if (compareAndSet(state, next)) return selection.takeIf { next.isSending }
    }
}

internal suspend fun MLSImageSender.sendReviewedAttachment(
    selection: ChatPhotoSelection,
    conversationId: String,
    resolver: ContentResolver,
    altText: String?,
    caption: String,
) {
    when (selection) {
        is ChatPhotoSelection.Bluemoji ->
            sendImage(
                conversationId = conversationId,
                imageBytes = selection.png,
                width = selection.width,
                height = selection.height,
                altText = altText,
                caption = caption,
                contentType = "image/png",
            )
        is ChatPhotoSelection.Gallery -> {
            val photo = prepareChatPhoto(resolver, selection.uri)
            sendImage(
                conversationId = conversationId,
                imageBytes = photo.jpeg,
                width = photo.width,
                height = photo.height,
                altText = altText,
                caption = caption,
            )
        }
    }
}
