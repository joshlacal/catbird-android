package blue.catbird.data.bluemoji

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.scale
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.AuthMode
import blue.catbird.petrel.client.gatewayAs
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.Blob
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoUploadBlobOutput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.services.media.orientFrom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayOutputStream
import java.time.Instant
import kotlin.math.max
import kotlin.math.roundToInt

const val BLUEMOJI_CREATE_SCOPE = "repo:$MOJI_COLLECTION?action=create"

enum class BluemojiUploadAccess { GRANTED, REQUEST_CREATE, UNAVAILABLE }

enum class BluemojiUploadFailure { PERMISSION, IMAGE_TOO_LARGE, INVALID_RESPONSE, CREATE_FAILED }

class BluemojiUploadException(
    val reason: BluemojiUploadFailure,
) : IllegalStateException(reason.name)

internal fun gatewayUploadAccess(scopes: Set<String>): BluemojiUploadAccess {
    if ("transition:generic" in scopes) return BluemojiUploadAccess.GRANTED
    val canCreate = "repo:$MOJI_COLLECTION" in scopes || BLUEMOJI_CREATE_SCOPE in scopes
    val canUpload = scopes.any { it == "blob:*/*" || it == "blob:image/*" || it == "blob:image/png" }
    return when {
        !canUpload -> BluemojiUploadAccess.UNAVAILABLE
        canCreate -> BluemojiUploadAccess.GRANTED
        else -> BluemojiUploadAccess.REQUEST_CREATE
    }
}

private suspend fun ATProtoClient.asAuthor(
    did: String,
    publish: suspend () -> BluemojiItem,
): BluemojiItem =
    when (getAuthMode()) {
        AuthMode.Gateway -> gatewayAs(did, publish)
        AuthMode.OAuth -> networkService.withDirectOAuthAccount(did, publish)
        AuthMode.Legacy -> throw BluemojiUploadException(BluemojiUploadFailure.PERMISSION)
    }

internal fun uploadAlias(name: String): String =
    name.trim().trim(':').lowercase().also {
        require(it.length in 1..64 && it.matches(Regex("[a-z0-9](?:[a-z0-9._-]*[a-z0-9])?")) && !it.startsWith("--", 2))
    }

internal suspend fun publishBluemoji(
    client: ATProtoClient,
    did: String,
    name: String,
    alt: String,
    imageData: ByteArray,
    sticker: Boolean,
    images: BluemojiReadCache<ByteArray>,
): BluemojiItem {
    val alias = uploadAlias(name)
    require(alt.isNotBlank() && imageData.size in 1..32_000_000)
    val (small, large) = withContext(Dispatchers.Default) { renderBluemoji(imageData, sticker) }
    check(client.getDid() == did)
    return client.asAuthor(did) {
        val inline = client.sendPng(small)
        val full = large?.let { client.sendPng(it) }
        val record = bluemojiRecord(alias, alt.trim(), inline, full)
        // createRecord intentionally fails on an occupied alias. Never replace someone’s previous upload.
        val response =
            client.com.atproto.repo.createRecord(
                ComAtprotoRepoCreateRecordInput(
                    repo = ATIdentifier.parse(did),
                    collection = NSID.parse(MOJI_COLLECTION),
                    rkey = alias,
                    record = record,
                ),
            )
        if (response.responseCode !in 200..299) throw BluemojiUploadException(BluemojiUploadFailure.CREATE_FAILED)
        val output = response.data ?: throw BluemojiUploadException(BluemojiUploadFailure.INVALID_RESPONSE)
        check(output.uri.toString() == "at://$did/$MOJI_COLLECTION/$alias")
        val view =
            buildJsonObject {
                record.forEach { (key, value) -> put(key, value) }
                put("uri", output.uri.toString())
                put("cid", output.cid.toString())
                put("did", did)
            }
        val item = checkNotNull(view.toBluemoji())
        images.store(item.imageUrl, small)
        if (large != null) images.store(checkNotNull(item.stickerUrl), large)
        item
    }
}

internal fun bluemojiRecord(
    alias: String,
    alt: String,
    inline: Blob,
    full: Blob?,
): JsonObject =
    buildJsonObject {
        put("\$type", MOJI_COLLECTION)
        put("name", ":$alias:")
        put("alt", alt)
        put("createdAt", Instant.now().toString())
        putJsonObject("formats") {
            put("\$type", "$MOJI_COLLECTION#formats_v1")
            put("png_128", Json.encodeToJsonElement(Blob.serializer(), inline))
        }
        full?.let {
            putJsonObject("stickerFormats") {
                put("\$type", "$MOJI_COLLECTION#stickerFormats_v0")
                put("png_512", Json.encodeToJsonElement(Blob.serializer(), it))
            }
        }
    }

private suspend fun ATProtoClient.sendPng(bytes: ByteArray): Blob {
    val response =
        networkService.performRequest<ComAtprotoRepoUploadBlobOutput>(
            method = "POST",
            endpoint = "com.atproto.repo.uploadBlob",
            headers = mapOf("Content-Type" to "image/png", "Accept" to "application/json"),
            body = bytes,
        )
    if (response.responseCode !in 200..299) throw BluemojiUploadException(BluemojiUploadFailure.INVALID_RESPONSE)
    val blob = response.data?.blob ?: throw BluemojiUploadException(BluemojiUploadFailure.INVALID_RESPONSE)
    check(blob.mimeType == "image/png" && blob.size == bytes.size && blob.ref != null)
    return blob
}

internal fun checkedBluemojiBounds(data: ByteArray): BitmapFactory.Options {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(data, 0, data.size, options)
    require(options.outWidth > 0 && options.outHeight > 0)
    return options
}

internal fun renderBluemoji(
    data: ByteArray,
    sticker: Boolean,
): Pair<ByteArray, ByteArray?> {
    val options = checkedBluemojiBounds(data)
    val longest = max(options.outWidth, options.outHeight)
    while (longest / options.inSampleSize.coerceAtLeast(1) > 1024) {
        options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
    }
    options.inJustDecodeBounds = false
    val bitmap = requireNotNull(BitmapFactory.decodeByteArray(data, 0, data.size, options)).orientFrom(data.inputStream())
    return try {
        val inline = bitmap.png(128_000, 128)
        val full = if (sticker) bitmap.png(512_000, 512, 448, 384, 352) else null
        inline to full
    } finally {
        bitmap.recycle()
    }
}

// PNG compression is lossless. Try the largest edge first and resample the upright
// source each time, so a failed size check never degrades the next attempt.
private fun Bitmap.png(
    maxBytes: Int,
    vararg edges: Int,
): ByteArray {
    for (edge in edges) {
        pngIfFits(edge, maxBytes)?.let { return it }
    }
    throw BluemojiUploadException(BluemojiUploadFailure.IMAGE_TOO_LARGE)
}

private fun Bitmap.pngIfFits(
    edge: Int,
    maxBytes: Int,
): ByteArray? {
    val scale = edge.toDouble() / max(width, height)
    val scaled = scale((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
    return try {
        val bytes = ByteArrayOutputStream()
        require(scaled.compress(Bitmap.CompressFormat.PNG, 100, bytes))
        if (bytes.size() <= maxBytes) bytes.toByteArray() else null
    } finally {
        if (scaled !== this) scaled.recycle()
    }
}
