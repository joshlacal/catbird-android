package blue.catbird.feature.search

import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.domain.search.SearchFilters
import blue.catbird.domain.search.SearchQueryParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AdvancedSearchInputsTest {
    // ---- query builder with dates ----

    @Test
    fun `date-only since and until go to searchPosts as midnight UTC`() {
        val params =
            SearchQueryParser.buildV2Parameters(
                query = "cats",
                filters = SearchFilters(since = "2024-01-01", until = "2024-02-01"),
                sort = "top",
                cursor = null,
            )
        assertEquals("2024-01-01T00:00:00Z", params.since)
        assertEquals("2024-02-01T00:00:00Z", params.until)
    }

    @Test
    fun `serialize forwards valid dates and drops malformed ones`() {
        val (_, valid) = AdvancedSearchState(query = "cats", since = " 2024-03-05 ", until = "2024-03-09").serialize()
        assertEquals("2024-03-05", valid.since)
        assertEquals("2024-03-09", valid.until)

        val (_, malformed) = AdvancedSearchState(query = "cats", since = "2024-13-40", until = "yesterday").serialize()
        assertNull(malformed.since)
        assertNull(malformed.until)
    }

    @Test
    fun `date range validation`() {
        assertNull(SearchDates.validate(null, null))
        assertNull(SearchDates.validate("2024-01-01", null))
        assertNull(SearchDates.validate("2024-01-01", "2024-01-01"))
        assertNull(SearchDates.validate("2024-01-01", "2024-02-01"))
        assertEquals(DateRangeError.INVALID_SINCE, SearchDates.validate("2024-02-30", null))
        assertEquals(DateRangeError.INVALID_UNTIL, SearchDates.validate(null, "01/02/2024"))
        assertEquals(DateRangeError.SINCE_AFTER_UNTIL, SearchDates.validate("2024-02-02", "2024-02-01"))
        assertEquals(DateRangeError.SINCE_AFTER_UNTIL, AdvancedSearchState(since = "2024-02-02", until = "2024-02-01").dateRangeError)
    }

    @Test
    fun `picker millis convert at UTC with no day shift`() {
        // 2024-03-10T00:00:00Z: what the Material DatePicker reports for March 10.
        val march10 = 1_710_028_800_000L
        assertEquals("2024-03-10", SearchDates.fromPickerMillis(march10))
        // Last millisecond of the UTC day is still March 10.
        assertEquals("2024-03-10", SearchDates.fromPickerMillis(march10 + 86_399_999L))
        assertEquals(march10, SearchDates.toPickerMillis("2024-03-10"))
        assertNull(SearchDates.toPickerMillis("not a date"))
    }

    // ---- typeahead debounce + cancellation ----

    private fun kotlinx.coroutines.test.TestScope.settle() {
        advanceTimeBy(HandleTypeaheadController.DEFAULT_DEBOUNCE_MILLIS + 1)
        runCurrent()
    }

    private fun profile(handle: String) = TypeaheadProfile("did:plc:$handle", handle, null, null)

    @Test
    fun `typeahead debounces keystrokes into one lookup for the latest prefix`() =
        runTest {
            val calls = mutableListOf<String>()
            val controller =
                HandleTypeaheadController(backgroundScope, { q ->
                    calls += q
                    listOf(profile(q))
                })

            controller.onQueryChange("a")
            advanceTimeBy(100)
            controller.onQueryChange("al")
            advanceTimeBy(100)
            controller.onQueryChange("@ali")
            advanceTimeBy(HandleTypeaheadController.DEFAULT_DEBOUNCE_MILLIS - 1)
            runCurrent()
            assertTrue(calls.isEmpty())

            advanceTimeBy(2)
            runCurrent()
            assertEquals(listOf("ali"), calls)
            assertEquals(listOf(profile("ali")), controller.suggestions.value)
        }

    @Test
    fun `stale in-flight lookup never overwrites newer suggestions`() =
        runTest {
            val slow = CompletableDeferred<List<TypeaheadProfile>>()
            val controller =
                HandleTypeaheadController(backgroundScope, { q ->
                    if (q == "bo") slow.await() else listOf(profile(q))
                })

            controller.onQueryChange("bo")
            advanceTimeBy(HandleTypeaheadController.DEFAULT_DEBOUNCE_MILLIS + 1)
            runCurrent() // "bo" lookup now in flight
            controller.onQueryChange("bob")
            settle()
            assertEquals(listOf(profile("bob")), controller.suggestions.value)

            slow.complete(listOf(profile("bo-stale")))
            settle()
            assertEquals(listOf(profile("bob")), controller.suggestions.value)
        }

    @Test
    fun `blank query clears suggestions and failures fall back to manual entry`() =
        runTest {
            val controller =
                HandleTypeaheadController(backgroundScope, { q ->
                    if (q == "err") error("offline") else listOf(profile(q))
                })
            controller.onQueryChange("al")
            settle()
            assertEquals(1, controller.suggestions.value.size)

            controller.onQueryChange("  ")
            assertTrue(controller.suggestions.value.isEmpty())

            controller.onQueryChange("err")
            settle()
            assertTrue(controller.suggestions.value.isEmpty())
        }
}
