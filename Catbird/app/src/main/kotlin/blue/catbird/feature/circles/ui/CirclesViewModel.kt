package blue.catbird.feature.circles.ui

import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.ReportSubject
import blue.catbird.feature.circles.data.CircleAccessRequiredException
import blue.catbird.feature.circles.data.CircleAvailability
import blue.catbird.feature.circles.data.CircleEligibilityStatus
import blue.catbird.feature.circles.data.CircleImage
import blue.catbird.feature.circles.data.CircleInfo
import blue.catbird.feature.circles.data.CircleMemberProfile
import blue.catbird.feature.circles.data.CirclePendingAttachment
import blue.catbird.feature.circles.data.CirclePostItem
import blue.catbird.feature.circles.data.CircleReadRepository
import blue.catbird.feature.circles.data.CircleReportReason
import blue.catbird.feature.circles.data.CircleWriteRepository
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.core.types.SpaceRef
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import timber.log.Timber
import javax.inject.Inject

internal enum class CircleLikeStatus { Pending, Failed }

internal data class CirclesState(
    val ownerDid: String? = null,
    val activeSpace: String? = null,
    val activePostUri: String? = null,
    val activeCircle: CircleInfo? = null,
    val circles: List<CircleInfo> = emptyList(),
    val posts: List<CirclePostItem> = emptyList(),
    val members: List<CircleMemberProfile> = emptyList(),
    val candidateResults: List<CircleMemberProfile> = emptyList(),
    val searchingCandidates: Boolean = false,
    val verifyingCandidateDids: Set<String> = emptySet(),
    val loading: Boolean = true,
    val failed: Boolean = false,
    val availability: CircleAvailability? = null,
    val supportsImages: Boolean = false,
    val supportsEncryptedPosts: Boolean = true,
    val mlsEncryptionReady: Boolean = false,
    val nextCursor: String? = null,
    val likes: Map<String, CircleLikeStatus> = emptyMap(),
    val busyAction: Boolean = false,
    val pendingAuthUrl: String? = null,
    val statusMessage: String? = null,
    val actionError: String? = null,
    val mutedDids: Set<String> = emptySet(),
    val blockedDids: Set<String> = emptySet(),
    val rosterNeedsConfirmation: Boolean = false,
    val unexpectedMemberDids: Set<String> = emptySet(),
) {
    val writing: Boolean get() = busyAction || CircleLikeStatus.Pending in likes.values
    val isCircleOwner: Boolean
        get() {
            val viewer = ownerDid ?: return false
            val circleOwner =
                activeCircle?.ownerDid?.takeIf { it.isNotBlank() }
                    ?: activeSpace?.let { runCatching { SpaceRef.parse(it).spaceDID }.getOrNull() }
                    ?: return false
            return MlsSdkManager.canonicalDidEquals(viewer, circleOwner)
        }
}

