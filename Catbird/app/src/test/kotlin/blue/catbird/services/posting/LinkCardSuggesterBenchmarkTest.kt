package blue.catbird.services.posting

import blue.catbird.feature.composer.PostComposerViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.system.measureNanoTime

/**
 * Benchmarks link detection and [LinkCardSuggester.suggest] over 200 simulated keystrokes
 * with embedded URLs, comparing the pre-optimization baseline (per-keystroke Regex compilation,
 * upfront URL validation before pastSuggested check, linear prev.find, and Regex("\\s")) against
 * the optimized implementation.
 */
class LinkCardSuggesterBenchmarkTest {
    private val suggester = LinkCardSuggester()

    /**
     * Faithful replica of the pre-optimization detectLinksInText + LinkCardSuggester.suggest path.
     */
    private fun baselineDetectLinksInText(text: String): List<LinkCardSuggester.DetectedLink> {
        val urlRegex = Regex("""https?://[^\s<>"{}|\\^`\[\]]+""")
        return urlRegex
            .findAll(text)
            .map { match ->
                val url = match.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}')
                val endIndex = match.range.first + url.length
                val textAfter = if (endIndex < text.length) text.substring(endIndex) else ""
                LinkCardSuggester.DetectedLink(
                    url = url,
                    byteEnd = endIndex,
                    textAfter = textAfter,
                )
            }.toList()
    }

    private fun baselineSuggest(
        immediate: Boolean,
        next: List<LinkCardSuggester.DetectedLink>,
        prev: List<LinkCardSuggester.DetectedLink>,
        pastSuggested: MutableSet<String>,
    ): String? {
        val nextUrls = next.map { it.url }.toSet()
        pastSuggested.retainAll(nextUrls)

        val candidate =
            if (immediate) {
                next.firstOrNull { nextLink ->
                    suggester.isValidUrlAndDomain(nextLink.url) && !pastSuggested.contains(nextLink.url)
                }
            } else {
                next.firstOrNull { nextLink ->
                    if (!suggester.isValidUrlAndDomain(nextLink.url) || pastSuggested.contains(nextLink.url)) {
                        false
                    } else {
                        val prevLink = prev.find { it.url == nextLink.url }
                        val hadWhitespaceBefore = prevLink?.textAfter?.contains(Regex("\\s")) == true
                        val hasWhitespaceNow = nextLink.textAfter.contains(Regex("\\s"))
                        hasWhitespaceNow && !hadWhitespaceBefore
                    }
                }
            }

        if (candidate != null) {
            pastSuggested.add(candidate.url)
        }
        return candidate?.url
    }

    private fun buildSimulatedKeystrokes(): List<String> {
        val fullText =
            "Check out https://bsky.app/profile/catbird.blue/post/3kabcdef12345 " +
                "and also read https://developer.android.com/jetpack/compose/performance " +
                "for great tips on reducing per-keystroke allocations in mobile apps! " +
                "More notes at https://kotlinlang.org/docs/coroutines-overview.html right here."
        assertTrue("test corpus must be at least 200 characters", fullText.length >= 200)
        return (1..200).map { fullText.substring(0, it) }
    }

    private fun runBaselinePass(keystrokes: List<String>): List<String?> {
        val pastSuggested = mutableSetOf<String>()
        var prev = emptyList<LinkCardSuggester.DetectedLink>()
        val results = ArrayList<String?>(keystrokes.size)
        for (text in keystrokes) {
            val next = baselineDetectLinksInText(text)
            results.add(baselineSuggest(false, next, prev, pastSuggested))
            prev = next
        }
        return results
    }

    private fun runOptimizedPass(keystrokes: List<String>): List<String?> {
        val pastSuggested = mutableSetOf<String>()
        var prev = emptyList<LinkCardSuggester.DetectedLink>()
        val results = ArrayList<String?>(keystrokes.size)
        for (text in keystrokes) {
            val next = PostComposerViewModel.detectLinksInText(text)
            results.add(suggester.suggest(false, next, prev, pastSuggested))
            prev = next
        }
        return results
    }

    @Test
    fun `optimized link detection and suggestion matches baseline and runs faster over 200 keystrokes`() {
        val keystrokes = buildSimulatedKeystrokes()

        // Verify identical output at every single keystroke
        val baselineResults = runBaselinePass(keystrokes)
        val optimizedResults = runOptimizedPass(keystrokes)
        assertEquals(baselineResults, optimizedResults)
        assertTrue(
            "expected at least 2 suggested URLs across 200 keystrokes",
            optimizedResults.filterNotNull().size >= 2,
        )

        // Warm up JIT
        repeat(20) {
            runBaselinePass(keystrokes)
            runOptimizedPass(keystrokes)
        }

        val iterations = 100
        val baselineNanos =
            measureNanoTime {
                repeat(iterations) {
                    runBaselinePass(keystrokes)
                }
            }
        val optimizedNanos =
            measureNanoTime {
                repeat(iterations) {
                    runOptimizedPass(keystrokes)
                }
            }

        val baselineMs = baselineNanos / 1_000_000.0
        val optimizedMs = optimizedNanos / 1_000_000.0
        println(
            "LinkCardSuggesterBenchmark (200 keystrokes x $iterations): " +
                "baseline=${"%.2f".format(baselineMs)}ms, optimized=${"%.2f".format(optimizedMs)}ms, " +
                "speedup=${"%.2f".format(baselineMs / optimizedMs)}x",
        )
        assertTrue(
            "Expected optimized path (${"%.2f".format(optimizedMs)}ms) to be faster than baseline (${"%.2f".format(baselineMs)}ms)",
            optimizedNanos < baselineNanos,
        )
    }
}
