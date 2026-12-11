package blue.catbird.domain.feed

import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedReason
import kotlinx.serialization.Serializable

@Serializable
enum class SmartPostKind(
    val label: String,
) {
    Original("Original posts"),
    Reply("Replies"),
    Quote("Quote posts"),
    Repost("Reposts"),
}

@Serializable
enum class SmartFilterAction(
    val label: String,
) {
    Collapse("Collapse"),
    Hide("Hide"),
}

@Serializable
data class SmartFilterRule(
    val id: String,
    val kinds: Set<SmartPostKind>,
    val action: SmartFilterAction,
    val targetDid: String? = null,
    val targetHandle: String? = null,
    val enabled: Boolean = true,
) {
    val kindLabel: String
        get() = SmartPostKind.entries.filter { it in kinds }.joinToString { it.label }
}

private fun FeedSlice.postKind(): SmartPostKind =
    when {
        reason is FeedReason.Repost -> SmartPostKind.Repost
        post.reply != null -> SmartPostKind.Reply
        else ->
            when (post.embed) {
                is FeedEmbed.Record, is FeedEmbed.RecordWithMedia, is FeedEmbed.LinkedRecord -> SmartPostKind.Quote
                else -> SmartPostKind.Original
            }
    }

/** Project after ordinary moderation so revealing a slice only restores the rows it already had. */
internal fun projectSmartFilterRows(
    rows: List<FeedRow>,
    ownerDid: String,
    rules: List<SmartFilterRule>,
    revealed: Set<FeedRow.CollapsedByFilter>,
): List<FeedRow> {
    if (rows.isEmpty() || rules.none { it.enabled }) return rows
    val rulesByActor = rules.filter { it.enabled }.groupBy { it.targetDid }
    val filtered =
        rows
            .asSequence()
            .filterIsInstance<FeedRow.Slice>()
            .filter { it.indexInSlice == 0 }
            .mapNotNull { row ->
                val slice = row.slice
                slice.matchRule(ownerDid, rulesByActor)?.let { rule -> FeedRow.CollapsedByFilter(slice.key, rule) }
            }.filter { it.rule.action == SmartFilterAction.Hide || it !in revealed }
            .associateBy { it.sliceKey }
    return if (filtered.isEmpty()) rows else replaceFilteredSlices(rows, filtered)
}

private fun FeedSlice.matchRule(
    ownerDid: String,
    byActor: Map<String?, List<SmartFilterRule>>,
): SmartFilterRule? {
    val kind = postKind()
    val actor = (reason as? FeedReason.Repost)?.by?.did ?: post.author.did
    return byActor[actor]?.firstOrNull { kind in it.kinds }
        ?: byActor[null]?.firstOrNull { actor != ownerDid && kind in it.kinds }
}

private fun replaceFilteredSlices(
    rows: List<FeedRow>,
    filtered: Map<String, FeedRow.CollapsedByFilter>,
): List<FeedRow> {
    val result =
        buildList {
            var active: FeedRow.CollapsedByFilter? = null
            for (row in rows) {
                when (row) {
                    is FeedRow.Slice -> {
                        active = filtered[row.slice.key]
                        if (active == null) {
                            add(row)
                        } else if (row.indexInSlice == 0 && active.rule.action == SmartFilterAction.Collapse) {
                            add(active)
                        }
                    }
                    is FeedRow.ViewFullThread -> if (active == null) add(row)
                    else -> add(row)
                }
            }
        }
    return if (result.none { it is FeedRow.Slice || it is FeedRow.CollapsedByFilter }) {
        listOf(FeedRow.AllFiltered) + result
    } else {
        result
    }
}
