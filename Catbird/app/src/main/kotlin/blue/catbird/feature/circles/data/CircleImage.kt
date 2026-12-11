package blue.catbird.feature.circles.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import blue.catbird.mls.MLSBlobCrypto
import blue.catbird.petrel.core.cbor.CidV1
import blue.catbird.services.media.orientFrom
import java.io.ByteArrayInputStream

/** A verified post's attachment handle. Never serialize: key material belongs only to its active page. */
class CircleImage internal constructor(
    val alt: String?,
    val width: Int?,
    val height: Int?,
    internal val space: String,
    internal val author: String,
    internal val cid: String,
    internal val session: CircleBoundSession,
    private val key: ByteArray?,
    private val iv: ByteArray?,
    private val sha256: String?,
) {
    internal fun checkedBytes(fetched: ByteArray): ByteArray {
        val ref = CidV1.parse(cid)
        check(ref.blessedKind == CidV1.BlessedKind.RAW && ref.matchesContent(fetched)) { "The Circle attachment could not be verified." }
        return if (key == null) fetched else MLSBlobCrypto.decrypt(fetched, key, checkNotNull(iv), checkNotNull(sha256))
    }
}

internal fun circleImages(
    session: CircleBoundSession,
    space: String,
    author: String,
    record: CircleRawJson,
    encryptedMedia: CircleRawJson?,
): List<CircleImage> {
    fun dimension(value: CircleRawJson?) = value?.number?.takeIf { it in 1..Int.MAX_VALUE }?.toInt()

    fun bytes(
        value: CircleRawJson,
        length: Int,
    ): ByteArray {
        val elements = value.array()
        check(elements.size == length)
        return ByteArray(length) { i -> checkNotNull(elements[i].number?.takeIf { it in 0..255L }).toByte() }
    }
    return if (encryptedMedia != null) {
        encryptedMedia.array().also { check(it.size <= 4) }.map { item ->
            val mime = item.requireField("mime_type").string
            check(mime?.startsWith("image/") == true)
            CircleImage(
                item["alt"]?.string,
                dimension(item["width"]),
                dimension(item["height"]),
                space,
                author,
                checkNotNull(item.requireField("cid").string),
                session,
                bytes(item.requireField("key"), 32),
                bytes(item.requireField("iv"), 12),
                checkNotNull(item.requireField("sha256").string).also { check(it.length == 64) },
            )
        }
    } else {
        val embed = record["embed"]?.takeIf { it["\$type"]?.string == "app.bsky.embed.images" }
        embed
            ?.requireField("images")
            ?.array()
            ?.also { check(it.size <= 4) }
            ?.map { item ->
                val ratio = item["aspectRatio"]
                val blob = item.requireField("image")
                CircleImage(
                    item["alt"]?.string,
                    dimension(ratio?.get("width")),
                    dimension(ratio?.get("height")),
                    space,
                    author,
                    checkNotNull(blob.requireField("ref").requireField("\$link").string),
                    session,
                    null,
                    null,
                    null,
                )
            }.orEmpty()
    }
}

/** Decode just a display-sized bitmap from verified in-memory bytes. Includes orientation on API 26+. */
internal fun decodeCirclePhoto(bytes: ByteArray): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    check(bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outMimeType?.startsWith("image/") == true)
    var sample = 1
    val edge = maxOf(bounds.outWidth, bounds.outHeight)
    while (edge / sample > 1440) sample *= 2
    val image = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }))
    return image.orientFrom(ByteArrayInputStream(bytes))
}
