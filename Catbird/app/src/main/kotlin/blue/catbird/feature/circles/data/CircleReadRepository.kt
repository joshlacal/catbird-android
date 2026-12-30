package blue.catbird.feature.circles.data

import android.graphics.Bitmap
import blue.catbird.data.repository.toFeedPost
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.model.FeedPost
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.core.types.SpaceRef
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.services.moderation.ModerationContext
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.services.moderation.toModerationSubject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CircleReadRepository
    @Inject
    internal constructor(
        private val transport: CircleReadTransport,
        private val mls: MlsSdkManager,
        private val moderation: ModerationEngine,
        @param:IoDispatcher private val io: CoroutineDispatcher,
        private val pinStore: CirclePinStore,
    ) {
        internal constructor(
            transport: CircleReadTransport,
            mls: MlsSdkManager,
            moderation: ModerationEngine,
            io: CoroutineDispatcher,
        ) : this(transport, mls, moderation, io, CirclePinStore(InMemoryCirclePinBacking()))

        private val json = Json { ignoreUnknownKeys = true }
        private val capabilitiesCache = MutableStateFlow<Map<String, CircleCapabilitiesInfo>>(emptyMap())

        fun observeCapabilities(accountDid: String): Flow<CircleCapabilitiesInfo?> {
            val key = canonicalDid(accountDid)
            return capabilitiesCache.map { it[key] }.distinctUntilChanged()
        }

        fun cachedCapabilities(accountDid: String): CircleCapabilitiesInfo? = capabilitiesCache.value[canonicalDid(accountDid)]

        fun invalidateCapabilities(accountDid: String? = null) {
            if (accountDid == null) {
                capabilitiesCache.value = emptyMap()
            } else {
                val key = canonicalDid(accountDid)
                capabilitiesCache.update { it - key }
            }
            runCatching { transport.clearVolatileCaches() }
        }

        suspend fun resolveCapabilities(
            accountDid: String,
            knownPdsSupportsSpaces: Boolean? = null,
            forceRefresh: Boolean = false,
        ): CircleCapabilitiesInfo {
            val key = canonicalDid(accountDid)
            val cached = if (forceRefresh) null else capabilitiesCache.value[key]
            return when {
                cached != null -> cached
                !forceRefresh && knownPdsSupportsSpaces == false ->
                    CircleCapabilitiesInfo(CircleAvailability.Unsupported).also { unsupported ->
                        capabilitiesCache.update { it + (key to unsupported) }
                    }
                else -> capabilitiesDetail(accountDid)
            }
        }

        suspend fun capabilities(accountDid: String): CircleAvailability = capabilitiesDetail(accountDid).availability

        suspend fun capabilitiesDetail(accountDid: String): CircleCapabilitiesInfo {
            val info =
                withAccount(transport, io, accountDid) { session ->
                    coroutineScope {
                        val capsDeferred = async { runCatchingCancellable { transport.publicCapabilities() } }
                        val probeDeferred =
                            async {
                                runCatchingCancellable {
                                    session.request("com.atproto.space.listSpaces", mapOf("spaceType" to CIRCLE, "limit" to "1"))
                                }
                            }
                        val probeResult = probeDeferred.await()
                        val probeError = probeResult.exceptionOrNull()
                        if (probeError != null) {
                            capsDeferred.cancel()
                            if (probeError is CircleAccessRequiredException) {
                                return@coroutineScope CircleCapabilitiesInfo(CircleAvailability.AccessRequired)
                            }
                            throw probeError
                        }
                        val probe = probeResult.getOrThrow()
                        if (isUnsupportedSpaceProbe(probe)) {
                            capsDeferred.cancel()
                            return@coroutineScope CircleCapabilitiesInfo(CircleAvailability.Unsupported)
                        }
                        val validated = runCatchingCancellable { probe.requireObject().requireField("spaces").array() }
                        if (validated.isFailure) {
                            capsDeferred.cancel()
                            throw validated.exceptionOrNull()!!
                        }
                        parseCircleCapabilities(capsDeferred.await().getOrThrow())
                    }
                }
            capabilitiesCache.update { it + (canonicalDid(accountDid) to info) }
            return info
        }

        suspend fun list(
            accountDid: String,
            cursor: String? = null,
        ): CirclePage<CircleInfo> =
            withAccount(transport, io, accountDid) { session ->
                val params = if (cursor == null) emptyMap() else mapOf("cursor" to cursor)
                val root = session.request("$CIRCLE.listCircles", params).requireObject()
                val items =
                    root.requireField("circles").array().map { raw ->
                        val summary = CircleSummary(raw)
                        pinStore.checkAndPin(accountDid, summary.info)
                        summary.info
                    }
                CirclePage(items, root["cursor"]?.string)
            }

        suspend fun feed(
            accountDid: String,
            space: String,
            cursor: String? = null,
        ): CirclePage<CirclePostItem> =
            withAccount(transport, io, accountDid) { session ->
                val cursorMap = if (cursor == null) emptyMap() else mapOf("cursor" to cursor)
                val params = mapOf("space" to SpaceRef.parse(space).value, "includeEncrypted" to "true") + cursorMap
                val root = session.request("$CIRCLE.getFeed", params).requireObject()
                val entries =
                    validateAndPinFeedEntries(
                        rawFeed = root.requireField("feed").array(),
                        accountDid = accountDid,
                        space = space,
                        session = session,
                        pinStore = pinStore,
                    )
                val items =
                    CirclePostReader(session, transport, mls, pinStore).use { reader ->
                        mapBounded(entries, CIRCLE_READ_CONCURRENCY) { entry ->
                            if (entry.view == null) {
                                CirclePostItem(entry.member.unavailableId(), null, "This Circle post is unavailable.")
                            } else {
                                readCircleItem(json, moderation, entry.view, entry.circle, reader, 0)
                            }
                        }
                    }
                CirclePage(items, root["cursor"]?.string)
            }

        suspend fun thread(
            accountDid: String,
            space: String,
            uri: String,
        ): List<CirclePostItem> =
            withAccount(transport, io, accountDid) { session ->
                val params = mapOf("space" to SpaceRef.parse(space).value, "uri" to uri, "includeEncrypted" to "true")
                val root = session.request("$CIRCLE.getPostThread", params).requireObject()
                val circle = CircleSummary(root.requireField("circle"))
                check(circle.space.value == space)
                pinStore.checkAndPin(accountDid, circle.info)
                val thread = root.requireField("thread")
                check(thread.isThreadView(root = true) && thread.requireField("post").requireField("uri").string == uri)
                CirclePostReader(session, transport, mls, pinStore).use { reader ->
                    mapBounded(orderedThread(thread), CIRCLE_READ_CONCURRENCY) { (node, depth) ->
                        if (!node.isThreadView(root = node === thread) || node["post"] == null) {
                            CirclePostItem(node["uri"]?.string ?: node.unavailableId(), null, "This Circle post is unavailable.", depth)
                        } else {
                            readCircleItem(json, moderation, node.requireField("post"), circle, reader, depth)
                        }
                    }
                }
            }

        suspend fun setLiked(
            accountDid: String,
            item: CirclePostItem,
            liked: Boolean,
        ): CirclePostItem =
            withContext(io) {
                val target = checkNotNull(item.likeTarget)
                val post = checkNotNull(item.post)
                val updated = target.setLiked(accountDid, post, liked)
                item.copy(post = updated)
            }

        suspend fun image(
            accountDid: String,
            image: CircleImage,
        ): Bitmap =
            withAccount(transport, io, accountDid) { session ->
                check(image.session.did == accountDid)
                image.session.checkActive()
                val params = mapOf("space" to image.space, "did" to image.author, "cid" to image.cid)
                val response = session.request("$CIRCLE.getMedia", params)
                check(response.status == 200) { "This Circle image is unavailable." }
                val bytes = image.checkedBytes(response.bytes)
                try {
                    image.session.checkActive()
                    decodeCirclePhoto(bytes).also { image.session.checkActive() }
                } finally {
                    bytes.fill(0)
                }
            }
    }