@HiltViewModel
internal class CirclesViewModel
    @Inject
    constructor(
        internal val repository: CircleReadRepository,
        internal val auth: AuthRepository,
        handle: SavedStateHandle,
        internal val writeRepository: CircleWriteRepository? = null,
        internal val moderationRepository: ModerationRepository? = null,
        internal val blockCoordinator: MLSBlockCoordinator? = null,
        internal val mlsSdkManager: MlsSdkManager? = null,
    ) : ViewModel() {
        constructor(
            repository: CircleReadRepository,
            auth: AuthRepository,
            handle: SavedStateHandle,
        ) : this(repository, auth, handle, null, null, null, null)

        internal val space = handle.get<String>("space")
        internal val uri = handle.get<String>("postUri")
        internal val mutableState = MutableStateFlow(CirclesState(activeSpace = space, activePostUri = uri))
        val state = mutableState.asStateFlow()
        internal var request: Job? = null
        internal var searchJob: Job? = null
        internal var searchGeneration: Long = 0L
        internal val verifyJobs = mutableMapOf<String, Job>()
        private var lastAccountDid: String? = null
        internal val writes = SupervisorJob(viewModelScope.coroutineContext[Job])
        internal val fetchedCursors = mutableSetOf<String>()
        val verifyCandidate: (CircleMemberProfile, (CircleMemberProfile) -> Unit) -> Unit = { candidate, onVerified ->
            CircleCandidateSearchOps.verifyCandidate(this, candidate, onVerified)
        }

        init {
            viewModelScope.launch {
                auth.authState.map { (it as? AuthState.Authenticated)?.did }.distinctUntilChanged().collect {
                    refresh()
                }
            }
            val upgradeFlow = runCatching { auth.scopeUpgradeVersion }.getOrNull()
            if (upgradeFlow != null) {
                viewModelScope.launch {
                    upgradeFlow.drop(1).collect { refresh() }
                }
            }
        }

        fun refresh() {
            request?.cancel()
            searchJob?.cancel()
            searchGeneration += 1L
            verifyJobs.values.forEach { it.cancel() }
            verifyJobs.clear()
            writes.cancelChildren()
            fetchedCursors.clear()
            runCatching { repository.invalidateCapabilities() }
            val did = (auth.authState.value as? AuthState.Authenticated)?.did
            val canonicalDid = did?.let { MlsSdkManager.stripDidFragment(it) }
            if (lastAccountDid != null && lastAccountDid != canonicalDid) {
                writeRepository?.caches?.clear()
            }
            lastAccountDid = canonicalDid
            val mlsReady = did != null && mlsSdkManager?.activeCircleClient(did) != null
            mutableState.value =
                CirclesState(
                    ownerDid = did,
                    activeSpace = space,
                    activePostUri = uri,
                    loading = did != null,
                    mlsEncryptionReady = mlsReady,
                )
            if (did != null) CircleViewModelOps.launchLoad(this, did, null)
        }

        fun nextPage() {
            val did = (auth.authState.value as? AuthState.Authenticated)?.did ?: return
            val cursor = state.value.nextCursor ?: return
            if (state.value.ownerDid == did && !state.value.loading && !state.value.writing) {
                CircleViewModelOps.launchLoad(this, did, cursor)
            }
        }

        fun toggleLike(uri: String) {
            val snapshot = state.value
            val did = snapshot.ownerDid
            val item = snapshot.posts.firstOrNull { it.uri == uri && it.canLike }
            val canToggle =
                did != null &&
                    item != null &&
                    !snapshot.loading &&
                    snapshot.likes[uri] != CircleLikeStatus.Pending &&
                    CircleViewModelOps.isCurrent(this, did)
            if (!canToggle) return
            val ownerDid = requireNotNull(did)
            val targetItem = requireNotNull(item)
            mutableState.value = snapshot.copy(likes = snapshot.likes + (uri to CircleLikeStatus.Pending))
            viewModelScope.launch(writes) {
                CircleViewModelOps.performLikeToggle(this@CirclesViewModel, ownerDid, uri, targetItem)
            }
        }

        fun requestEnableCircles() {
            val did = (auth.authState.value as? AuthState.Authenticated)?.did ?: return
            viewModelScope.launch {
                CircleViewModelOps.startEnableCirclesFlow(this@CirclesViewModel, did)
            }
        }

        fun clearTransientState(
            clearAuthUrl: Boolean = false,
            clearMessages: Boolean = false,
        ) {
            mutableState.update {
                it.copy(
                    pendingAuthUrl = if (clearAuthUrl) null else it.pendingAuthUrl,
                    statusMessage = if (clearMessages) null else it.statusMessage,
                    actionError = if (clearMessages) null else it.actionError,
                )
            }
        }

        fun searchCandidates(
            query: String,
            excludedDids: Set<String> = emptySet(),
            requireEncrypted: Boolean = true,
        ) {
            CircleCandidateSearchOps.launchCandidateSearch(this, query, excludedDids, requireEncrypted)
        }

        fun createCircle(
            name: String,
            description: String?,
            members: List<CircleMemberProfile>,
            expectedEncrypted: Boolean = state.value.mlsEncryptionReady && state.value.supportsEncryptedPosts,
            onCreated: (String) -> Unit,
        ) {
            val writer = writeRepository ?: return
            val did = state.value.ownerDid ?: return
            viewModelScope.launch(writes) {
                mutableState.update { it.copy(busyAction = true, actionError = null) }
                // M19: abort instead of silently falling back to plaintext if encryption availability changed before submit.
                val actualEncrypted = state.value.supportsEncryptedPosts && mlsSdkManager?.activeCircleClient(did) != null
                if (actualEncrypted != expectedEncrypted) {
                    mutableState.update {
                        it.copy(
                            busyAction = false,
                            mlsEncryptionReady = mlsSdkManager?.activeCircleClient(did) != null,
                            actionError = "Encryption status changed before creating this Circle. Please review and try again.",
                        )
                    }
                    return@launch
                }
                val eligibleDids =
                    if (actualEncrypted) members.filter { it.isEncryptedEligible }.map { it.did } else members.map { it.did }
                runCatching {
                    writer.createCircle(did, name, description, eligibleDids, actualEncrypted)
                }.onSuccess { created ->
                    mutableState.update {
                        it.copy(
                            busyAction = false,
                            circles = listOf(created) + it.circles.filterNot { c -> c.space == created.space },
                            statusMessage =
                                if (created.encrypted) {
                                    "Created encrypted Circle \"${created.name}\"."
                                } else {
                                    "Created unencrypted Circle \"${created.name}\"."
                                },
                        )
                    }
                    onCreated(created.space)
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    Timber.e(err, "Failed to create Circle")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = err,
                            fallbackTitle = "Couldn't create Circle",
                            fallbackMessage = "We couldn't create this Circle right now. Please try again.",
                        )
                    mutableState.update { it.copy(busyAction = false, actionError = mapped.message) }
                }
            }
        }

        fun loadMembersAndManage(
            onInvite: List<CircleMemberProfile>? = null,
            removeDid: String? = null,
            confirmApprovedDids: List<String>? = null,
        ) {
            val writer = writeRepository
            val did = state.value.ownerDid
            val circle = if (did != null) CircleViewModelOps.currentCircleInfo(this, did) else null
            if (writer != null && did != null && circle != null) {
                viewModelScope.launch(writes) {
                    CircleViewModelOps.performMemberManagement(
                        vm = this@CirclesViewModel,
                        writer = writer,
                        did = did,
                        circle = circle,
                        onInvite = onInvite,
                        removeDid = removeDid,
                        confirmApprovedDids = confirmApprovedDids,
                    )
                }
            }
        }

        fun publishPost(
            text: String,
            replyTarget: CirclePostItem? = null,
            attachments: List<CirclePendingAttachment> = emptyList(),
            onPublished: () -> Unit = {},
        ) {
            val writer = writeRepository
            val did = state.value.ownerDid
            val circle = if (did != null) CircleViewModelOps.currentCircleInfo(this, did) else null
            if (writer == null || did == null || circle == null) return
            viewModelScope.launch(writes) {
                mutableState.update { it.copy(busyAction = true, actionError = null) }
                val rootPost =
                    state.value.posts
                        .firstOrNull()
                        ?.takeIf { replyTarget != null }
                val parentPost = replyTarget?.post
                runCatching {
                    val prepared = attachments.map { writer.prepareAttachment(it) }
                    writer.publishPost(
                        accountDid = did,
                        circle = circle,
                        text = text,
                        replyParentUri = replyTarget?.uri,
                        replyParentCid = parentPost?.cid,
                        replyRootUri = rootPost?.uri ?: replyTarget?.uri,
                        replyRootCid = rootPost?.post?.cid ?: parentPost?.cid,
                        attachments = prepared,
                    )
                }.onSuccess {
                    val message = if (circle.encrypted) "Posted encrypted message to Circle." else "Posted to Circle."
                    mutableState.update { it.copy(busyAction = false, statusMessage = message) }
                    onPublished()
                    refresh()
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    Timber.e(err, "Failed to publish Circle post")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = err,
                            fallbackTitle = "Couldn't publish post",
                            fallbackMessage = "We couldn't publish your post right now. Please try again.",
                        )
                    mutableState.update { it.copy(busyAction = false, actionError = mapped.message) }
                }
            }
        }

        fun moderateCircleItem(
            item: CirclePostItem?,
            authorDid: String,
            action: CircleModerationAction,
        ) {
            val did = state.value.ownerDid ?: return
            viewModelScope.launch(writes) {
                CircleViewModelOps.performModeration(this@CirclesViewModel, did, item, authorDid, action)
            }
        }

        suspend fun loadImage(image: CircleImage): Bitmap {
            val did = requireNotNull(state.value.ownerDid)
            check((auth.authState.value as? AuthState.Authenticated)?.did == did)
            val bitmap = repository.image(did, image)
            check((auth.authState.value as? AuthState.Authenticated)?.did == did)
            return bitmap
        }
    }

