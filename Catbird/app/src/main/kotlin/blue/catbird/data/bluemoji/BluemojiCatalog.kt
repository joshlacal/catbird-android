package blue.catbird.data.bluemoji

import android.graphics.BitmapFactory
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.AuthMode
import blue.catbird.petrel.client.gatewayFetchGrantedScopes
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import io.ktor.client.HttpClient
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Reads are anonymous. Only upload() uses the account's PDS via the authenticated client. */
@Singleton
class BluemojiCatalog
    @Inject
    constructor(
        private val http: HttpClient,
        private val client: ATProtoClient,
    ) {
        private val records = BluemojiReadCache<BluemojiItem>(128, 30)
        private val images = BluemojiReadCache<ByteArray>(24, 120)

        suspend fun search(
            query: String,
            repo: String? = null,
            cursor: String? = null,
        ): BluemojiPage {
            val q = query.trim()
            if (q.isEmpty()) return if (repo == null) trending() else collection(repo, cursor)
            val output =
                read(
                    "collection.searchItems",
                    "q" to q.take(100),
                    "repo" to repo,
                    "limit" to "50",
                    "cursor" to cursor,
                )
            return output.page(repo)
        }

        suspend fun collection(
            repo: String,
            cursor: String? = null,
        ): BluemojiPage =
            read(
                "collection.listCollection",
                "repo" to repo,
                "limit" to "50",
                "reverse" to "true",
                "cursor" to cursor,
            ).page(repo)

        suspend fun item(
            did: String,
            name: String,
            uri: String? = null,
            cid: String? = null,
        ): BluemojiItem {
            require(DID.isValidDID(did) && validBluemojiAlias(name))
            require(cid == null || CID.isValidSyntax(cid))
            require(uri == null || (ATProtocolURI.isValid(uri) && uri.substringAfterLast('/').isNotEmpty()))
            require(uri == null || uri.startsWith("at://$did/$MOJI_COLLECTION/"))
            val key = uri?.substringAfterLast('/') ?: name
            val item =
                records.value("$did\u0000$key\u0000$name") {
                    val response = read("collection.getItem", "repo" to did, "name" to key)
                    val verified = (response["item"] as? JsonObject)?.toBluemoji() ?: throw UnavailableItem()
                    check(verified.uri == response.string("uri") && verified.did == did && verified.name == name)
                    verified
                }
            check(uri == null || uri == item.uri)
            check(cid == null || cid == item.cid)
            return item
        }

        /** Never display a URL, alt text or moderation claim from the poster. */
        suspend fun sticker(embed: JsonObject): BluemojiItem {
            val ref = requireNotNull(BluemojiClaim.fromSticker(embed))
            val verified = item(ref.did, ref.name, ref.uri, ref.cid)
            check(verified.stickerUrl != null)
            return verified
        }

        suspend fun imageData(
            item: BluemojiItem,
            sticker: Boolean = false,
        ): ByteArray {
            val url = if (sticker) requireNotNull(item.stickerUrl) else item.imageUrl
            val limit = if (sticker) 512_000L else 262_144L
            val data = images.value(url) { checkedRaster(url, limit) }
            require(data.size <= limit)
            return data.copyOf()
        }

        private suspend fun checkedRaster(
            url: String,
            limit: Long,
        ): ByteArray {
            val data = get(url, limit)
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, options)
            require(options.outWidth in 1..1024 && options.outHeight in 1..1024)
            return data
        }

        suspend fun canUpload(did: String): Boolean = uploadAccess(did) == BluemojiUploadAccess.GRANTED

        suspend fun uploadAccess(did: String): BluemojiUploadAccess {
            if (!DID.isValidDID(did) || client.getDid() != did) return BluemojiUploadAccess.UNAVAILABLE
            return try {
                when (client.getAuthMode()) {
                    AuthMode.Gateway -> gatewayUploadAccess(client.gatewayFetchGrantedScopes(did))
                    AuthMode.OAuth -> {
                        // A direct OAuth session cannot use a Nest permission upgrade.
                        // Petrel binds the account and its PDS enforces the actual grants.
                        client.networkService.withDirectOAuthAccount(did) { BluemojiUploadAccess.GRANTED }
                    }
                    // The app disables app-password login. A bare DID does not attest a bound write session.
                    AuthMode.Legacy -> BluemojiUploadAccess.UNAVAILABLE
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                BluemojiUploadAccess.UNAVAILABLE
            }
        }

        suspend fun upload(
            did: String,
            name: String,
            alt: String,
            imageData: ByteArray,
            sticker: Boolean,
        ): BluemojiItem {
            if (!canUpload(did)) throw BluemojiUploadException(BluemojiUploadFailure.PERMISSION)
            return publishBluemoji(client, did, name, alt, imageData, sticker, images)
        }

        // Trending gives reaction references without full-size sticker information.
        private suspend fun trending(): BluemojiPage =
            coroutineScope {
                val items = read("feed.getTrending", "limit" to "12").items().take(12)
                val found = mutableListOf<BluemojiItem>()
                var firstFailure: Throwable? = null
                for (batch in items.chunked(4)) {
                    val results = batch.map { row -> async { trendingItem(row) } }.awaitAll()
                    for (result in results) {
                        result.onSuccess { item -> if (item != null) found += item }
                        result.onFailure { if (firstFailure == null) firstFailure = it }
                    }
                }
                if (found.isEmpty()) firstFailure?.let { throw it }
                BluemojiPage(found.distinctBy { it.uri })
            }

        private suspend fun trendingItem(row: JsonObject): Result<BluemojiItem?> {
            val ref = row["emoji"] as? JsonObject ?: return Result.success(null)
            if ("adultOnly" in ref && ref["adultOnly"] != JsonPrimitive(false)) return Result.success(null)
            val name = ref.string("name") ?: return Result.success(null)
            val uri = ref.string("uri") ?: return Result.success(null)
            val did = uri.removePrefix("at://").substringBefore('/')
            return try {
                Result.success(item(did, name, uri))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: UnavailableItem) {
                Result.success(null)
            } catch (failure: Exception) {
                Result.failure(failure)
            }
        }

        private suspend fun read(
            method: String,
            vararg params: Pair<String, String?>,
        ): JsonObject {
            val bytes = get("$MOJI_HOST/xrpc/blue.moji.$method", 2_000_000L, *params)
            return Json.parseToJsonElement(bytes.decodeToString()).jsonObject
        }

        private suspend fun get(
            url: String,
            limit: Long,
            vararg params: Pair<String, String?>,
        ): ByteArray =
            http
                .prepareGet(url) {
                    params.forEach { (key, value) -> if (value != null) parameter(key, value) }
                }.execute { response ->
                    if (response.status.value in listOf(400, 404, 410)) throw UnavailableItem()
                    if (!response.status.isSuccess()) throw IOException("Bluemoji unavailable")
                    val bytes = response.bodyAsChannel().readBuffer(limit + 1).readByteArray()
                    if (bytes.size > limit) throw IOException("Bluemoji response too large")
                    bytes
                }
    }