private data class ValidatedFeedEntry(
    val circle: CircleSummary,
    val member: CircleRawJson,
    val view: CircleRawJson?,
)

private suspend fun validateAndPinFeedEntries(
    rawFeed: List<CircleRawJson>,
    accountDid: String,
    space: String,
    session: CircleBoundSession,
    pinStore: CirclePinStore,
): List<ValidatedFeedEntry> {
    val entries =
        rawFeed.map { item ->
            currentCoroutineContext().ensureActive()
            session.checkActive()
            val circle = CircleSummary(item.requireField("circle"))
            check(circle.space.value == space) { "The Circle response did not match the requested Space." }
            val member = item.requireField("post")
            val view =
                when (member["\$type"]?.string) {
                    "app.bsky.feed.defs#feedViewPost" -> member["post"]
                    "blue.catbird.circle.defs#encryptedPostView" -> member
                    else -> null
                }
            ValidatedFeedEntry(circle, member, view)
        }
    for (entry in entries) {
        currentCoroutineContext().ensureActive()
        session.checkActive()
        pinStore.checkAndPin(accountDid, entry.circle.info)
    }
    return entries
}

private fun canonicalDid(did: String): String = MlsSdkManager.normalizeAccountDid(did)

private suspend fun <T> withAccount(
    transport: CircleReadTransport,
    io: CoroutineDispatcher,
    did: String,
    block: suspend (CircleBoundSession) -> T,
): T =
    withContext(io) {
        val session = transport.bind(did)
        block(session).also { session.checkActive() }
    }

