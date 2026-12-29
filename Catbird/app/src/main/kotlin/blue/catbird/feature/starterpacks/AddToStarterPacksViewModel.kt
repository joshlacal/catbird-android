package blue.catbird.feature.starterpacks

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.repository.ListRepository
import blue.catbird.data.repository.StarterPackRepository
import blue.catbird.domain.model.StarterPack
import blue.catbird.ui.components.MembershipPickerMessages
import blue.catbird.ui.components.MembershipPickerViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class AddToStarterPacksViewModel
    @Inject
    constructor(
        private val starterPackRepository: StarterPackRepository,
        listRepository: ListRepository,
        savedStateHandle: SavedStateHandle,
    ) : MembershipPickerViewModel<StarterPack>(
            listRepository = listRepository,
            savedStateHandle = savedStateHandle,
            messages =
                MembershipPickerMessages(
                    loadLog = "Failed to load starter packs with membership",
                    loadError = "Failed to load starter packs",
                    addLog = "Failed to add member to starter pack",
                    removeLog = "Failed to remove member from starter pack",
                    updateError = "Failed to update starter pack",
                ),
        ) {
        init {
            loadPacks()
        }

        fun loadPacks() = load()

        /** Packs without a backing list cannot take members; the tap is ignored. */
        fun toggle(pack: StarterPack) {
            val listUri = pack.listUri ?: return
            toggleRow(key = pack.uri, listUri = listUri)
        }

        override fun keyOf(item: StarterPack): String = item.uri

        override suspend fun fetchMembership(
            targetDid: String,
            cursor: String?,
        ) = starterPackRepository.getStarterPacksWithMembership(targetDid, cursor).map { (items, nextCursor) ->
            items.map { it.pack to it.membershipItemUri } to nextCursor
        }
    }
