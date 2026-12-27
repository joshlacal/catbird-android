package blue.catbird.domain.model

import blue.catbird.services.moderation.InterpretedLabelDefinition

data class LabelerDetails(
    val did: String,
    val uri: String,
    val cid: String,
    val likeCount: Int,
    val likedByViewer: String?,
    val labelValues: List<InterpretedLabelDefinition>,
)
