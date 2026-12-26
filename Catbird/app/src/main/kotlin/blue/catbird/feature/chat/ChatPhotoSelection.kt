package blue.catbird.feature.chat

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.mls.MLSImageSender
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
    require(ownerDid.isNotBlank() && bytes.size in 1..262_144)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    require(bounds.outWidth in 1..512 && bounds.outHeight in 1..512)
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
