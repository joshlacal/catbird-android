package blue.catbird.services.moderation

import blue.catbird.domain.model.toDisplayCount
import blue.catbird.petrel.generated.AppBskyLabelerDefsLabelerViewDetailed
import blue.catbird.petrel.generated.ComAtprotoModerationDefsReasonType
import blue.catbird.petrel.generated.ComAtprotoModerationDefsSubjectType

data class LabelerView(
    val uri: String,
    val did: String,
    val handle: String,
    val displayName: String?,
    val description: String?,
    val avatarUrl: String?,
    val likeCount: Int,
    val likeUri: String?,
    val labelValues: List<String>,
    val definitions: List<InterpretedLabelDefinition>,
    val reasonTypes: List<ComAtprotoModerationDefsReasonType>?,
    val subjectTypes: List<ComAtprotoModerationDefsSubjectType>?,
    val subjectCollections: List<String>?,
    val isAppLabeler: Boolean,
    val isRegionallyMandated: Boolean,
)

object LabelerViewMapper {
    /**
     * Detailed view + 01's interpreted defs for that DID -> UI/report model.
     */
    fun map(
        view: AppBskyLabelerDefsLabelerViewDetailed,
        defs: Map<String, InterpretedLabelDefinition>,
        regionalDids: Set<String>,
    ): LabelerView {
        val creator = view.creator
        val didStr = creator.did.toString()
        val labelValues = view.policies.labelValues.map { it.value }.distinct()
        val definitionsList = labelValues.mapNotNull { defs[it] ?: GlobalLabels.DEFS[it] }

        return LabelerView(
            uri = view.uri.toString(),
            did = didStr,
            handle = creator.handle.toString(),
            displayName = creator.displayName,
            description = creator.description,
            avatarUrl = creator.avatar?.toString(),
            likeCount = view.likeCount?.toDisplayCount() ?: 0,
            likeUri = view.viewer?.like?.toString(),
            labelValues = labelValues,
            definitions = definitionsList,
            reasonTypes = view.reasonTypes,
            subjectTypes = view.subjectTypes,
            subjectCollections = view.subjectCollections?.map { it.toString() },
            isAppLabeler = didStr == BSKY_MODERATION_DID,
            isRegionallyMandated = didStr in regionalDids,
        )
    }
}
