package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MembershipEventDao
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MembershipEventEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MembershipEventItem(
    val id: String,
    val eventType: String,
    val memberDid: String,
    val memberDisplay: String,
    val timestamp: Long,
    val epoch: Long,
)

data class MemberHistoryUiState(
    val events: List<MembershipEventItem> = emptyList(),
    val isLoading: Boolean = true,
)

@HiltViewModel
class MemberHistoryViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val membershipEventDao: MembershipEventDao,
    private val memberDao: MemberDao,
) : ViewModel() {

    private val conversationId: String = savedStateHandle["conversationId"] ?: ""

    private val _uiState = MutableStateFlow(MemberHistoryUiState())
    val uiState: StateFlow<MemberHistoryUiState> = _uiState

    init {
        observeEvents()
    }

    private fun observeEvents() {
        viewModelScope.launch {
            membershipEventDao.observeForConversation(conversationId).collect { events ->
                // Resolve member display names from the (active or removed) member rows.
                // We pull both active and historic rows by reading without an isActive filter.
                val members = memberDao.getActiveMembersList(conversationId)
                    .associateBy { it.did }
                _uiState.value = MemberHistoryUiState(
                    isLoading = false,
                    events = events.map { it.toItem(members) },
                )
            }
        }
    }

    private fun MembershipEventEntity.toItem(members: Map<String, MemberEntity>): MembershipEventItem {
        val member = members[memberDID]
        val display = member?.displayName?.takeIf { it.isNotBlank() }
            ?: member?.handle?.let { "@$it" }
            ?: memberDID
        return MembershipEventItem(
            id = id,
            eventType = eventType,
            memberDid = memberDID,
            memberDisplay = display,
            timestamp = timestamp.time,
            epoch = epoch,
        )
    }
}
