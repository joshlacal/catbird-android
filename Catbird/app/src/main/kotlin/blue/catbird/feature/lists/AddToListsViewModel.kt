package blue.catbird.feature.lists

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.repository.ListRepository
import blue.catbird.domain.model.AppList
import blue.catbird.ui.components.MembershipPickerMessages
import blue.catbird.ui.components.MembershipPickerViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class AddToListsViewModel
    @Inject
    constructor(
        private val listRepository: ListRepository,
        savedStateHandle: SavedStateHandle,
    ) : MembershipPickerViewModel<AppList>(
            listRepository = listRepository,
            savedStateHandle = savedStateHandle,
            messages =
                MembershipPickerMessages(
                    loadLog = "Failed to load lists with membership",
                    loadError = "Failed to load lists",
                    addLog = "Failed to add list member",
                    removeLog = "Failed to remove list member",
                    updateError = "Failed to update list",
                ),
        ) {
        init {
            loadLists()
        }

        fun loadLists() = load()

        fun toggle(listUri: String) = toggleRow(key = listUri, listUri = listUri)

        override fun keyOf(item: AppList): String = item.uri

        override suspend fun fetchMembership(
            targetDid: String,
            cursor: String?,
        ) = listRepository.getListsWithMembership(targetDid, cursor).map { (items, nextCursor) ->
            items.map { it.list to it.membershipItemUri } to nextCursor
        }
    }
