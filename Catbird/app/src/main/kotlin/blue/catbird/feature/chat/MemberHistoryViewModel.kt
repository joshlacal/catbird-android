package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MembershipEventEntity
import blue.catbird.di.IoDispatcher
import blue.catbird.mls.MlsSdkManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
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
class MemberHistoryViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        private val mlsSdkManager: MlsSdkManager,
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : ViewModel() {
        private val conversationId: String = savedStateHandle["conversationId"] ?: ""

        private val _uiState = MutableStateFlow(MemberHistoryUiState())
        val uiState: StateFlow<MemberHistoryUiState> = _uiState

        init {
            observeEvents()
        }

        private fun observeEvents() {
            viewModelScope.launch {
                mlsSdkManager
                    .observeMembershipEvents(conversationId)
                    .map { events ->
                        val members =
                            mlsSdkManager
                                .getMembersSnapshot(conversationId)
                                .associateBy { it.did }
                        MemberHistoryUiState(
                            isLoading = false,
                            events = events.map { it.toItem(members) },
                        )
                    }.flowOn(ioDispatcher)
                    .collect { state ->
                        _uiState.value = state
                    }
            }
        }

        private fun MembershipEventEntity.toItem(members: Map<String, MemberEntity>): MembershipEventItem {
            val member = members[memberDID]
            val display =
                member?.displayName?.takeIf { it.isNotBlank() }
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
