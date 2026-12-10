package blue.catbird.data.repository

import blue.catbird.data.auth.SessionManager
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyFeedThreadgate
import blue.catbird.petrel.generated.AppBskyFeedThreadgateAllowUnion
import blue.catbird.petrel.generated.AppBskyFeedThreadgateFollowerRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateFollowingRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateListRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateMentionRule
import blue.catbird.petrel.generated.ComAtprotoIdentityResolveHandleParameters
import blue.catbird.petrel.generated.resolveHandle
import blue.catbird.services.interactions.AtprotoRecordClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import java.time.Instant
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ThreadgateAllowSetting {
    data object Everybody : ThreadgateAllowSetting

    data object Nobody : ThreadgateAllowSetting

    data object Mentioned : ThreadgateAllowSetting

    data object Following : ThreadgateAllowSetting

    data object Followers : ThreadgateAllowSetting

    data class List(
        val listUri: String,
    ) : ThreadgateAllowSetting
}

class MaxHiddenRepliesException : Exception("You can hide a maximum of 300 replies")

@Singleton
class ThreadgateRepository
    @Inject
    constructor(
        private val recordClient: AtprotoRecordClient,
        private val atProtoClient: ATProtoClient,
        private val sessionManager: SessionManager,
        private val json: Json,
    ) {
        companion object {
            const val MAX_HIDDEN_REPLIES = 300
            private const val COLLECTION_THREADGATE = "app.bsky.feed.threadgate"
        }

        private val _locallyHiddenReplies = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
        val locallyHiddenReplies: StateFlow<Map<String, Set<String>>> = _locallyHiddenReplies.asStateFlow()

        /** Replies un-hidden this session; overrides a stale server `hiddenByThreadgate` flag until reload. */
        private val _locallyUnhiddenReplies = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
        val locallyUnhiddenReplies: StateFlow<Map<String, Set<String>>> = _locallyUnhiddenReplies.asStateFlow()

        suspend fun getRecord(rootPostUri: String): Result<AppBskyFeedThreadgate?> =
            runCatching {
                val authority = rootPostUri.substringAfter("at://").substringBefore("/")
                val rkey = rootPostUri.substringAfterLast("/")
                val did =
                    if (authority.startsWith("did:")) {
                        authority
                    } else {
                        val resolveResp =
                            atProtoClient.com.atproto.identity.resolveHandle(
                                ComAtprotoIdentityResolveHandleParameters(handle = Handle(authority)),
                            )
                        resolveResp.data?.did?.toString() ?: error("Could not resolve handle $authority")
                    }

                val resp = recordClient.getRecord(repo = did, collection = COLLECTION_THREADGATE, rkey = rkey)
                if (resp.responseCode == 404 ||
                    (resp.responseCode == 400 && resp.errorBody?.contains("RecordNotFound", ignoreCase = true) == true)
                ) {
                    return@runCatching null
                }
                if (resp.responseCode !in 200..299) {
                    error("getRecord threadgate failed: HTTP ${resp.responseCode} ${resp.errorBody}")
                }
                val data = resp.data ?: return@runCatching null
                json.decodeFromJsonElement<AppBskyFeedThreadgate>(data.value)
            }

        suspend fun setReplyVisibility(
            rootPostUri: String,
            replyUri: String,
            hide: Boolean,
        ): Result<Unit> =
            runCatching {
                val did = sessionManager.getSession()?.did ?: error("Not authenticated")
                val authority = rootPostUri.substringAfter("at://").substringBefore("/")
                val rkey = rootPostUri.substringAfterLast("/")
                require(authority == did || authority == sessionManager.getSession()?.handle) {
                    "Only the root author can hide replies"
                }

                val prev = getRecord(rootPostUri).getOrNull()
                val hidden = (prev?.hiddenReplies.orEmpty()).map { it.value }.toMutableSet()
                if (hide) {
                    if (hidden.size >= MAX_HIDDEN_REPLIES) throw MaxHiddenRepliesException()
                    hidden += replyUri
                } else {
                    hidden -= replyUri
                }

                val next =
                    AppBskyFeedThreadgate(
                        post = ATProtocolURI(rootPostUri),
                        allow = prev?.allow,
                        hiddenReplies = if (hidden.isEmpty()) null else hidden.map { ATProtocolURI(it) },
                        createdAt = prev?.createdAt ?: ATProtocolDate(DateTimeFormatter.ISO_INSTANT.format(Instant.now())),
                    )

                val recordJson = json.encodeToJsonElement(next)
                val resp =
                    recordClient.putRecord(
                        repo = did,
                        collection = COLLECTION_THREADGATE,
                        rkey = rkey,
                        record = recordJson,
                    )
                if (resp.responseCode !in 200..299) {
                    error("putRecord threadgate failed: HTTP ${resp.responseCode} ${resp.errorBody}")
                }

                // Unhidden first: thread UI reads it when the hidden flow emits.
                _locallyUnhiddenReplies.update { current ->
                    val rootSet = current[rootPostUri].orEmpty().toMutableSet()
                    if (hide) rootSet.remove(replyUri) else rootSet.add(replyUri)
                    current + (rootPostUri to rootSet)
                }
                _locallyHiddenReplies.update { current ->
                    val rootSet = current[rootPostUri].orEmpty().toMutableSet()
                    if (hide) rootSet.add(replyUri) else rootSet.remove(replyUri)
                    current + (rootPostUri to rootSet)
                }
            }

        suspend fun setAllowRules(
            rootPostUri: String,
            allow: List<ThreadgateAllowSetting>,
        ): Result<Unit> =
            runCatching {
                val did = sessionManager.getSession()?.did ?: error("Not authenticated")
                val rkey = rootPostUri.substringAfterLast("/")

                val prev = getRecord(rootPostUri).getOrNull()
                val mappedAllow: List<AppBskyFeedThreadgateAllowUnion>? =
                    when {
                        allow.any { it is ThreadgateAllowSetting.Nobody } -> emptyList()
                        allow.all { it is ThreadgateAllowSetting.Everybody } -> null
                        else ->
                            allow.mapNotNull { setting ->
                                when (setting) {
                                    is ThreadgateAllowSetting.Mentioned ->
                                        AppBskyFeedThreadgateAllowUnion.MentionRule(
                                            AppBskyFeedThreadgateMentionRule(),
                                        )
                                    is ThreadgateAllowSetting.Following ->
                                        AppBskyFeedThreadgateAllowUnion.FollowingRule(
                                            AppBskyFeedThreadgateFollowingRule(),
                                        )
                                    is ThreadgateAllowSetting.Followers ->
                                        AppBskyFeedThreadgateAllowUnion.FollowerRule(
                                            AppBskyFeedThreadgateFollowerRule(),
                                        )
                                    is ThreadgateAllowSetting.List ->
                                        AppBskyFeedThreadgateAllowUnion.ListRule(
                                            AppBskyFeedThreadgateListRule(list = ATProtocolURI(setting.listUri)),
                                        )
                                    is ThreadgateAllowSetting.Everybody, is ThreadgateAllowSetting.Nobody -> null
                                }
                            }
                    }

                val next =
                    AppBskyFeedThreadgate(
                        post = ATProtocolURI(rootPostUri),
                        allow = mappedAllow,
                        hiddenReplies = prev?.hiddenReplies,
                        createdAt = prev?.createdAt ?: ATProtocolDate(DateTimeFormatter.ISO_INSTANT.format(Instant.now())),
                    )

                val recordJson = json.encodeToJsonElement(next)
                var lastError: Exception? = null
                for (attempt in 0..2) {
                    try {
                        val resp =
                            recordClient.putRecord(
                                repo = did,
                                collection = COLLECTION_THREADGATE,
                                rkey = rkey,
                                record = recordJson,
                            )
                        if (resp.responseCode in 200..299) {
                            return@runCatching
                        } else {
                            lastError = Exception("putRecord threadgate failed (HTTP ${resp.responseCode}): ${resp.errorBody}")
                        }
                    } catch (e: Exception) {
                        lastError = e
                    }
                }
                throw lastError ?: Exception("Failed to update threadgate allow rules after retries")
            }
    }
