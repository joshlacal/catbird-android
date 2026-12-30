package blue.catbird.domain.model

/**
 * Typed representation of any shareable entity handled by the unified [blue.catbird.ui.components.EntityShareSheet].
 */
sealed interface ShareSubject {
    data class Post(
        val uri: String,
        val authorHandleOrDid: String,
        val labels: kotlin.collections.List<String> = emptyList(),
    ) : ShareSubject

    data class Profile(
        val handle: String,
        val did: String,
        val labels: kotlin.collections.List<String> = emptyList(),
    ) : ShareSubject

    data class Feed(
        val shareUrl: String,
        val displayName: String? = null,
    ) : ShareSubject

    data class List(
        val shareUrl: String,
        val displayName: String? = null,
    ) : ShareSubject
}
