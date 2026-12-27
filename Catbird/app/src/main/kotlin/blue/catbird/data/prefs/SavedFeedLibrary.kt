package blue.catbird.data.prefs

import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.AuthMode
import blue.catbird.petrel.client.gatewayAs
import blue.catbird.petrel.generated.AppBskyActorDefsSavedFeed
import blue.catbird.petrel.generated.AppBskyActorDefsSavedFeedsPrefV2
import blue.catbird.petrel.generated.AppBskyActorDefsPreferencesPreferencesUnion as Preference

internal class FeedLibraryChanged : IllegalStateException()

internal class UnsupportedFeedLibrary : IllegalStateException()

/** Only an account-bound, complete server snapshot may be edited. */
internal data class SavedFeedLibrary(
    val did: String,
    val feeds: List<SavedFeed>,
) {
    companion object {
        fun read(
            did: String,
            raw: List<Preference>,
        ): SavedFeedLibrary {
            val sections = raw.filterIsInstance<Preference.SavedFeedsPrefV2>()
            val items =
                sections
                    .singleOrNull()
                    ?.value
                    ?.items
                    .orEmpty()
            // The general preferences mapper drops unsupported types. Never use that
            // lossy projection as the source of a replacement library.
            val feeds =
                items.map {
                    val type = SavedFeedType.fromWire(it.type)
                    if (type == SavedFeedType.UNKNOWN || it.id.isBlank()) throw UnsupportedFeedLibrary()
                    SavedFeed(it.id, type, it.value, it.pinned)
                }
            if (sections.size > 1 || feeds.distinctBy { it.id }.size != feeds.size) throw UnsupportedFeedLibrary()
            return SavedFeedLibrary(did, feeds)
        }
    }

    fun replacing(
        raw: List<Preference>,
        edits: List<SavedFeed>,
    ): List<Preference> {
        if (read(did, raw) != this) throw FeedLibraryChanged()
        val section = raw.filterIsInstance<Preference.SavedFeedsPrefV2>().singleOrNull()
        val originals =
            section
                ?.value
                ?.items
                .orEmpty()
                .associateBy { it.id }
        check(edits.distinctBy { it.id }.size == edits.size)
        val items =
            edits.map { edit ->
                check(edit.type != SavedFeedType.UNKNOWN)
                originals[edit.id]?.copy(pinned = edit.pinned)
                    ?: AppBskyActorDefsSavedFeed(edit.id, edit.type.name.lowercase(), edit.value, edit.pinned)
            }
        val replacement = Preference.SavedFeedsPrefV2(AppBskyActorDefsSavedFeedsPrefV2(items))
        return if (section == null) raw + replacement else raw.map { if (it === section) replacement else it }
    }
}

/** Bind both requests to the editor owner even if the active account changes during suspension. */
internal suspend fun <T> ATProtoClient.forFeedLibrary(
    did: String,
    block: suspend () -> T,
): T =
    when (getAuthMode()) {
        AuthMode.Gateway -> gatewayAs(did, block)
        AuthMode.OAuth -> networkService.withDirectOAuthAccount(did, block)
        AuthMode.Legacy -> throw FeedLibraryChanged()
    }
