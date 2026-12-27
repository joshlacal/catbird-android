package blue.catbird.feature.composer.drafts

import blue.catbird.data.repository.DraftMediaStore
import blue.catbird.data.repository.DraftRepository.MissingDraftMediaException
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.petrel.generated.AppBskyDraftDefsDraft
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedGalleryItemsDraftEmbedGalleryItemsUnion
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftPost
import java.io.File

internal object DraftRecovery {
    // Verify the actual references before restoring any inline captions. The list snapshot
    // can be stale, and a partial restore must never retain the source autosave id.
    fun loadMedia(
        draft: AppBskyDraftDefsDraft,
        store: DraftMediaStore,
    ): Map<String, File> {
        val required = mutableSetOf<String>()
        val inline = mutableMapOf<String, String>()
        draft.posts.forEach { post ->
            post.embedGallery?.items?.forEach { item ->
                val image =
                    item as? AppBskyDraftDefsDraftEmbedGalleryItemsDraftEmbedGalleryItemsUnion.DraftEmbedImage
                        ?: throw MissingDraftMediaException()
                required.add(image.value.localRef.path)
            }
            post.embedImages?.forEach { required.add(it.localRef.path) }
            post.embedVideos?.forEach { video ->
                required.add(video.localRef.path)
                video.captions?.forEach { caption ->
                    val ref = DraftMapper.captionRefPath(video.localRef.path, caption.lang.toString())
                    if (caption.content.isBlank()) required.add(ref) else inline[ref] = caption.content
                }
            }
        }
        val loaded = required.associateWithTo(mutableMapOf()) { store.requireFile(it) }
        inline.forEach { (ref, text) ->
            if (!store.exists(ref)) store.saveText(ref, text)
            loaded[ref] = store.requireFile(ref)
        }
        return loaded
    }

    private fun DraftMediaStore.requireFile(ref: String): File =
        load(ref)?.takeIf { it.isFile && it.canRead() && it.length() > 0 } ?: throw MissingDraftMediaException()

    // Start with new post identities and plain text. Never share media keys, captions,
    // quote targets or Bluemoji placements with the source draft.
    internal fun textCopy(draft: AppBskyDraftDefsDraft): ComposerThreadState? {
        val posts =
            draft.posts.filter { it.text.isNotBlank() }.map {
                AppBskyDraftDefsDraftPost(text = it.text, labels = it.labels)
            }
        if (posts.isEmpty()) return null
        return DraftMapper.fromServerDraft(draft.copy(posts = posts), emptyMap()).copy(isDirty = true)
    }
}