private suspend fun readCircleItem(
    json: Json,
    moderation: ModerationEngine,
    view: CircleRawJson,
    circle: CircleSummary,
    reader: CirclePostReader,
    depth: Int,
): CirclePostItem {
    val uri = view["uri"]?.string ?: view.unavailableId()

    fun unavailable(reason: String) = CirclePostItem(uri, null, reason, depth)
    return try {
        val record = view.requireField("record")
        val privatePayload =
            if (circle.info.encrypted) {
                check(record["\$type"]?.string == ENCRYPTED_POST)
                reader.open(view, circle)
            } else {
                check(record["\$type"]?.string == PUBLIC_POST)
                null
            }
        val typed = decodeCirclePost(json, view, privatePayload?.requireField("post") ?: record)
        val images =
            circleImages(reader.session, circle.space.value, typed.author.did.value, record, privatePayload?.requireField("media"))
        val post =
            checkNotNull(typed.toFeedPost(includeAuthorModeration = true, logErrors = false))
                .copy(contextAltTexts = images.mapNotNull { it.alt })
        if (hiddenByModeration(moderation, post)) {
            unavailable("Hidden by your moderation settings.")
        } else {
            val target = CircleLikeTarget(reader.session, circle.space.value, post)
            CirclePostItem(uri, post, null, depth, images, target)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (denied: CircleAccessRequiredException) {
        throw denied
    } catch (_: CircleMissingKey) {
        unavailable("The key for this private post is unavailable on this device.")
    } catch (_: Exception) {
        reader.session.checkActive()
        unavailable("This Circle post could not be verified.")
    }
}

private fun decodeCirclePost(
    json: Json,
    view: CircleRawJson,
    record: CircleRawJson,
): AppBskyFeedDefsPostView {
    val content = json.parseToJsonElement(record.raw())
    json.decodeFromJsonElement(AppBskyFeedPost.serializer(), content)
    val fields = json.parseToJsonElement(view.raw()).jsonObject - "embed"
    val post = JsonObject(fields + ("record" to content))
    return json.decodeFromJsonElement(AppBskyFeedDefsPostView.serializer(), post)
}

private fun hiddenByModeration(
    moderation: ModerationEngine,
    post: FeedPost,
): Boolean {
    val decision = moderation.moderatePost(post.toModerationSubject())
    val contexts = listOf(ModerationContext.CONTENT_LIST, ModerationContext.CONTENT_MEDIA, ModerationContext.PROFILE_LIST)
    return contexts.any { decision.ui(it).requiresCover() }
}

private fun ModerationUi.requiresCover() = filter || blur || alert

private fun CircleRawJson.isThreadView(root: Boolean = false): Boolean {
    val type = this["\$type"]?.string
    return type == "app.bsky.feed.defs#threadViewPost" || (root && type == null)
}

/** The parent containers can repeat the root in their replies. Visit only the parent chain, then the root subtree. */
internal fun orderedThread(root: CircleRawJson): List<Pair<CircleRawJson, Int>> =
    buildList {
        val parents = generateSequence(root["parent"]) { if (it.isThreadView()) it["parent"] else null }.toList()
        for (parent in parents.asReversed()) add(parent to 0)

        fun append(
            node: CircleRawJson,
            depth: Int,
        ) {
            add(node to depth)
            if (node.isThreadView(root = node === root)) node["replies"]?.array()?.forEach { append(it, depth + 1) }
        }
        append(root, 0)
    }
