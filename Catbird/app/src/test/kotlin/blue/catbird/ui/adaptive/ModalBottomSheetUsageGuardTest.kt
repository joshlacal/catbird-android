package blue.catbird.ui.adaptive

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static guardrail enforcing that all modal bottom sheets route through [CatbirdModalBottomSheet]
 * rather than invoking Material 3's raw `ModalBottomSheet(` directly, ensuring consistent
 * [AdaptiveDimensions.MaxSheetWidth] (640dp) bounding on tablets and foldables.
 */
class ModalBottomSheetUsageGuardTest {
    private val rawCallPattern = Regex("""(?<![A-Za-z0-9_])ModalBottomSheet\(""")

    @Test
    fun mainSources_doNotInvokeRawModalBottomSheetDirectly() {
        val mainSourceRoot = resolveMainKotlinDir()
        assertTrue(
            "Expected main Kotlin source directory to exist: ${mainSourceRoot.absolutePath}",
            mainSourceRoot.isDirectory,
        )

        val violations = mutableListOf<String>()
        mainSourceRoot
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "CatbirdModalBottomSheet.kt" }
            .forEach { file ->
                file.readLines().forEachIndexed { index, line ->
                    val trimmed = line.trimStart()
                    if (!trimmed.startsWith("//") && !trimmed.startsWith("*") && rawCallPattern.containsMatchIn(line)) {
                        val relPath = file.relativeTo(mainSourceRoot).path
                        violations += "$relPath:${index + 1}: ${line.trim()}"
                    }
                }
            }

        assertTrue(
            "Found raw ModalBottomSheet( calls outside CatbirdModalBottomSheet.kt. " +
                "Use CatbirdModalBottomSheet instead:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    private fun resolveMainKotlinDir(): File {
        val candidates =
            listOf(
                File("src/main/kotlin"),
                File("app/src/main/kotlin"),
                File("Catbird/app/src/main/kotlin"),
            )
        return candidates.firstOrNull { it.isDirectory } ?: candidates.first()
    }
}