private object CircleCandidateSearchOps {
    private const val SEARCH_DEBOUNCE_MS = 300L
    private const val MAX_CONCURRENT_ELIGIBILITY_CHECKS = 4

    private fun isCurrentSearch(
        vm: CirclesViewModel,
        generation: Long,
        did: String,
    ): Boolean = vm.searchGeneration == generation && CircleViewModelOps.isCurrent(vm, did)

    fun launchCandidateSearch(
        vm: CirclesViewModel,
        query: String,
        excludedDids: Set<String>,
        requireEncrypted: Boolean,
    ) {
        val writer = vm.writeRepository
        val did = vm.state.value.ownerDid
        if (writer == null || did == null) return
        vm.searchJob?.cancel()
        val generation = ++vm.searchGeneration
        if (query.isBlank()) {
            vm.mutableState.update {
                it.copy(candidateResults = emptyList(), searchingCandidates = false, verifyingCandidateDids = emptySet())
            }
        } else {
            vm.searchJob =
                vm.viewModelScope.launch {
                    delay(SEARCH_DEBOUNCE_MS)
                    currentCoroutineContext().ensureActive()
                    if (!isCurrentSearch(vm, generation, did)) return@launch
                    vm.mutableState.update { it.copy(searchingCandidates = true) }
                    val raw =
                        runCatching { writer.searchCandidates(did, query, excludedDids) }
                            .onFailure { if (it is CancellationException) throw it }
                            .getOrDefault(emptyList())
                    currentCoroutineContext().ensureActive()
                    if (!isCurrentSearch(vm, generation, did)) return@launch
                    if (!requireEncrypted) {
                        vm.mutableState.update { it.copy(candidateResults = raw, searchingCandidates = false) }
                    } else {
                        val pending =
                            raw.map {
                                it.copy(eligibilityStatus = CircleEligibilityStatus.Checking, eligibilityNote = null)
                            }
                        vm.mutableState.update { it.copy(candidateResults = pending, searchingCandidates = false) }
                        runBoundedEligibilityChecks(vm, writer, did, generation, pending)
                    }
                }
        }
    }

