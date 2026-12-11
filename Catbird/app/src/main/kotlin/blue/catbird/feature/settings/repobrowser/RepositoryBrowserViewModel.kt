package blue.catbird.feature.settings.repobrowser

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

internal sealed interface ArchiveLoad {
    data object Empty : ArchiveLoad

    data object Loading : ArchiveLoad

    data object Failed : ArchiveLoad

    data class Ready(
        val archive: RepositoryArchive,
    ) : ArchiveLoad
}

internal data class ArchiveBrowserState(
    val load: ArchiveLoad = ArchiveLoad.Empty,
    val filter: ArchiveFilter = ArchiveFilter(),
    val records: List<ArchiveRecord> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RepositoryBrowserViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val saved: SavedStateHandle,
    ) : ViewModel() {
        private val load = MutableStateFlow<ArchiveLoad>(ArchiveLoad.Empty)
        private val options = MutableStateFlow(ArchiveFilter())
        internal val filter = options.asStateFlow()

        internal fun editFilter(value: ArchiveFilter) {
            options.value = value
        }

        private var reading: Job? = null
        internal val maxMiB = (Runtime.getRuntime().maxMemory() / (12 * 1024 * 1024)).coerceIn(1, 100).toInt()
        internal val state =
            combine(load, filter, ::Pair)
                .mapLatest { (status, options) ->
                    val archive = (status as? ArchiveLoad.Ready)?.archive
                    val records =
                        withContext(Dispatchers.Default) { archive?.filter(options).orEmpty() }
                    ArchiveBrowserState(status, options, records)
                }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ArchiveBrowserState())

        init {
            saved.get<String>("backup")?.let { open(it.toUri()) }
        }

        internal fun open(uri: Uri) {
            reading?.cancel()
            saved["backup"] = uri.toString()
            load.value = ArchiveLoad.Loading
            options.value = ArchiveFilter()
            reading =
                viewModelScope.launch {
                    try {
                        val archive =
                            withContext(Dispatchers.IO) {
                                val stream = context.contentResolver.openInputStream(uri) ?: throw IOException("Missing backup")
                                stream.use { RepositoryArchive.open(it, maxMiB * 1024 * 1024) }
                            }
                        load.value = ArchiveLoad.Ready(archive)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: IOException) {
                        load.value = ArchiveLoad.Failed
                    } catch (_: IllegalArgumentException) {
                        load.value = ArchiveLoad.Failed
                    } catch (_: SecurityException) {
                        load.value = ArchiveLoad.Failed
                    } catch (_: NoSuchElementException) {
                        load.value = ArchiveLoad.Failed
                    }
                }
        }
    }
