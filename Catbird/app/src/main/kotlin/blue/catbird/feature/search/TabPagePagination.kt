package blue.catbird.feature.search

import blue.catbird.domain.error.UiError

internal val TabPage<*>.canLoadMore: Boolean
    get() {
        val isIdle = !isLoading && !isLoadingMore
        return hasMore && cursor != null && isIdle
    }

internal fun <T> TabPage<T>.asLoading(isLoadMore: Boolean): TabPage<T> =
    copy(
        isLoading = !isLoadMore,
        isLoadingMore = isLoadMore,
    )

internal fun <T> TabPage<T>.withLoadedPage(
    newItems: List<T>,
    requestCursor: String?,
    nextCursor: String?,
    hasMore: Boolean,
    keySelector: (T) -> Any,
): TabPage<T> =
    copy(
        items = if (requestCursor == null) newItems else (items + newItems).distinctBy(keySelector),
        cursor = nextCursor,
        hasMore = hasMore && nextCursor != requestCursor,
        isLoading = false,
        isLoadingMore = false,
        error = null,
        failedCursor = null,
        isFetched = true,
    )

internal fun <T> TabPage<T>.withLoadError(
    error: UiError,
    failedCursor: String?,
): TabPage<T> =
    copy(
        isLoading = false,
        isLoadingMore = false,
        failedCursor = failedCursor,
        error = error,
    )
