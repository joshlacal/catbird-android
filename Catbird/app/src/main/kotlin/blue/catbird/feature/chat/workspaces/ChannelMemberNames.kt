package blue.catbird.feature.chat.workspaces

import androidx.compose.runtime.Immutable
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.feature.chat.ChatMessageItem
import blue.catbird.feature.chat.QuarantineState
import blue.catbird.mls.MlsSdkManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap

/** Public profile name of one channel member. */
@Immutable
data class ChannelMemberName(
    val displayName: String?,
    val handle: String?,
) {
    /** Compact name shown above a message bubble. */
    val shortLabel: String?
        get() =
            displayName?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith(DID_PREFIX, ignoreCase = true) }
                ?: QuarantineState.formatMemberLabel(displayName = null, handle = handle)

    /** Display name plus handle, so two members with the same display name stay distinguishable. */
    val fullLabel: String?
        get() = QuarantineState.formatMemberLabel(displayName = displayName, handle = handle)
}

/**
 * Looks up public profile names for the channel members on screen.
 *
 * The encrypted roster only holds account DIDs, so names come from the profile service. Lookups are
 * limited to DIDs a visible transcript or roster page already shows, and each DID is asked for once.
 */
internal class ChannelMemberNameActions(
    private val profileRepository: ProfileRepository?,
    private val uiState: MutableStateFlow<WorkspaceUiState>,
    private val launchIo: (
        onStart: ((WorkspaceUiState) -> WorkspaceUiState)?,
        onError: (Exception) -> Unit,
        block: suspend () -> Unit,
    ) -> Unit,
) {
    private val requestedDids: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun resolve(dids: Collection<String>) {
        val repository =
            profileRepository.takeUnless {
                uiState.value.sessionState is WorkspaceSessionState.ActingAsGroupMemberSignInRequired
            } ?: return
        val missing =
            dids
                .mapTo(LinkedHashSet(), MlsSdkManager::normalizeAccountDid)
                .filter { it.startsWith(DID_PREFIX) && requestedDids.add(it) }
        if (missing.isEmpty()) return
        launchIo(
            null,
            { err ->
                Timber.d(err, "Channel member name lookup deferred")
                requestedDids.removeAll(missing.toSet())
            },
        ) {
            repository.fetchProfiles(missing)
            val names =
                buildMap {
                    for (did in missing) {
                        val member = repository.getMember(did).firstOrNull() ?: continue
                        put(did, ChannelMemberName(displayName = member.displayName, handle = member.handle))
                    }
                }
            // Anything the profile service didn't return stays eligible for the next request.
            requestedDids.removeAll(missing.toSet() - names.keys)
            if (names.isNotEmpty()) {
                uiState.update { it.copy(memberNamesByDid = it.memberNamesByDid + names) }
            }
        }
    }
}

/** Fills in sender names that the encrypted roster left blank or as a raw DID. */
internal fun applyChannelMemberNames(
    items: List<ChatMessageItem>,
    namesByDid: Map<String, ChannelMemberName>,
): List<ChatMessageItem> =
    if (namesByDid.isEmpty()) {
        items
    } else {
        items.map { item ->
            val needsName = item.senderName.isNullOrBlank() || item.senderName.startsWith(DID_PREFIX, ignoreCase = true)
            val name =
                if (needsName) namesByDid[MlsSdkManager.normalizeAccountDid(item.senderDid)]?.shortLabel else null
            if (name == null) item else item.copy(senderName = name)
        }
    }

/** DIDs of everyone who sent a visible message, excluding system lines. */
internal fun channelSenderDids(items: List<ChatMessageItem>): Set<String> =
    items.filterNot { it.isSystem || it.senderDid.isBlank() }.mapTo(LinkedHashSet()) { it.senderDid }

private const val DID_PREFIX = "did:"
