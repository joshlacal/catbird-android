package blue.catbird.ui.components

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.repository.PostgateRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.QuoteEmbedInfo
import blue.catbird.data.repository.ThreadMuteRepository
import blue.catbird.data.repository.ThreadgateRepository
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
import blue.catbird.services.interactions.PostInteractionService
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Confirmed result of executing a post menu or chat-share action.
 * Emitted strictly after the backing repository call settles.
 */
sealed interface PostActionFeedback {
    data class Success(
        val message: String,
    ) : PostActionFeedback

    data class Error(
        val message: String,
        val retry: (() -> Unit)? = null,
    ) : PostActionFeedback
}

/**
 * Pure-Kotlin coordinator (no Android [android.content.Context] or Toast dependencies) that computes
 * live [PostMenuVisibility] and executes confirmed moderation, ownership, and MLS chat-share
 * mutations with shadow propagation.
 */
@Singleton
class PostActionCoordinator
    @Inject
    constructor(
        private val sessionManager: SessionManager,
        private val profileRepository: ProfileRepository,
        private val postInteractionService: PostInteractionService,
        private val threadMuteRepository: ThreadMuteRepository,
        private val preferencesRepository: PreferencesRepository,
        private val threadgateRepository: ThreadgateRepository,
        private val postgateRepository: PostgateRepository,
        private val mlsMessageProcessor: MLSMessageProcessor,
        private val postShadowManager: PostShadowManager,
        private val profileShadowManager: ProfileShadowManager,
    ) {
        /**
         * Field-injected so existing test constructors stay compatible while production
         * post-menu blocks always route through [MLSBlockCoordinator].
         */
        @Inject
        lateinit var blockCoordinator: MLSBlockCoordinator

        fun currentViewerDid(): String? = sessionManager.getSession()?.did

        fun visibilityFor(
            target: PostMenuTarget,
            threadRootUri: String? = null,
            hiddenPostsOverride: Set<String>? = null,
            threadgateHiddenRepliesOverride: Set<String>? = null,
        ): PostMenuVisibility {
            val viewerDid = currentViewerDid()
            val effectiveRootUri = threadRootUri ?: target.rootUri
            val hiddenPosts =
                hiddenPostsOverride
                    ?: preferencesRepository.preferences.value.moderationPrefs.hiddenPosts
            val threadgateHidden =
                threadgateHiddenRepliesOverride
                    ?: threadgateRepository.locallyHiddenReplies.value[effectiveRootUri].orEmpty()

            val profileShadow = profileShadowManager.shadow(target.authorDid)
            val postShadow = postShadowManager.shadow(target.uri)
            val rootShadow = postShadowManager.shadow(effectiveRootUri)

            val resolvedQuoteEmbed: QuoteEmbedInfo? =
                when {
                    target.rawPostView != null -> postgateRepository.quoteEmbedOf(target.rawPostView, viewerDid)
                    target.quoteEmbed != null -> {
                        val quotedDid =
                            target.quoteEmbed.quotedUri
                                .substringAfter("at://", missingDelimiterValue = "")
                                .substringBefore("/")
                        val detachedFromShadow = postShadow?.detachedQuoteUris?.contains(target.quoteEmbed.quotedUri)
                        target.quoteEmbed.copy(
                            isOwnedByViewer = viewerDid != null && quotedDid == viewerDid,
                            isDetached = detachedFromShadow ?: target.quoteEmbed.isDetached,
                        )
                    }
                    else -> null
                }

            val resolvedTarget =
                target.copy(
                    rootUri = effectiveRootUri,
                    rootAuthorDid = effectiveRootUri.substringAfter("at://", missingDelimiterValue = "").substringBefore("/"),
                    isAuthorMuted = profileShadow?.muted ?: target.isAuthorMuted,
                    isAuthorBlocked =
                        when (profileShadow?.blockingUri) {
                            is ShadowUri.Pending, is ShadowUri.Set -> true
                            is ShadowUri.Cleared -> false
                            null -> target.isAuthorBlocked
                        },
                    isPinned = postShadow?.pinned ?: target.isPinned,
                    isThreadMuted = rootShadow?.threadMuted ?: postShadow?.threadMuted ?: target.isThreadMuted,
                    quoteEmbed = resolvedQuoteEmbed,
                )

            return computePostMenuVisibility(
                target = resolvedTarget,
                viewerDid = viewerDid,
                hiddenPosts = hiddenPosts,
                threadgateHiddenReplies = threadgateHidden,
            )
        }

        suspend fun hidePostForMe(uri: String): PostActionFeedback {
            return preferencesRepository.hidePost(uri).fold(
                onSuccess = { PostActionFeedback.Success("Post hidden") },
                onFailure = { e ->
                    Timber.e(e, "hidePostForMe failed for %s", uri)
                    PostActionFeedback.Error(e.message ?: "Failed to hide post")
                },
            )
        }

        suspend fun toggleReplyVisibility(
            rootPostUri: String,
            replyUri: String,
            hide: Boolean,
        ): PostActionFeedback {
            return threadgateRepository.setReplyVisibility(rootPostUri, replyUri, hide).fold(
                onSuccess = {
                    PostActionFeedback.Success(
                        if (hide) "Reply hidden for everyone" else "Reply visible for everyone",
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "toggleReplyVisibility failed for %s", replyUri)
                    PostActionFeedback.Error(
                        e.message ?: if (hide) "Failed to hide reply" else "Failed to show reply",
                    )
                },
            )
        }

        suspend fun toggleQuoteDetach(
            quotingPostUri: String,
            quotedPostUri: String,
            detach: Boolean,
        ): PostActionFeedback {
            return postgateRepository.toggleQuoteDetachment(quotingPostUri, quotedPostUri, detach).fold(
                onSuccess = {
                    PostActionFeedback.Success(
                        if (detach) "Quote detached" else "Quote re-attached",
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "toggleQuoteDetach failed for %s", quotingPostUri)
                    PostActionFeedback.Error(
                        e.message ?: if (detach) "Failed to detach quote" else "Failed to re-attach quote",
                    )
                },
            )
        }

        suspend fun setPinnedPost(
            postUri: String,
            postCid: String,
            pin: Boolean,
        ): PostActionFeedback {
            return profileRepository.setPinnedPost(postUri, postCid, pin).fold(
                onSuccess = {
                    postShadowManager.update(postUri) { it.copy(pinned = pin) }
                    PostActionFeedback.Success(
                        if (pin) "Pinned to profile" else "Unpinned from profile",
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "setPinnedPost failed for %s", postUri)
                    PostActionFeedback.Error(
                        e.message ?: if (pin) "Failed to pin post" else "Failed to unpin post",
                    )
                },
            )
        }

        suspend fun deletePost(
            uri: String,
            onDeleted: () -> Unit = {},
        ): PostActionFeedback {
            return postInteractionService.deletePost(uri).fold(
                onSuccess = {
                    onDeleted()
                    PostActionFeedback.Success("Post deleted")
                },
                onFailure = { e ->
                    Timber.e(e, "deletePost failed for %s", uri)
                    PostActionFeedback.Error(e.message ?: "Failed to delete post")
                },
            )
        }

        suspend fun toggleMuteAuthor(
            did: String,
            currentlyMuted: Boolean,
        ): PostActionFeedback {
            return if (currentlyMuted) {
                profileRepository.unmuteUser(did).fold(
                    onSuccess = {
                        profileShadowManager.update(did) { it.copy(muted = false) }
                        PostActionFeedback.Success("Account unmuted")
                    },
                    onFailure = { e ->
                        Timber.e(e, "unmuteUser failed for %s", did)
                        PostActionFeedback.Error(e.message ?: "Failed to unmute account")
                    },
                )
            } else {
                profileRepository.muteUser(did).fold(
                    onSuccess = {
                        profileShadowManager.update(did) { it.copy(muted = true) }
                        PostActionFeedback.Success("Account muted")
                    },
                    onFailure = { e ->
                        Timber.e(e, "muteUser failed for %s", did)
                        PostActionFeedback.Error(e.message ?: "Failed to mute account")
                    },
                )
            }
        }

        suspend fun blockAuthor(did: String): PostActionFeedback {
            return if (this::blockCoordinator.isInitialized) {
                runCatching {
                    val outcome = blockCoordinator.block(did)
                    val blockUri =
                        profileRepository
                            .getProfile(did)
                            .getOrNull()
                            ?.viewer
                            ?.blocking ?: "blocked"
                    profileShadowManager.update(did) { it.copy(blockingUri = ShadowUri.Set(blockUri)) }
                    outcome
                }.fold(
                    onSuccess = { outcome ->
                        if (outcome.hasPendingOrFailedLeaves) {
                            PostActionFeedback.Error(outcome.summaryMessage())
                        } else {
                            PostActionFeedback.Success(outcome.summaryMessage())
                        }
                    },
                    onFailure = { e ->
                        Timber.e(e, "blockAuthor failed for %s", did)
                        PostActionFeedback.Error(e.message ?: "Failed to block account")
                    },
                )
            } else {
                profileRepository.blockUser(did).fold(
                    onSuccess = { blockUri ->
                        profileShadowManager.update(did) { it.copy(blockingUri = ShadowUri.Set(blockUri)) }
                        PostActionFeedback.Success("Account blocked")
                    },
                    onFailure = { e ->
                        Timber.e(e, "blockUser failed for %s", did)
                        PostActionFeedback.Error(e.message ?: "Failed to block account")
                    },
                )
            }
        }

        suspend fun toggleThreadMute(
            rootUri: String,
            currentMuted: Boolean,
            rawPostView: blue.catbird.petrel.generated.AppBskyFeedDefsPostView? = null,
            rawRecord: blue.catbird.petrel.generated.AppBskyFeedPost? = null,
        ): PostActionFeedback {
            val result =
                if (rawPostView != null) {
                    threadMuteRepository.toggleThreadMute(rawPostView, rawRecord)
                } else {
                    threadMuteRepository.toggleThreadMute(rootUri, currentMuted)
                }
            return result.fold(
                onSuccess = { muted ->
                    PostActionFeedback.Success(
                        if (muted) {
                            "You will no longer receive notifications for this thread"
                        } else {
                            "You will now receive notifications for this thread"
                        },
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "toggleThreadMute failed for %s", rootUri)
                    PostActionFeedback.Error(e.message ?: "Failed to update thread mute")
                },
            )
        }

        suspend fun sendPostToMlsChat(
            conversationId: String,
            shareUrl: String,
        ): PostActionFeedback {
            return runCatching {
                mlsMessageProcessor.sendMessage(conversationId = conversationId, text = shareUrl)
            }.fold(
                onSuccess = { PostActionFeedback.Success("Sent to chat") },
                onFailure = { e ->
                    Timber.e(e, "sendPostToMlsChat failed for convo %s", conversationId)
                    PostActionFeedback.Error(e.message ?: "Failed to send to chat")
                },
            )
        }
    }

suspend fun PostActionCoordinator.sendLinkToMlsChat(
    conversationId: String,
    shareUrl: String,
): PostActionFeedback = sendPostToMlsChat(conversationId = conversationId, shareUrl = shareUrl)
