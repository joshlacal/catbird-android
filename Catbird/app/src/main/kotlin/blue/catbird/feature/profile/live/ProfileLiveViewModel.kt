package blue.catbird.feature.profile.live

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.petrel.identity.IdentityException
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.IOException
import javax.inject.Inject

internal enum class ProfileLiveSheet { Editor, Videos }

internal data class LiveEditorState(
    val previous: OwnLiveStatus? = null,
    val presentation: String? = null,
    val loading: Boolean = true,
    val saving: Boolean = false,
    val mustReload: Boolean = false,
    val finished: Boolean = false,
    val error: String? = null,
)

internal data class RecordingListState(
    val rows: List<StreamRecording> = emptyList(),
    val cursor: String? = null,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
internal class ProfileLiveViewModel
    @Inject
    constructor(
        private val status: ProfileLiveRepository,
        private val recordings: StreamplaceRepository,
    ) : ViewModel() {
        private val editor = MutableStateFlow(LiveEditorState())
        val editorState = editor.asStateFlow()
        private val listing = MutableStateFlow(RecordingListState())
        val listState = listing.asStateFlow()
        private var loadStatusJob: Job? = null

        fun loadStatus(
            did: String,
            presentation: String,
            reload: Boolean = false,
        ) {
            if (editor.value.saving || (!reload && editor.value.presentation == presentation)) return
            loadStatusJob?.cancel()
            editor.value = LiveEditorState(presentation = presentation)
            loadStatusJob =
                viewModelScope.launch {
                    val result = request { status.load(did) }
                    val failure = result.exceptionOrNull()
                    if (failure != null) {
                        Timber.e(failure, "Failed to load live status for $did")
                    }
                    editor.value =
                        LiveEditorState(
                            previous = result.getOrNull(),
                            presentation = presentation,
                            loading = false,
                            mustReload = result.isFailure,
                            error =
                                failure?.let {
                                    UiErrorMapper
                                        .map(
                                            throwable = it,
                                            fallbackTitle = "Couldn't read live status",
                                            fallbackMessage = "We couldn't read your live status right now. Please try again.",
                                        ).message
                                },
                        )
                }
        }

        fun publish(
            did: String,
            url: String,
            duration: Int,
        ) = change { previous -> status.publish(did, previous, url.trim(), duration) }

        fun stop(did: String) = change { previous -> status.stop(did, requireNotNull(previous)) }

        private fun change(operation: suspend (OwnLiveStatus?) -> Unit) {
            val current = editor.value
            val isBusy = current.loading || current.saving
            if (isBusy || current.mustReload || current.finished) return
            editor.value = current.copy(saving = true, error = null)
            viewModelScope.launch {
                val failure = request { operation(current.previous) }.exceptionOrNull()
                editor.value =
                    if (failure == null) {
                        current.copy(loading = false, saving = false, finished = true, error = null)
                    } else {
                        Timber.e(failure, "Failed to update live status")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = failure,
                                fallbackTitle = "Couldn't update live status",
                                fallbackMessage = "We couldn't update your live status right now. Please try again.",
                            )
                        current.copy(mustReload = failure is LiveStatusChanged, error = mapped.message)
                    }
            }
        }

        fun loadRecordings(
            did: String,
            refresh: Boolean = false,
        ) {
            val current = listing.value
            val endReached = current.loaded && current.cursor == null
            if (current.loading || (!refresh && endReached)) return
            val cursor = if (refresh) null else current.cursor
            listing.value = current.copy(loading = true, error = null)
            viewModelScope.launch {
                val result = request { recordings.page(did, cursor) }
                val page = result.getOrNull()
                listing.value =
                    if (page != null) {
                        val rows = if (cursor == null) page.rows else (current.rows + page.rows).distinctBy { it.uri }
                        RecordingListState(rows = rows, cursor = page.cursor, loaded = true)
                    } else {
                        current.copy(loading = false, error = "Couldn't load Streamplace videos. Check your connection and try again.")
                    }
            }
        }

        private suspend fun <T> request(operation: suspend () -> T): Result<T> =
            try {
                Result.success(withContext(Dispatchers.IO) { operation() })
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: IllegalStateException) {
                Result.failure(failure)
            } catch (failure: IllegalArgumentException) {
                Result.failure(failure)
            } catch (failure: IOException) {
                Result.failure(failure)
            } catch (failure: IdentityException) {
                Result.failure(failure)
            }
    }
