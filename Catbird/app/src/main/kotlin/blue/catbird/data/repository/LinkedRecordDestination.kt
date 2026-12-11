package blue.catbird.data.repository

import blue.catbird.domain.model.FeedEmbed
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyActorDefsViewerState
import blue.catbird.petrel.generated.AppBskyEmbedRecordViewRecordUnion
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl

internal fun AppBskyEmbedRecordViewRecordUnion.toLinkedRecord(): FeedEmbed.LinkedRecord? =
    when (this) {
        is AppBskyEmbedRecordViewRecordUnion.GeneratorView ->
            linkedRecord(
                value.uri,
                LinkedRecordDestination.Feed,
                value.displayName,
                value.creator.viewer,
                value.labels.orEmpty() + value.creator.labels.orEmpty(),
            )
        is AppBskyEmbedRecordViewRecordUnion.ListView ->
            if (value.viewer?.blocked != null ||
                value.viewer?.muted == true
            ) {
                null
            } else {
                linkedRecord(
                    value.uri,
                    LinkedRecordDestination.List,
                    value.name,
                    value.creator.viewer,
                    value.labels.orEmpty() + value.creator.labels.orEmpty(),
                )
            }
        is AppBskyEmbedRecordViewRecordUnion.LabelerView ->
            linkedRecord(
                value.uri,
                LinkedRecordDestination.Labeler,
                value.creator.displayName ?: value.creator.handle.toString(),
                value.creator.viewer,
                value.labels.orEmpty() + value.creator.labels.orEmpty(),
            )
        is AppBskyEmbedRecordViewRecordUnion.StarterPackViewBasic ->
            linkedRecord(
                value.uri,
                LinkedRecordDestination.StarterPack,
                ((value.record as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull.orEmpty(),
                value.creator.viewer,
                value.labels.orEmpty() + value.creator.labels.orEmpty(),
            )
        is AppBskyEmbedRecordViewRecordUnion.ViewRecord -> {
            val tile = (value.value as? JsonObject)?.get("tile") as? JsonObject
            linkedRecord(
                value.uri,
                LinkedRecordDestination.Tile,
                (tile?.get("name") as? JsonPrimitive)?.contentOrNull.orEmpty(),
                value.author.viewer,
                value.labels.orEmpty() + value.author.labels.orEmpty(),
            )
        }
        else -> null
    }

private enum class LinkedRecordDestination(
    val collection: String,
    val label: String,
) {
    Feed("app.bsky.feed.generator", "Feed"),
    List("app.bsky.graph.list", "List"),
    Labeler("app.bsky.labeler.service", "Labeling service"),
    StarterPack("app.bsky.graph.starterpack", "Starter pack"),
    Tile("ing.dasl.masl", "Web tile"),
}

private fun linkedRecord(
    uri: ATProtocolURI,
    destination: LinkedRecordDestination,
    title: String,
    viewer: AppBskyActorDefsViewerState?,
    labels: List<ComAtprotoLabelDefsLabel>,
): FeedEmbed.LinkedRecord? {
    val labeled = labels.any { it.neg != true }
    val hideTile = destination == LinkedRecordDestination.Tile && labeled
    if (uri.collection != destination.collection || viewer?.isHiddenAuthor() == true || hideTile) return null
    return uri.linkedDestination(destination)?.let { url -> FeedEmbed.LinkedRecord(destination.label, if (labeled) "" else title, url) }
}

private fun AppBskyActorDefsViewerState.isHiddenAuthor(): Boolean {
    val blocked = blockedBy == true || blocking != null || blockingByList != null
    return blocked || muted == true || mutedByList != null
}

private fun ATProtocolURI.linkedDestination(destination: LinkedRecordDestination): String? {
    val key = recordKey
    if (key == null || isSpace || key in setOf(".", "..")) return null
    val tile = destination == LinkedRecordDestination.Tile
    val url = HttpUrl.Builder().scheme("https").host(if (tile) "appmosphe.re" else "bsky.app")
    val profile = "profile"
    val path =
        when (destination) {
            LinkedRecordDestination.Feed -> listOf(profile, authority, "feed", key)
            LinkedRecordDestination.List -> listOf(profile, authority, "lists", key)
            LinkedRecordDestination.Labeler -> listOf(profile, authority)
            LinkedRecordDestination.StarterPack -> listOf("starter-pack", authority, key)
            LinkedRecordDestination.Tile -> listOf(if (authority.startsWith("did:")) authority else "@$authority", key)
        }
    path.forEach(url::addPathSegment)
    return url.build().toString()
}
