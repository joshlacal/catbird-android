package blue.catbird.feature.search

import blue.catbird.domain.error.UiError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabPagePaginationTest {
    private data class Item(
        val id: String,
        val label: String,
    )

    @Test
    fun `canLoadMore is true only when idle with cursor and hasMore`() {
        val ready = TabPage(items = listOf(Item("1", "a")), cursor = "c1", hasMore = true)
        assertTrue(ready.canLoadMore)
        assertFalse(ready.copy(hasMore = false).canLoadMore)
        assertFalse(ready.copy(cursor = null).canLoadMore)
        assertFalse(ready.copy(isLoading = true).canLoadMore)
        assertFalse(ready.copy(isLoadingMore = true).canLoadMore)
    }

    @Test
    fun `asLoading toggles first-page and load-more flags exclusively`() {
        val initial = TabPage<Item>(isLoading = false, isLoadingMore = true)
        val firstPage = initial.asLoading(isLoadMore = false)
        assertTrue(firstPage.isLoading)
        assertFalse(firstPage.isLoadingMore)

        val loadMore = firstPage.asLoading(isLoadMore = true)
        assertFalse(loadMore.isLoading)
        assertTrue(loadMore.isLoadingMore)
    }

    @Test
    fun `withLoadedPage replaces items on first page and clears loading and error state`() {
        val existing =
            TabPage(
                items = listOf(Item("old", "old")),
                cursor = "old-cur",
                hasMore = true,
                isLoading = true,
                isLoadingMore = true,
                error = UiError(title = "Err", message = "Failed"),
                isFetched = false,
                failedCursor = "old-cur",
            )

        val updated =
            existing.withLoadedPage(
                newItems = listOf(Item("1", "one")),
                requestCursor = null,
                nextCursor = "cur-1",
                hasMore = true,
                keySelector = Item::id,
            )

        assertEquals(listOf(Item("1", "one")), updated.items)
        assertEquals("cur-1", updated.cursor)
        assertTrue(updated.hasMore)
        assertFalse(updated.isLoading)
        assertFalse(updated.isLoadingMore)
        assertNull(updated.error)
        assertNull(updated.failedCursor)
        assertTrue(updated.isFetched)
    }

    @Test
    fun `withLoadedPage deduplicates on loadMore and stops when cursor repeats`() {
        val existing =
            TabPage(
                items = listOf(Item("1", "first"), Item("2", "second")),
                cursor = "cur-1",
                hasMore = true,
                isLoadingMore = true,
                isFetched = true,
            )

        val appended =
            existing.withLoadedPage(
                newItems = listOf(Item("2", "duplicate"), Item("3", "third")),
                requestCursor = "cur-1",
                nextCursor = "cur-1",
                hasMore = true,
                keySelector = Item::id,
            )

        assertEquals(
            listOf(Item("1", "first"), Item("2", "second"), Item("3", "third")),
            appended.items,
        )
        assertEquals("cur-1", appended.cursor)
        assertFalse(appended.hasMore)
        assertFalse(appended.isLoadingMore)
    }

    @Test
    fun `withLoadError resets loading flags and preserves existing items and cursor`() {
        val existing =
            TabPage(
                items = listOf(Item("1", "first")),
                cursor = "cur-1",
                hasMore = true,
                isLoading = true,
                isLoadingMore = true,
                isFetched = true,
            )
        val uiError = UiError(title = "Error", message = "Try again")

        val failed = existing.withLoadError(error = uiError, failedCursor = "cur-1")

        assertEquals(existing.items, failed.items)
        assertEquals("cur-1", failed.cursor)
        assertTrue(failed.hasMore)
        assertTrue(failed.isFetched)
        assertFalse(failed.isLoading)
        assertFalse(failed.isLoadingMore)
        assertEquals("cur-1", failed.failedCursor)
        assertEquals(uiError, failed.error)
    }
}
