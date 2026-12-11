package blue.catbird.feature.circles.ui

import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.feature.circles.data.CircleAccessRequiredException
import blue.catbird.feature.circles.data.CircleAvailability
import blue.catbird.feature.circles.data.CircleImage
import blue.catbird.feature.circles.data.CircleInfo
import blue.catbird.feature.circles.data.CirclePostItem
import blue.catbird.feature.circles.data.CircleReadRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

internal enum class CircleLikeStatus { Pending, Failed }

internal data class CirclesState(
    val ownerDid: String? = null,
    val circles: List<CircleInfo> = emptyList(),
    val posts: List<CirclePostItem> = emptyList(),
    val loading: Boolean = true,
    val failed: Boolean = false,
    val availability: CircleAvailability? = null,
    val nextCursor: String? = null,
    val likes: Map<String, CircleLikeStatus> = emptyMap(),
) {
    val writing: Boolean get() = CircleLikeStatus.Pending in likes.values
}

@HiltViewModel
internal class CirclesViewModel
    @Inject
    constructor(
        private val repository: CircleReadRepository,
        private val auth: AuthRepository,
        handle: SavedStateHandle,
    ) : ViewModel() {
        private val space = handle.get<String>("space")
        private val uri = handle.get<String>("postUri")
        private val _state = MutableStateFlow(CirclesState())
        val state = _state.asStateFlow()
        private var request: Job? = null
        private val writes = SupervisorJob(viewModelScope.coroutineContext[Job])
        private val fetchedCursors = mutableSetOf<String>()

        init {
            viewModelScope.launch {
                auth.authState.map { (it as? AuthState.Authenticated)?.did }.distinctUntilChanged().collect {
                    refresh()
                }
            }
        }

        fun refresh() {
            request?.cancel()
            writes.cancelChildren()
            fetchedCursors.clear()
            val did = (auth.authState.value as? AuthState.Authenticated)?.did
            _state.value = CirclesState(ownerDid = did, loading = did != null)
            if (did != null) load(did, null)
        }

        fun nextPage() {
            val did = (auth.authState.value as? AuthState.Authenticated)?.did ?: return
            val cursor = state.value.nextCursor ?: return
            if (state.value.ownerDid == did && !state.value.loading && !state.value.writing) load(did, cursor)
        }

        fun toggleLike(uri: String) {
            val snapshot = state.value
            val did = snapshot.ownerDid
            val item = snapshot.posts.firstOrNull { it.uri == uri && it.canLike }
            val canToggle =
                if (did != null && item != null && !snapshot.loading) {
                    snapshot.likes[uri] != CircleLikeStatus.Pending && isCurrent(did)
                } else {
                    false
                }
            if (!canToggle) return
            val ownerDid = requireNotNull(did)
            val targetItem = requireNotNull(item)
            _state.value = snapshot.copy(likes = snapshot.likes + (uri to CircleLikeStatus.Pending))
            viewModelScope.launch(writes) {
                try {
                    val updated = repository.setLiked(ownerDid, targetItem, !requireNotNull(targetItem.post).isLiked)
                    currentCoroutineContext().ensureActive()
                    if (isCurrent(ownerDid)) {
                        val current = state.value
                        _state.value =
                            current.copy(
                                posts = current.posts.map { if (it.uri == uri) updated else it },
                                likes = current.likes - uri,
                            )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: CircleAccessRequiredException) {
                    accessRequired(ownerDid)
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    if (isCurrent(ownerDid)) _state.value = state.value.copy(likes = state.value.likes + (uri to CircleLikeStatus.Failed))
                }
            }
        }

        private fun isCurrent(did: String) = (auth.authState.value as? AuthState.Authenticated)?.did == did

        private suspend fun accessRequired(did: String) {
            currentCoroutineContext().ensureActive()
            if (isCurrent(did)) {
                _state.value = CirclesState(ownerDid = did, loading = false, availability = CircleAvailability.AccessRequired)
                writes.cancelChildren()
            }
        }

        suspend fun loadImage(image: CircleImage): Bitmap {
            val did = requireNotNull(state.value.ownerDid)
            check((auth.authState.value as? AuthState.Authenticated)?.did == did)
            val bitmap = repository.image(did, image)
            check((auth.authState.value as? AuthState.Authenticated)?.did == did)
            return bitmap
        }

        private fun load(
            did: String,
            cursor: String?,
        ) {
            _state.value = state.value.copy(loading = true, failed = false)
            request =
                viewModelScope.launch {
                    try {
                        val availability = if (cursor == null) repository.capabilities(did) else CircleAvailability.Available
                        val previous = state.value
                        val next =
                            when {
                                availability != CircleAvailability.Available ->
                                    CirclesState(ownerDid = did, availability = availability)
                                space == null -> {
                                    val page = repository.list(did, cursor)
                                    previous.copy(
                                        circles = (previous.circles + page.items).distinctBy { it.space },
                                        nextCursor = page.cursor,
                                    )
                                }
                                uri == null -> {
                                    val page = repository.feed(did, space, cursor)
                                    previous.copy(posts = (previous.posts + page.items).distinctBy { it.uri }, nextCursor = page.cursor)
                                }
                                else -> previous.copy(posts = repository.thread(did, space, uri).distinctBy { it.uri })
                            }
                        currentCoroutineContext().ensureActive()
                        if ((auth.authState.value as? AuthState.Authenticated)?.did != did) return@launch
                        if (cursor != null) fetchedCursors += cursor
                        _state.value =
                            next.copy(
                                loading = false,
                                availability = availability,
                                nextCursor = next.nextCursor?.takeUnless { it.isBlank() || it in fetchedCursors },
                            )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: CircleAccessRequiredException) {
                        accessRequired(did)
                    } catch (_: Exception) {
                        currentCoroutineContext().ensureActive()
                        if ((auth.authState.value as? AuthState.Authenticated)?.did == did) {
                            _state.value = state.value.copy(loading = false, failed = true)
                        }
                    }
                }
        }
    }
