package blue.catbird.data.repository

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.petrel.generated.AppBskyGraphMuteThreadInput
import blue.catbird.petrel.generated.AppBskyGraphUnmuteThreadInput
import blue.catbird.petrel.generated.muteThread
import blue.catbird.petrel.generated.unmuteThread
import blue.catbird.services.feed.PostShadowManager
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ThreadMuteRepository @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val shadow: PostShadowManager,
) {
    suspend fun toggleThreadMute(
        post: AppBskyFeedDefsPostView,
        record: AppBskyFeedPost?
    ): Result<Boolean> {
        val rootUri = record?.reply?.root?.uri?.value ?: post.uri.value
        val currentMuted = shadow.shadow(rootUri)?.threadMuted ?: (post.viewer?.threadMuted == true)
        return toggleThreadMute(rootUri = rootUri, currentMuted = currentMuted)
    }

    suspend fun toggleThreadMute(
        rootUri: String,
        currentMuted: Boolean,
    ): Result<Boolean> {
        val resolvedCurrent = shadow.shadow(rootUri)?.threadMuted ?: currentMuted
        val next = !resolvedCurrent
        val before = shadow.shadow(rootUri)?.threadMuted

        shadow.update(rootUri) { it.copy(threadMuted = next) }

        return runCatching {
            if (next) {
                val resp = atProtoClient.app.bsky.graph.muteThread(
                    AppBskyGraphMuteThreadInput(root = ATProtocolURI(rootUri))
                )
                if (resp.responseCode !in 200..299) {
                    error("muteThread failed: HTTP ${resp.responseCode} ${resp.errorBody}")
                }
            } else {
                val resp = atProtoClient.app.bsky.graph.unmuteThread(
                    AppBskyGraphUnmuteThreadInput(root = ATProtocolURI(rootUri))
                )
                if (resp.responseCode !in 200..299) {
                    error("unmuteThread failed: HTTP ${resp.responseCode} ${resp.errorBody}")
                }
            }
            next
        }.onFailure { e ->
            shadow.update(rootUri) { it.copy(threadMuted = before) }
            Timber.e(e, "Failed to toggle thread mute for $rootUri")
        }
    }
}
