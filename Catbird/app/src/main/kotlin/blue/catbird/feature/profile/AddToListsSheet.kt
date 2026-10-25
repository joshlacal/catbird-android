package blue.catbird.feature.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ListRepository
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListPurpose
import coil3.compose.AsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ListItemMembership(
    val list: AppList,
    val isMember: Boolean,
    val membershipUri: String? = null,
    val isToggling: Boolean = false,
)

data class AddToListsUiState(
    val lists: List<ListItemMembership> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class AddToListsViewModel @Inject constructor(
    private val listRepository: ListRepository,
    private val sessionManager: SessionManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AddToListsUiState())
    val uiState: StateFlow<AddToListsUiState> = _uiState.asStateFlow()

    fun loadLists(targetDid: String) {
        val myDid = sessionManager.getSession()?.did ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            listRepository.getUserLists(myDid).onSuccess { page ->
                val filteredLists = page.lists.filter { it.purpose != ListPurpose.REFERENCE_LIST }
                val memberships = filteredLists.map { list ->
                    val listDetail = listRepository.getList(list.uri).getOrNull()
                    val member = listDetail?.members?.find { it.did == targetDid }
                    ListItemMembership(
                        list = list,
                        isMember = member != null,
                        membershipUri = member?.itemUri,
                    )
                }
                _uiState.update { it.copy(lists = memberships, isLoading = false) }
            }.onFailure { e ->
                _uiState.update { it.copy(isLoading = false, error = e.message ?: "Failed to load lists") }
            }
        }
    }

    fun toggleMembership(item: ListItemMembership, targetDid: String) {
        if (item.isToggling) return
        val wasMember = item.isMember
        val oldUri = item.membershipUri

        _uiState.update { state ->
            val updated = state.lists.map {
                if (it.list.uri == item.list.uri) {
                    it.copy(isMember = !wasMember, isToggling = true)
                } else it
            }
            state.copy(lists = updated)
        }

        viewModelScope.launch {
            if (wasMember) {
                if (oldUri != null) {
                    listRepository.removeMember(oldUri).onSuccess {
                        _uiState.update { state ->
                            val updated = state.lists.map {
                                if (it.list.uri == item.list.uri) {
                                    it.copy(isMember = false, membershipUri = null, isToggling = false)
                                } else it
                            }
                            state.copy(lists = updated)
                        }
                    }.onFailure {
                        // Rollback
                        _uiState.update { state ->
                            val updated = state.lists.map {
                                if (it.list.uri == item.list.uri) {
                                    it.copy(isMember = true, membershipUri = oldUri, isToggling = false)
                                } else it
                            }
                            state.copy(lists = updated)
                        }
                    }
                }
            } else {
                listRepository.addMember(item.list.uri, targetDid).onSuccess { newUri ->
                    _uiState.update { state ->
                        val updated = state.lists.map {
                            if (it.list.uri == item.list.uri) {
                                it.copy(isMember = true, membershipUri = newUri, isToggling = false)
                            } else it
                        }
                        state.copy(lists = updated)
                    }
                }.onFailure {
                    // Rollback
                    _uiState.update { state ->
                        val updated = state.lists.map {
                            if (it.list.uri == item.list.uri) {
                                it.copy(isMember = false, membershipUri = null, isToggling = false)
                            } else it
                        }
                        state.copy(lists = updated)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToListsSheet(
    profileDid: String,
    onDismiss: () -> Unit,
    viewModel: AddToListsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    LaunchedEffect(profileDid) {
        viewModel.loadLists(profileDid)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Text(
                text = "Add to Lists",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(bottom = 16.dp)
            )

            if (state.isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            } else if (state.lists.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "You don't have any lists.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 24.dp)
                ) {
                    items(state.lists, key = { it.list.uri }) { item ->
                        androidx.compose.material3.Surface(
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                            color = if (item.isMember) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                                .clickable { viewModel.toggleMembership(item, profileDid) },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (item.list.avatarUrl != null) {
                                    AsyncImage(
                                        model = item.list.avatarUrl,
                                        contentDescription = item.list.name,
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    androidx.compose.material3.Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier.size(40.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = item.list.name.take(1).uppercase(),
                                                style = MaterialTheme.typography.titleMedium,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.width(12.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.list.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                                    )
                                    Text(
                                        text = item.list.purpose.displayName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Checkbox(
                                    checked = item.isMember,
                                    onCheckedChange = { viewModel.toggleMembership(item, profileDid) },
                                    enabled = !item.isToggling
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
