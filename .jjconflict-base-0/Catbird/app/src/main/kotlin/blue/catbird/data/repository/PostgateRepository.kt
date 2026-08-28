package blue.catbird.data.repository

import blue.catbird.data.auth.SessionManager
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyEmbedRecordView
import blue.catbird.petrel.generated.AppBskyEmbedRecordViewRecordUnion
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsPostViewEmbedUnion
import blue.catbird.petrel.generated.AppBskyFeedPostgate
import blue.catbird.petrel.generated.AppBskyFeedPostgateDisableRule
import blue.catbird.petrel.generated.AppBskyFeedPostgateEmbeddingRulesUnion
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.AtprotoRecordClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import timber.log.Timber
import java.time.Instant
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

data class QuoteEmbedInfo(
    val quotedUri: String,
    val isOwnedByViewer: Boolean,
    val isDetached: Boolean
)

@Singleton
class PostgateRepository @Inject constructor(
    private val recordClient: AtprotoRecordClient,
    private val atProtoClient: ATProtoClient,
    private val sessionManager: SessionManager,
    private val shadow: PostShadowManager,
    private val json: Json,
) {
    companion object {
        private const val COLLECTION_POSTGATE = "app.bsky.feed.postgate"
        const val MAX_DETACHED_URIS = 50
    }

    fun quoteEmbedOf(post: AppBskyFeedDefsPostView, viewerDid: String?): QuoteEmbedInfo? {
        val embed = post.embed ?: return null
        val recordEmbed: AppBskyEmbedRecordView = when (embed) {
            is AppBskyFeedDefsPostViewEmbedUnion.AppBskyEmbedRecordView -> embed.value
            is AppBskyFeedDefsPostViewEmbedUnion.AppBskyEmbedRecordWithMediaView -> embed.value.record
            else -> null
        } ?: return null

        val recordUnion = recordEmbed.record
        val (quotedUri, isDetached) = when (recordUnion) {
            is AppBskyEmbedRecordViewRecordUnion.ViewRecord -> Pair(recordUnion.value.uri.value, false)
            is AppBskyEmbedRecordViewRecordUnion.ViewDetached -> Pair(recordUnion.value.uri.value, true)
            else -> return null
        }

        val quotedHost = quotedUri.substringAfter("at://").substringBefore("/")
        val isOwnedByViewer = viewerDid != null && quotedHost == viewerDid
        return QuoteEmbedInfo(quotedUri = quotedUri, isOwnedByViewer = isOwnedByViewer, isDetached = isDetached)
    }

    suspend fun getRecord(postUri: String): Result<AppBskyFeedPostgate?> = runCatching {
        val did = postUri.substringAfter("at://").substringBefore("/")
        val rkey = postUri.substringAfterLast("/")

        val resp = recordClient.getRecord(repo = did, collection = COLLECTION_POSTGATE, rkey = rkey)
        if (resp.responseCode == 404 || (resp.responseCode == 400 && resp.errorBody?.contains("RecordNotFound", ignoreCase = true) == true)) {
            return@runCatching null
        }
        if (resp.responseCode !in 200..299) {
            error("getRecord postgate failed: HTTP ${resp.responseCode} ${resp.errorBody}")
        }
        val data = resp.data ?: return@runCatching null
        json.decodeFromJsonElement<AppBskyFeedPostgate>(data.value)
    }

    suspend fun toggleQuoteDetachment(quotingPostUri: String, quotedPostUri: String, detach: Boolean): Result<Unit> = runCatching {
        val did = sessionManager.getSession()?.did ?: error("Not authenticated")
        val quotedRkey = quotedPostUri.substringAfterLast("/")

        val prev = getRecord(quotedPostUri).getOrNull()
        val detached = (prev?.detachedEmbeddingUris.orEmpty()).map { it.value }.toMutableSet()
        if (detach) {
            if (detached.size >= MAX_DETACHED_URIS) error("Maximum 50 detached quote URIs")
            detached += quotingPostUri
        } else {
            detached -= quotingPostUri
        }

        val next = AppBskyFeedPostgate(
            post = ATProtocolURI(quotedPostUri),
            detachedEmbeddingUris = if (detached.isEmpty()) null else detached.map { ATProtocolURI(it) },
            embeddingRules = prev?.embeddingRules,
            createdAt = prev?.createdAt ?: ATProtocolDate(DateTimeFormatter.ISO_INSTANT.format(Instant.now())),
        )

        val before = shadow.shadow(quotingPostUri)?.detachedQuoteUris
        shadow.update(quotingPostUri) {
            val nextSet = it.detachedQuoteUris.orEmpty().let { set ->
                if (detach) set + quotedPostUri else set - quotedPostUri
            }
            it.copy(detachedQuoteUris = nextSet)
        }

        val recordJson = json.encodeToJsonElement(next)
        val resp = recordClient.putRecord(
            repo = did,
            collection = COLLECTION_POSTGATE,
            rkey = quotedRkey,
            record = recordJson
        )

        if (resp.responseCode !in 200..299) {
            shadow.update(quotingPostUri) { it.copy(detachedQuoteUris = before) }
            error("putRecord postgate failed: HTTP ${resp.responseCode} ${resp.errorBody}")
        }
    }

    suspend fun setEmbeddingEnabled(ownPostUri: String, enabled: Boolean): Result<Unit> = runCatching {
        val did = sessionManager.getSession()?.did ?: error("Not authenticated")
        val rkey = ownPostUri.substringAfterLast("/")

        val prev = getRecord(ownPostUri).getOrNull()
        val rules: List<AppBskyFeedPostgateEmbeddingRulesUnion>? = if (enabled) {
            null
        } else {
            listOf(AppBskyFeedPostgateEmbeddingRulesUnion.DisableRule(AppBskyFeedPostgateDisableRule()))
        }

        val next = AppBskyFeedPostgate(
            post = ATProtocolURI(ownPostUri),
            detachedEmbeddingUris = prev?.detachedEmbeddingUris,
            embeddingRules = rules,
            createdAt = prev?.createdAt ?: ATProtocolDate(DateTimeFormatter.ISO_INSTANT.format(Instant.now())),
        )

        val recordJson = json.encodeToJsonElement(next)
        val resp = recordClient.putRecord(
            repo = did,
            collection = COLLECTION_POSTGATE,
            rkey = rkey,
            record = recordJson
        )
        if (resp.responseCode !in 200..299) {
            error("putRecord postgate failed: HTTP ${resp.responseCode} ${resp.errorBody}")
        }
    }
}