    private suspend fun runBoundedEligibilityChecks(
        vm: CirclesViewModel,
        writer: CircleWriteRepository,
        did: String,
        generation: Long,
        candidates: List<CircleMemberProfile>,
    ) {
        val semaphore = Semaphore(MAX_CONCURRENT_ELIGIBILITY_CHECKS)
        coroutineScope {
            candidates.forEach { candidate ->
                launch {
                    semaphore.withPermit {
                        currentCoroutineContext().ensureActive()
                        val checked =
                            runCatching { writer.checkPeerEligibility(did, candidate, verifyKeyWrap = false) }
                                .onFailure { if (it is CancellationException) throw it }
                                .getOrElse {
                                    candidate.copy(
                                        hasChatDevice = false,
                                        hasLabyrinthKeys = false,
                                        eligibilityNote = "Could not verify encrypted keys on their server.",
                                        eligibilityStatus = CircleEligibilityStatus.Ineligible,
                                    )
                                }
                        currentCoroutineContext().ensureActive()
                        if (isCurrentSearch(vm, generation, did)) {
                            vm.mutableState.update { cur ->
                                cur.copy(
                                    candidateResults =
                                        cur.candidateResults.map { existing ->
                                            if (existing.did == checked.did) checked else existing
                                        },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    fun verifyCandidate(
        vm: CirclesViewModel,
        candidate: CircleMemberProfile,
        onVerified: (CircleMemberProfile) -> Unit,
    ) {
        val writer = vm.writeRepository
        val did = vm.state.value.ownerDid
        if (writer == null || did == null) return
        val canVerify = candidate.isEncryptedSelectable && candidate.did !in vm.state.value.verifyingCandidateDids
        if (!canVerify) return
        val generation = vm.searchGeneration
        vm.verifyJobs.remove(candidate.did)?.cancel()
        vm.mutableState.update { it.copy(verifyingCandidateDids = it.verifyingCandidateDids + candidate.did) }
        val job =
            vm.viewModelScope.launch(start = CoroutineStart.LAZY) {
                try {
                    currentCoroutineContext().ensureActive()
                    val verified =
                        runCatching { writer.checkPeerEligibility(did, candidate, verifyKeyWrap = true) }
                            .onFailure { if (it is CancellationException) throw it }
                            .getOrElse {
                                candidate.copy(
                                    eligibilityStatus = CircleEligibilityStatus.Ineligible,
                                    eligibilityNote = "Could not verify encrypted keys on their server.",
                                )
                            }
                    currentCoroutineContext().ensureActive()
                    if (isCurrentSearch(vm, generation, did)) {
                        vm.mutableState.update { cur ->
                            cur.copy(
                                verifyingCandidateDids = cur.verifyingCandidateDids - candidate.did,
                                candidateResults =
                                    cur.candidateResults.map { existing ->
                                        if (existing.did == verified.did) verified else existing
                                    },
                            )
                        }
                        if (verified.isEncryptedEligible) {
                            onVerified(verified)
                        }
                    }
                } finally {
                    val currentJob = currentCoroutineContext()[Job]
                    if (vm.verifyJobs[candidate.did] === currentJob) {
                        vm.verifyJobs.remove(candidate.did)
                        vm.mutableState.update { cur ->
                            cur.copy(verifyingCandidateDids = cur.verifyingCandidateDids - candidate.did)
                        }
                    }
                }
            }
        vm.verifyJobs[candidate.did] = job
        job.start()
    }
}

private object CircleViewModelOps {
    fun isCurrent(
        vm: CirclesViewModel,
        did: String,
    ): Boolean = (vm.auth.authState.value as? AuthState.Authenticated)?.did == did

    fun currentCircleInfo(
        vm: CirclesViewModel,
        accountDid: String,
    ): CircleInfo? =
        vm.state.value.activeCircle
            ?: vm.space?.let { targetSpace ->
                val ref = runCatching { SpaceRef.parse(targetSpace) }.getOrNull()
                CircleInfo(
                    space = targetSpace,
                    name = ref?.skey ?: "Circle",
                    encrypted = ref?.spaceType == "blue.catbird.circle.encrypted",
                    ownerDid = ref?.spaceDID ?: accountDid,
                )
            }

    suspend fun performLikeToggle(
        vm: CirclesViewModel,
        ownerDid: String,
        uri: String,
        targetItem: CirclePostItem,
    ) {
        try {
            val updated = vm.repository.setLiked(ownerDid, targetItem, !requireNotNull(targetItem.post).isLiked)
            currentCoroutineContext().ensureActive()
            if (isCurrent(vm, ownerDid)) {
                vm.mutableState.update { cur ->
                    cur.copy(
                        posts = cur.posts.map { if (it.uri == uri) updated else it },
                        likes = cur.likes - uri,
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (denied: CircleAccessRequiredException) {
            handleAccessRequired(vm, ownerDid, denied)
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            if (isCurrent(vm, ownerDid)) {
                vm.mutableState.update { it.copy(likes = it.likes + (uri to CircleLikeStatus.Failed)) }
            }
        }
    }

    suspend fun startEnableCirclesFlow(
        vm: CirclesViewModel,
        did: String,
    ) {
        vm.mutableState.update { it.copy(busyAction = true, actionError = null) }
        val requiredScopes =
            buildList {
                add(MlsSdkManager.CIRCLE_SPACE_SCOPE)
                add(MlsSdkManager.CIRCLE_ENCRYPTED_SPACE_SCOPE)
                addAll(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES)
            }
        val hasScopes = runCatching { vm.auth.hasGatewayScopes(requiredScopes, did) }.getOrDefault(false)
        if (!hasScopes) {
            vm.auth
                .beginGatewayScopeUpgrade(requiredScopes)
                .onSuccess { url ->
                    vm.mutableState.update { it.copy(busyAction = false, pendingAuthUrl = url) }
                }.onFailure { err ->
                    Timber.e(err, "Failed to start Circle permission upgrade")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = err,
                            fallbackTitle = "Couldn't start permission upgrade",
                            fallbackMessage = "We couldn't start the Circle permission upgrade right now. Please try again.",
                        )
                    vm.mutableState.update {
                        it.copy(busyAction = false, actionError = mapped.message)
                    }
                }
        } else {
            vm.mutableState.update { it.copy(busyAction = false, pendingAuthUrl = vm.auth.beginCircleAppViewAuthorization(did)) }
        }
    }

    suspend fun performMemberManagement(
        vm: CirclesViewModel,
        writer: CircleWriteRepository,
        did: String,
        circle: CircleInfo,
        onInvite: List<CircleMemberProfile>?,
        removeDid: String?,
        confirmApprovedDids: List<String>? = null,
    ) {
        vm.mutableState.update { it.copy(busyAction = true, actionError = null) }
        runCatching {
            when {
                confirmApprovedDids != null -> writer.confirmApprovedRoster(did, circle, confirmApprovedDids)
                onInvite != null -> {
                    val eligible = if (circle.encrypted) onInvite.filter { it.isEncryptedEligible } else onInvite
                    writer.inviteMembers(did, circle, eligible.map { it.did })
                }
                removeDid != null -> writer.removeMember(did, circle, removeDid)
                else -> circle
            }
            val comparison = runCatching { writer.compareRoster(did, circle) }.getOrNull()
            comparison to writer.listMembers(did, circle)
        }.onSuccess { (comparison, members) ->
            vm.mutableState.update {
                it.copy(
                    busyAction = false,
                    members = members,
                    rosterNeedsConfirmation = comparison?.needsConfirmation == true,
                    unexpectedMemberDids = comparison?.unexpectedPdsDids.orEmpty().toSet(),
                    statusMessage =
                        when {
                            confirmApprovedDids != null -> "Confirmed Circle member list on this device."
                            onInvite != null ->
                                if (circle.encrypted) {
                                    "Invited member(s) and wrapped Circle keys."
                                } else {
                                    "Invited member(s) to Circle."
                                }
                            removeDid != null ->
                                if (circle.encrypted) {
                                    "Removed member and rotated Circle encryption key."
                                } else {
                                    "Removed member from Circle."
                                }
                            else -> it.statusMessage
                        },
                )
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
            Timber.e(err, "Failed to update Circle members")
            val mapped =
                UiErrorMapper.map(
                    throwable = err,
                    fallbackTitle = "Couldn't update members",
                    fallbackMessage = "We couldn't update Circle members right now. Please try again.",
                )
            vm.mutableState.update { it.copy(busyAction = false, actionError = mapped.message) }
        }
    }

    suspend fun performModeration(
        vm: CirclesViewModel,
        accountDid: String,
        item: CirclePostItem?,
        authorDid: String,
        action: CircleModerationAction,
    ) {
        val circleSpace =
            vm.space ?: vm.state.value.activeCircle
                ?.space
                .orEmpty()
        vm.mutableState.update { it.copy(busyAction = true, actionError = null) }
        runCatching {
            executeModerationAction(vm, accountDid, circleSpace, item, authorDid, action)
        }.onSuccess { message ->
            vm.mutableState.update { cur ->
                val hideAuthor = action is CircleModerationAction.Block || action is CircleModerationAction.Mute
                val hidePost = action is CircleModerationAction.DeleteOwnPost
                cur.copy(
                    busyAction = false,
                    statusMessage = message,
                    mutedDids = if (action is CircleModerationAction.Mute) cur.mutedDids + authorDid else cur.mutedDids,
                    blockedDids = if (action is CircleModerationAction.Block) cur.blockedDids + authorDid else cur.blockedDids,
                    posts =
                        cur.posts.filterNot { p ->
                            (hidePost && p.uri == item?.uri) || (hideAuthor && p.post?.author?.did == authorDid)
                        },
                )
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
            Timber.e(err, "Circle moderation action failed")
            val mapped =
                UiErrorMapper.map(
                    throwable = err,
                    fallbackTitle = "Moderation action failed",
                    fallbackMessage = "We couldn't complete that action right now. Please try again.",
                )
            vm.mutableState.update { it.copy(busyAction = false, actionError = mapped.message) }
        }
    }

    private suspend fun executeModerationAction(
        vm: CirclesViewModel,
        accountDid: String,
        circleSpace: String,
        item: CirclePostItem?,
        authorDid: String,
        action: CircleModerationAction,
    ): String =
        when (action) {
            is CircleModerationAction.DeleteOwnPost -> {
                val circle = checkNotNull(currentCircleInfo(vm, accountDid))
                checkNotNull(vm.writeRepository).deletePost(accountDid, circle, checkNotNull(item).uri)
                "Deleted Circle post."
            }
            is CircleModerationAction.Mute -> {
                checkNotNull(vm.moderationRepository).muteActor(authorDid).getOrThrow()
                "Muted account."
            }
            is CircleModerationAction.Block -> {
                val coordinator = vm.blockCoordinator
                if (coordinator != null) {
                    coordinator.block(authorDid)
                } else {
                    checkNotNull(vm.moderationRepository).blockActor(authorDid).getOrThrow()
                }
                "Blocked account and left shared encrypted chats."
            }
            is CircleModerationAction.Report -> {
                val subject =
                    if (item?.post != null && !action.reportMemberOnly) {
                        ReportSubject.Post(uri = item.uri, cid = item.post.cid)
                    } else {
                        ReportSubject.Account(did = authorDid)
                    }
                checkNotNull(vm.moderationRepository)
                    .createReport(
                        reasonType = action.reason.atprotoReasonType,
                        subject = subject,
                        reason = ModerationRepository.catbirdCircleReportReason(circleSpace),
                        labelerDid = ModerationRepository.CATBIRD_FIRST_PARTY_LABELER_DID,
                    ).getOrThrow()
                "Report sent to Catbird moderation."
            }
        }

    fun launchLoad(
        vm: CirclesViewModel,
        did: String,
        cursor: String?,
    ) {
        vm.mutableState.update { it.copy(loading = true, failed = false) }
        vm.request =
            vm.viewModelScope.launch {
                try {
                    val caps = resolveCapabilities(vm, did, cursor)
                    val next = loadPage(vm, did, cursor, caps, vm.state.value)
                    currentCoroutineContext().ensureActive()
                    if (!isCurrent(vm, did)) return@launch
                    if (cursor != null) vm.fetchedCursors += cursor
                    vm.mutableState.value =
                        next.copy(
                            loading = false,
                            availability = caps.first,
                            supportsImages = caps.second,
                            supportsEncryptedPosts = caps.third,
                            mlsEncryptionReady = vm.mlsSdkManager?.activeCircleClient(did) != null,
                            nextCursor = next.nextCursor?.takeUnless { it.isBlank() || it in vm.fetchedCursors },
                        )
                } catch (e: CancellationException) {
                    throw e
                } catch (denied: CircleAccessRequiredException) {
                    handleAccessRequired(vm, did, denied)
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    if (isCurrent(vm, did)) {
                        vm.mutableState.update { it.copy(loading = false, failed = true) }
                    }
                }
            }
    }

    private suspend fun resolveCapabilities(
        vm: CirclesViewModel,
        did: String,
        cursor: String?,
    ): Triple<CircleAvailability, Boolean, Boolean> {
        if (cursor != null) {
            return Triple(CircleAvailability.Available, vm.state.value.supportsImages, vm.state.value.supportsEncryptedPosts)
        }
        val detail = runCatching { vm.repository.capabilitiesDetail(did) }.getOrNull()
        return if (detail != null) {
            Triple(detail.availability, detail.supportsImages, detail.supportsEncryptedPosts)
        } else {
            Triple(vm.repository.capabilities(did), false, true)
        }
    }

    private suspend fun loadPage(
        vm: CirclesViewModel,
        did: String,
        cursor: String?,
        caps: Triple<CircleAvailability, Boolean, Boolean>,
        previous: CirclesState,
    ): CirclesState =
        when {
            caps.first != CircleAvailability.Available ->
                CirclesState(ownerDid = did, activeSpace = vm.space, activePostUri = vm.uri, availability = caps.first)
            vm.space == null -> {
                val page = vm.repository.list(did, cursor)
                previous.copy(
                    circles = (previous.circles + page.items).distinctBy { it.space },
                    nextCursor = page.cursor,
                )
            }
            vm.uri == null -> {
                val page = vm.repository.feed(did, vm.space, cursor)
                val listed =
                    runCatching {
                        vm.repository
                            .list(did, null)
                            .items
                            .firstOrNull { it.space == vm.space }
                    }.getOrNull()
                previous.copy(
                    activeCircle = previous.activeCircle ?: listed ?: currentCircleInfo(vm, did),
                    posts = (previous.posts + page.items).distinctBy { it.uri },
                    nextCursor = page.cursor,
                )
            }
            else -> {
                val listed =
                    runCatching {
                        vm.repository
                            .list(did, null)
                            .items
                            .firstOrNull { it.space == vm.space }
                    }.getOrNull()
                previous.copy(
                    activeCircle = previous.activeCircle ?: listed ?: currentCircleInfo(vm, did),
                    posts = vm.repository.thread(did, vm.space, vm.uri).distinctBy { it.uri },
                )
            }
        }

    private suspend fun handleAccessRequired(
        vm: CirclesViewModel,
        did: String,
        denied: CircleAccessRequiredException,
    ) {
        currentCoroutineContext().ensureActive()
        if (isCurrent(vm, did)) {
            val mapped =
                when {
                    denied.statusCode == 401 ->
                        if (vm.space == null) CircleAvailability.AccessRequired else CircleAvailability.SessionExpired
                    vm.space != null && denied.errorCode == "SpaceAccessDenied" -> CircleAvailability.Removed
                    else -> CircleAvailability.AccessRequired
                }
            vm.mutableState.value =
                CirclesState(
                    ownerDid = did,
                    activeSpace = vm.space,
                    activePostUri = vm.uri,
                    loading = false,
                    availability = mapped,
                )
            vm.writes.cancelChildren()
        }
    }
}

internal sealed interface CircleModerationAction {
    data object DeleteOwnPost : CircleModerationAction

    data object Mute : CircleModerationAction

    data object Block : CircleModerationAction

    data class Report(
        val reason: CircleReportReason,
        val reportMemberOnly: Boolean = false,
    ) : CircleModerationAction
}
