package blue.catbird.feature.composer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.withTranslation
import androidx.lifecycle.ViewModel
import blue.catbird.data.bluemoji.BluemojiCatalog
import blue.catbird.data.bluemoji.BluemojiItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.min

/** Retain the local edit across configuration changes without putting pixels in saved state. */
internal class PhotoStickerHost : ViewModel() {
    var editor by mutableStateOf<PhotoStickerSession?>(null)
}

internal class PhotoStickerSession(
    val target: CropTarget,
) {
    var layer by mutableStateOf<PhotoStickerLayer?>(null)
        private set
    var query by mutableStateOf("")
    var results by mutableStateOf<List<BluemojiItem>?>(null)
    private var history by mutableStateOf<List<PhotoStickerLayer?>>(emptyList())
    val canUndo get() = history.isNotEmpty()

    var applying by mutableStateOf(false)
        private set

    suspend fun save(
        context: Context,
        photo: Bitmap,
        sticker: PhotoStickerLayer,
        replace: (Uri, Int, Int) -> Boolean,
    ): Boolean {
        check(!applying)
        applying = true
        var unclaimed: File? = null
        return try {
            val (file, width, height) =
                withContext(Dispatchers.IO) {
                    sticker.render(context, photo).also { unclaimed = it.first }
                }
            val accepted = replace(Uri.fromFile(file), width, height)
            if (accepted) unclaimed = null
            accepted
        } finally {
            applying = false
            // Only the new, unclaimed cache file belongs to this operation. Never touch the source.
            unclaimed?.let { file ->
                withContext(NonCancellable + Dispatchers.IO) { file.delete() }
            }
        }
    }

    fun edit(
        next: PhotoStickerLayer?,
        checkpoint: Boolean = true,
    ) {
        if (next == layer) return
        // A new selection starts a fresh undo stack. Never retain a gallery of decoded bitmaps.
        if (layer == null && next != null) history = emptyList()
        if (checkpoint) history = (history + layer).takeLast(20)
        layer = next
    }

    fun undo() {
        if (!canUndo) return
        layer = history.last()
        history = history.dropLast(1)
    }
}

internal suspend fun BluemojiCatalog.photoSticker(item: BluemojiItem): PhotoStickerLayer {
    // The public lookup expects Unicode rather than the encoded international record key.
    val verified =
        if (item.uri.substringAfterLast('/').startsWith("xn--")) {
            this.item(item.did, item.name)
        } else {
            this.item(item.did, item.name, item.uri, item.cid)
        }
    check(verified.uri == item.uri && verified.cid == item.cid)
    val bytes = imageData(verified, sticker = verified.stickerUrl != null)
    val pixels = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    return PhotoStickerLayer(pixels, verified.alt?.takeIf { it.isNotBlank() } ?: verified.name)
}

/** Position in upright photo coordinates. Size is a fraction of the photo’s shorter edge. */
internal data class PhotoStickerLayer(
    val bitmap: Bitmap,
    val label: String,
    val x: Float = .5f,
    val y: Float = .5f,
    val scale: Float = .4f,
    val turns: Int = 0,
) {
    private fun bounds(
        width: Float,
        height: Float,
    ): RectF {
        val edge = min(width, height) * scale
        val factor = edge / maxOf(bitmap.width, bitmap.height)
        val w = bitmap.width * factor / 2
        val h = bitmap.height * factor / 2
        return RectF(-w, -h, w, h)
    }

    fun transform(
        photo: Bitmap,
        dx: Float = 0f,
        dy: Float = 0f,
        zoom: Float = 1f,
        rotate: Boolean = false,
    ): PhotoStickerLayer {
        if (!dx.isFinite() || !dy.isFinite() || !zoom.isFinite()) return this
        val next = copy(scale = (scale * zoom).coerceIn(.1f, 1f), turns = if (rotate) (turns + 1) % 4 else turns)
        val rect = next.bounds(photo.width.toFloat(), photo.height.toFloat())
        val horizontal = ((if (next.turns % 2 == 0) rect.right else rect.bottom) / photo.width).coerceAtMost(.5f)
        val vertical = ((if (next.turns % 2 == 0) rect.bottom else rect.right) / photo.height).coerceAtMost(.5f)
        return next.copy(
            x = (x + dx).coerceIn(horizontal, 1f - horizontal),
            y = (y + dy).coerceIn(vertical, 1f - vertical),
        )
    }

    fun draw(
        canvas: Canvas,
        width: Float,
        height: Float,
    ) {
        canvas.withTranslation(x * width, y * height) {
            rotate(turns * 90f)
            drawBitmap(bitmap, null, bounds(width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }

    fun render(
        context: Context,
        photo: Bitmap,
    ): Triple<File, Int, Int> {
        val output = checkNotNull(photo.copy(Bitmap.Config.ARGB_8888, true))
        return try {
            draw(Canvas(output), output.width.toFloat(), output.height.toFloat())
            context.saveComposerPhoto(output)
        } finally {
            output.recycle()
        }
    }
}