private class UnavailableItem : IOException("Bluemoji unavailable")

private fun JsonObject.items(): List<JsonObject> =
    (get("items") as? JsonArray)?.filterIsInstance<JsonObject>() ?: throw IOException("Invalid Bluemoji page")

private fun JsonObject.page(repo: String?): BluemojiPage {
    val owner = repo?.takeIf(DID::isValidDID)
    val visible =
        items()
            .mapNotNull { it.toBluemoji() }
            .filter { owner == null || it.did == owner }
            .distinctBy { it.uri }
    return BluemojiPage(visible, string("cursor"))
}

internal fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.formats(keys: List<String>): Map<String, String> =
    keys
        .mapNotNull { key ->
            val blob = get(key) as? JsonObject
            val ref = blob?.get("ref") as? JsonObject
            ref?.string("\$link")?.let { key to it }
        }.toMap()

internal fun JsonObject.toBluemoji(): BluemojiItem? {
    if ("adultOnly" in this && get("adultOnly") != JsonPrimitive(false)) return null
    if ("labels" in this && get("labels") != JsonArray(emptyList())) return null
    val formats = get("formats") as? JsonObject ?: return null
    if (formats.string("\$type") !in setOf("$MOJI_COLLECTION#formats_v0", "$MOJI_COLLECTION#formats_v1")) return null
    val stickers = (get("stickerFormats") as? JsonObject)?.takeIf { it.string("\$type") == "$MOJI_COLLECTION#stickerFormats_v0" }
    val uri = string("uri") ?: return null
    return try {
        BluemojiItem(
            uri = uri,
            cid = string("cid") ?: return null,
            did = string("did") ?: uri.removePrefix("at://").substringBefore('/'),
            name = string("name") ?: return null,
            alt = string("alt"),
            inlineFormats = formats.formats(BluemojiItem.inlineKeys),
            stickerFormats = stickers?.formats(BluemojiItem.stickerKeys).orEmpty(),
        )
    } catch (_: IllegalArgumentException) {
        null
    }
}
