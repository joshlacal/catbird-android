package blue.catbird.feature.composer

import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerThreadState

internal data class DescriptionPhoto(
    val image: ComposerImageRef,
    val number: Int,
    val count: Int,
)

// The active post and the index can both change while an editor is open.
internal fun ComposerThreadState.descriptionPhoto(
    postId: String,
    imageId: String,
): DescriptionPhoto? {
    val images = posts.singleOrNull { it.id == postId }?.images.orEmpty()
    val match = images.withIndex().singleOrNull { it.value.id == imageId && it.value.importSource == null } ?: return null
    return DescriptionPhoto(match.value, match.index + 1, images.size)
}
