package blue.catbird.domain.error

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static verification guard preventing ViewModels from leaking raw exception `.message` strings
 * into UI state or UI events instead of mapping failures through [UiErrorMapper].
 */
class ViewModelRawExceptionMessageGuardTest {
    private val rawExceptionMessageRegex =
        Regex(
            """\b(?:e|ex|err|error|exception|failure|throwable|t|cause|it|lastError)\??\.message\b|exceptionOrNull\(\)\??\.message\b""",
        )

    private val uiSinkRegex =
        Regex(
            """(?:error|errorMessage|actionError|loadError|message)\s*=|""" +
                """_error\.value\s*=|""" +
                """\b(?:Toast|ShowToast|Error|Snackbar)\(|""" +
                """_events\.emit\(|_toastEvents\.|""" +
                """\$\{[^}]*\.message""",
        )

    @Test
    fun viewModelsDoNotExposeRawExceptionMessagesToUiStateOrEvents() {
        val sourceRoot = resolveMainKotlinRoot()
        val viewModelFiles =
            sourceRoot
                .walkTopDown()
                .filter { it.isFile && it.name.endsWith("ViewModel.kt") }
                .sortedBy { it.path }
                .toList()

        assertTrue("Expected ViewModel sources under ${sourceRoot.path}", viewModelFiles.isNotEmpty())

        val violations = mutableListOf<String>()
        for (file in viewModelFiles) {
            val relativePath = file.relativeTo(sourceRoot).path
            val lines = file.readLines()
            lines.forEachIndexed { index, rawLine ->
                val trimmed = rawLine.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                if (trimmed.contains("Timber.") || trimmed.contains("Log.")) return@forEachIndexed
                if (!rawExceptionMessageRegex.containsMatchIn(trimmed)) return@forEachIndexed

                val contextWindow =
                    lines
                        .subList(maxOf(0, index - 1), minOf(lines.size, index + 2))
                        .joinToString(" ")
                if (uiSinkRegex.containsMatchIn(contextWindow)) {
                    violations += "$relativePath:${index + 1}: $trimmed"
                }
            }
        }

        assertTrue(
            buildString {
                appendLine(
                    "Found raw exception `.message` exposed to UI state/events in ViewModels. " +
                        "Map failures via UiErrorMapper.map(throwable) instead and keep raw exception details in Timber logs:",
                )
                violations.forEach { appendLine("  - $it") }
            },
            violations.isEmpty(),
        )
    }

    private fun resolveMainKotlinRoot(): File {
        val candidates =
            listOf(
                File("src/main/kotlin"),
                File("app/src/main/kotlin"),
                File("Catbird/app/src/main/kotlin"),
            )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/kotlin from working directory ${File("").absolutePath}")
    }
}
