package blue.catbird

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/** Record actual hit testing, including Compose's minimum-target expansion, for offline review. */
internal fun captureTouchTargets(
    surface: SemanticsNodeInteraction,
    output: File,
) {
    val root = surface.fetchSemanticsNode()
    val lines =
        mutableListOf(
            listOf(
                "id",
                "ancestors",
                "role",
                "enabled",
                "placed",
                "clipped",
                "density",
                "x",
                "y",
                "right",
                "bottom",
                "layoutWidth",
                "layoutHeight",
                "tag",
                "label",
            ).joinToString("\t"),
        )
    InstrumentationRegistry.getInstrumentation().runOnMainSync {
        fun visit(
            node: SemanticsNode,
            ancestors: String,
        ) {
            val config = node.config
            val actionable =
                SemanticsActions.OnClick in config ||
                    SemanticsActions.OnLongClick in config ||
                    SemanticsActions.SetText in config
            if (actionable) {
                val density = node.layoutInfo.density.density
                val hit = node.touchBoundsInRoot
                val layout = node.boundsInRoot
                val label =
                    config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
                        ?: config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
                        ?: config.getOrNull(SemanticsActions.OnClick)?.label.orEmpty()
                val clipped = node.size.width - layout.width > 1 || node.size.height - layout.height > 1
                lines +=
                    listOf(
                        node.id,
                        ancestors,
                        config.getOrNull(SemanticsProperties.Role) ?: "",
                        SemanticsProperties.Disabled !in config,
                        node.layoutInfo.isPlaced,
                        clipped,
                        density,
                        hit.left / density,
                        hit.top / density,
                        hit.right / density,
                        hit.bottom / density,
                        node.size.width / density,
                        node.size.height / density,
                        config.getOrNull(SemanticsProperties.TestTag).orEmpty(),
                        label,
                    ).joinToString("\t") {
                        it
                            .toString()
                            .replace('\t', ' ')
                            .replace('\n', ' ')
                            .replace('\r', ' ')
                    }
            }
            val path = if (ancestors.isBlank()) node.id.toString() else "$ancestors/${node.id}"
            node.children.forEach { child -> visit(child, path) }
        }
        visit(root, "")
    }
    output.writeText(lines.joinToString("\n", postfix = "\n"))
}
