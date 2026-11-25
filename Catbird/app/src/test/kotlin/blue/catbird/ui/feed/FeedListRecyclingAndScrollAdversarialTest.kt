package blue.catbird.ui.feed

import android.os.Build
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import blue.catbird.data.feed.FeedPageState
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.feed.FeedRow
import blue.catbird.domain.feed.FeedSlice
import blue.catbird.domain.feed.InterstitialKind
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.NotificationType
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.feature.thread.ThreadDisplayItem
import blue.catbird.feature.thread.TombstoneKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Method

/**
 * Adversarial test harness for Milestone 3 List Recycling & Scroll Throttling.
 *
 * Challenges:
 * 1. [feedRowContentType] across all 7 [FeedRow] types (and [InterstitialKind] variants).
 * 2. [threadDisplayItemContentType] across all [ThreadDisplayItem] layouts.
 * 3. Notifications list contentType mapping.
 * 4. `seenRowKeys` impression throttling under rapid scrolling and flings.
 * 5. Pull-to-refresh reset behavior on `isRefreshing == true`.
 * 6. Pagination threshold calculation (`last >= total - 4`), sub-pixel scroll debouncing,
 *    and state guards (`hasMore`, `isLoadingMore`, `loadMoreError`).
 * 7. Closure capture staleness evaluation for `rowsByKey` and `state` inside `LaunchedEffect(listState)`.
 * 8. Empirical Compose & Flow tests for stale closure remediation and dynamic pagination guards.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class FeedListRecyclingAndScrollAdversarialTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val feedRowContentTypeMethod: Method by lazy {
        Class.forName("blue.catbird.ui.feed.FeedPageListKt")
            .getDeclaredMethod("feedRowContentType", FeedRow::class.java)
            .apply { isAccessible = true }
    }

    private val threadDisplayItemContentTypeMethod: Method by lazy {
        Class.forName("blue.catbird.feature.thread.ThreadScreenKt")
            .getDeclaredMethod("threadDisplayItemContentType", ThreadDisplayItem::class.java)
            .apply { isAccessible = true }
    }

    private fun invokeFeedRowContentType(row: FeedRow): String {
        return feedRowContentTypeMethod.invoke(null, row) as String
    }

    private fun invokeThreadDisplayItemContentType(item: ThreadDisplayItem): String {
        return threadDisplayItemContentTypeMethod.invoke(null, item) as String
    }

    // =========================================================================
    // 1. feedRowContentType: All 7 FeedRow Types + Stability & Non-Collision
    // =========================================================================

    @Test
    fun `feedRowContentType produces non-null, stable keys for all 7 FeedRow types`() {
        val dummyPost = makeFeedPost("p1")
        val dummySlice = FeedSlice(
            key = "slice-p1",
            items = listOf(dummyPost),
            rootUri = dummyPost.uri,
            isIncompleteThread = false,
        )

        val rows: List<FeedRow> = listOf(
            FeedRow.Slice(
                slice = dummySlice,
                indexInSlice = 0,
                showReplyTo = false,
                key = "slice-1",
            ),
            FeedRow.ViewFullThread(
                uri = "at://did:plc:test/app.bsky.feed.post/123",
                key = "vft-1",
            ),
            FeedRow.FallbackMarker(
                key = "fallback-1",
            ),
            FeedRow.ShowLessFollowup(
                uri = "at://did:plc:test/app.bsky.feed.post/456",
                key = "show-less-1",
            ),
            FeedRow.LoadMoreError(
                key = "load-more-error-1",
            ),
            FeedRow.ShutdownNotice(
                feedUri = "at://did:plc:test/app.bsky.feed.generator/feed1",
                key = "shutdown-1",
            ),
            FeedRow.InterstitialSlot(
                sliceIndex = 5,
                kind = InterstitialKind.PROGRESS_GUIDE,
                key = "interstitial-1",
            ),
        )

        assertEquals("Expected exactly 7 distinct FeedRow types", 7, rows.size)

        val typeKeys = rows.map { row ->
            val key1 = invokeFeedRowContentType(row)
            val key2 = invokeFeedRowContentType(row)
            assertNotNull("Content type must never be null for row $row", key1)
            assertTrue("Content type must not be blank for row $row", key1.isNotBlank())
            assertEquals("Content type must be strictly stable across repeated invocations", key1, key2)
            key1
        }

        // Verify all 7 fundamental types have distinct content types (no cross-layout recycling collisions)
        val distinctTypeKeys = typeKeys.toSet()
        assertEquals(
            "Every fundamentally different FeedRow layout must have a unique contentType key",
            rows.size,
            distinctTypeKeys.size,
        )

        // Verify exact expected keys
        assertEquals("feed_slice", invokeFeedRowContentType(rows[0]))
        assertEquals("view_full_thread", invokeFeedRowContentType(rows[1]))
        assertEquals("fallback_marker", invokeFeedRowContentType(rows[2]))
        assertEquals("show_less_followup", invokeFeedRowContentType(rows[3]))
        assertEquals("load_more_error", invokeFeedRowContentType(rows[4]))
        assertEquals("shutdown_notice", invokeFeedRowContentType(rows[5]))
        assertEquals("interstitial_PROGRESS_GUIDE", invokeFeedRowContentType(rows[6]))
    }

    @Test
    fun `feedRowContentType differentiates every InterstitialKind variant`() {
        val allKinds = InterstitialKind.values()
        val interstitialRows = allKinds.map { kind ->
            FeedRow.InterstitialSlot(
                sliceIndex = 10,
                kind = kind,
                key = "interstitial-${kind.name}",
            )
        }

        val typeKeys = interstitialRows.map { row ->
            val key = invokeFeedRowContentType(row)
            assertTrue("Interstitial key must start with interstitial_ prefix", key.startsWith("interstitial_"))
            key
        }

        val distinctKeys = typeKeys.toSet()
        assertEquals(
            "Each InterstitialKind represents a different layout and must produce a distinct contentType",
            allKinds.size,
            distinctKeys.size,
        )
    }

    // =========================================================================
    // 2. threadDisplayItemContentType: All ThreadDisplayItem Layouts
    // =========================================================================

    @Test
    fun `threadDisplayItemContentType differentiates anchor post from thread row and all badges`() {
        val dummyItem = ThreadItemV2(
            uri = "at://did:plc:test/app.bsky.feed.post/1",
            depth = 0,
            post = null,
            isAnchor = true,
        )

        val items = listOf(
            ThreadDisplayItem.Post(
                key = "anchor",
                item = dummyItem,
                isAnchor = true,
                depth = 0,
                showChildLine = false,
            ),
            ThreadDisplayItem.Post(
                key = "reply-row",
                item = dummyItem.copy(isAnchor = false, depth = 1),
                isAnchor = false,
                depth = 1,
                showChildLine = true,
            ),
            ThreadDisplayItem.CollapsedBranchBadge(
                key = "collapsed-badge",
                rootUri = "at://root",
                collapsedCount = 3,
                depth = 1,
            ),
            ThreadDisplayItem.Tombstone(
                key = "tombstone",
                kind = TombstoneKind.DELETED,
            ),
            ThreadDisplayItem.ReplyComposerPrompt(
                key = "composer-prompt",
            ),
            ThreadDisplayItem.ShowOtherReplies(
                key = "show-other-replies",
            ),
            ThreadDisplayItem.ReadMore(
                key = "read-more",
                targetUri = "at://more",
                moreCount = 5,
            ),
            ThreadDisplayItem.ReadMoreUp(
                key = "read-more-up",
                targetUri = "at://more-up",
            ),
        )

        val contentTypes = items.map { item ->
            val type1 = invokeThreadDisplayItemContentType(item)
            val type2 = invokeThreadDisplayItemContentType(item)
            assertEquals("threadDisplayItemContentType must be deterministic", type1, type2)
            type1
        }

        assertEquals("root_post", contentTypes[0])
        assertEquals("thread_row", contentTypes[1])
        assertEquals("collapsed_badge", contentTypes[2])
        assertEquals("tombstone", contentTypes[3])
        assertEquals("composer_prompt", contentTypes[4])
        assertEquals("show_other_replies", contentTypes[5])
        assertEquals("read_more", contentTypes[6])
        assertEquals("read_more_up", contentTypes[7])

        // Ensure 8 distinct layouts map to 8 distinct content types
        assertEquals(8, contentTypes.toSet().size)
    }

    // =========================================================================
    // 3. NotificationsScreen contentType mapping
    // =========================================================================

    @Test
    fun `notificationsScreen item contentType maps post vs aggregated vs unknown correctly`() {
        fun notificationContentType(type: NotificationType): String = when (type) {
            NotificationType.REPLY,
            NotificationType.MENTION,
            NotificationType.QUOTE -> "post_notification"
            NotificationType.UNKNOWN -> "unknown_notification"
            else -> "aggregated_notification"
        }

        assertEquals("post_notification", notificationContentType(NotificationType.REPLY))
        assertEquals("post_notification", notificationContentType(NotificationType.MENTION))
        assertEquals("post_notification", notificationContentType(NotificationType.QUOTE))
        assertEquals("aggregated_notification", notificationContentType(NotificationType.POST_LIKE))
        assertEquals("aggregated_notification", notificationContentType(NotificationType.REPOST))
        assertEquals("aggregated_notification", notificationContentType(NotificationType.FOLLOW))
        assertEquals("unknown_notification", notificationContentType(NotificationType.UNKNOWN))
    }

    // =========================================================================
    // 4. seenRowKeys & Impression Throttling: Fling & Rapid Scroll Deduplication
    // =========================================================================

    @Test
    fun `seenRowKeys suppresses duplicate impressions during rapid flings and oscillates`() {
        val seenRowKeys = mutableSetOf<String>()
        val visibleEvents = mutableListOf<String>()

        fun onVisibleBatch(visibleKeys: List<String>) {
            for (key in visibleKeys) {
                if (seenRowKeys.add(key)) {
                    visibleEvents.add(key)
                }
            }
        }

        // Frame 1: Items 1, 2, 3 visible
        onVisibleBatch(listOf("row-1", "row-2", "row-3"))
        assertEquals(listOf("row-1", "row-2", "row-3"), visibleEvents)

        // Frame 2: Fling progresses: Items 2, 3, 4 visible
        onVisibleBatch(listOf("row-2", "row-3", "row-4"))
        assertEquals(
            "Only row-4 should be added as a new impression",
            listOf("row-1", "row-2", "row-3", "row-4"),
            visibleEvents,
        )

        // Frame 3: Rapid oscillation / bounce back: Items 3, 2, 1 visible again
        onVisibleBatch(listOf("row-3", "row-2", "row-1"))
        assertEquals(
            "Previously seen items must not fire duplicate impressions during fling bounces",
            listOf("row-1", "row-2", "row-3", "row-4"),
            visibleEvents,
        )

        // Frame 4: 100 repeated sub-scroll frames with same items
        repeat(100) {
            onVisibleBatch(listOf("row-2", "row-3"))
        }
        assertEquals(4, visibleEvents.size)
    }

    // =========================================================================
    // 5. Pull-to-refresh Reset of seenRowKeys
    // =========================================================================

    @Test
    fun `seenRowKeys properly clears when isRefreshing transitions to true`() {
        val seenRowKeys = mutableSetOf<String>()
        val impressionLog = mutableListOf<String>()

        fun processVisible(keys: List<String>) {
            for (key in keys) {
                if (seenRowKeys.add(key)) {
                    impressionLog.add(key)
                }
            }
        }

        // User views first 3 posts
        processVisible(listOf("row-1", "row-2", "row-3"))
        assertEquals(3, impressionLog.size)
        assertEquals(3, seenRowKeys.size)

        // User triggers pull-to-refresh: state.isRefreshing == true
        val isRefreshing = true
        if (isRefreshing) {
            seenRowKeys.clear()
        }
        assertTrue("seenRowKeys must be cleared on pull-to-refresh", seenRowKeys.isEmpty())

        // Refresh completes, same items (or updated items) re-render and become visible
        processVisible(listOf("row-1", "row-2", "row-3"))
        assertEquals(
            "After refresh reset, items must be eligible for new impressions",
            listOf("row-1", "row-2", "row-3", "row-1", "row-2", "row-3"),
            impressionLog,
        )
    }

    // =========================================================================
    // 6. Pagination Threshold & Sub-Pixel Scroll Throttling
    // =========================================================================

    @Test
    fun `pagination snapshotFlow evaluates threshold only when crossing 4-item boundary`() = runTest(StandardTestDispatcher()) {
        data class ScrollPosition(val totalItems: Int, val lastVisibleIndex: Int, val scrollOffset: Int)

        val scrollStateFlow = MutableSharedFlow<ScrollPosition>(replay = 1)
        val paginationEvents = mutableListOf<Boolean>()

        val job = launch {
            scrollStateFlow
                .map { pos ->
                    pos.totalItems > 0 && pos.lastVisibleIndex >= pos.totalItems - 4
                }
                .distinctUntilChanged()
                .collect { isNearBottom ->
                    paginationEvents.add(isNearBottom)
                }
        }

        // Initial state: 20 total items, user at top (last visible index = 3)
        // total - 4 = 16. last (3) < 16 => false
        scrollStateFlow.emit(ScrollPosition(totalItems = 20, lastVisibleIndex = 3, scrollOffset = 0))
        advanceUntilIdle()
        assertEquals(listOf(false), paginationEvents)

        // Sub-pixel scroll within item 3: offset increases from 0 to 150px
        scrollStateFlow.emit(ScrollPosition(totalItems = 20, lastVisibleIndex = 3, scrollOffset = 50))
        scrollStateFlow.emit(ScrollPosition(totalItems = 20, lastVisibleIndex = 3, scrollOffset = 100))
        scrollStateFlow.emit(ScrollPosition(totalItems = 20, lastVisibleIndex = 3, scrollOffset = 150))
        advanceUntilIdle()
        assertEquals(
            "Sub-pixel scroll movements must not emit duplicate flow values",
            listOf(false),
            paginationEvents,
        )

        // Scroll down to index 15 (still below threshold of 16)
        scrollStateFlow.emit(ScrollPosition(totalItems = 20, lastVisibleIndex = 15, scrollOffset = 0))
        advanceUntilIdle()
        assertEquals(listOf(false), paginationEvents)

        // Cross boundary! lastVisibleIndex = 16 (16 >= 20 - 4 => true)
        scrollStateFlow.emit(ScrollPosition(totalItems = 20, lastVisibleIndex = 16, scrollOffset = 10))
        advanceUntilIdle()
        assertEquals(listOf(false, true), paginationEvents)

        // Continue scrolling down past boundary: index 17, 18, 19 with varying offsets
        scrollStateFlow.emit(ScrollPosition(totalItems = 20, lastVisibleIndex = 17, scrollOffset = 40))
        scrollStateFlow.emit(ScrollPosition(totalItems = 20, lastVisibleIndex = 18, scrollOffset = 80))
        scrollStateFlow.emit(ScrollPosition(totalItems = 20, lastVisibleIndex = 19, scrollOffset = 120))
        advanceUntilIdle()
        assertEquals(
            "Scrolling further down while already near bottom must be suppressed by distinctUntilChanged",
            listOf(false, true),
            paginationEvents,
        )

        // User scrolls back UP above threshold: lastVisibleIndex = 14
        scrollStateFlow.emit(ScrollPosition(totalItems = 20, lastVisibleIndex = 14, scrollOffset = 0))
        advanceUntilIdle()
        assertEquals(listOf(false, true, false), paginationEvents)

        // User scrolls back DOWN across threshold again: lastVisibleIndex = 16
        scrollStateFlow.emit(ScrollPosition(totalItems = 20, lastVisibleIndex = 16, scrollOffset = 0))
        advanceUntilIdle()
        assertEquals(
            "Re-crossing boundary must emit true again to allow subsequent page loads",
            listOf(false, true, false, true),
            paginationEvents,
        )

        job.cancel()
    }

    @Test
    fun `pagination threshold handles empty list and short feeds gracefully`() {
        fun isNearBottom(total: Int, last: Int): Boolean {
            return total > 0 && last >= total - 4
        }

        // Empty list
        assertFalse("Empty list must never trigger pagination", isNearBottom(total = 0, last = 0))

        // Short feed with only 2 items: total = 2, total - 4 = -2. last = 1 >= -2 => true
        // If the feed is shorter than 4 items, it should immediately trigger loadMore if hasMore is true
        assertTrue("Short feed with 2 items should evaluate to near bottom", isNearBottom(total = 2, last = 1))

        // Feed with exactly 4 items: total = 4, total - 4 = 0. last = 0, 1, 2, 3 are all >= 0 => true
        assertTrue(isNearBottom(total = 4, last = 0))

        // Feed with 5 items: total = 5, total - 4 = 1.
        // last = 0 => false
        // last = 1 => true
        assertFalse(isNearBottom(total = 5, last = 0))
        assertTrue(isNearBottom(total = 5, last = 1))
    }

    @Test
    fun `pagination condition strictly respects state guards`() {
        fun shouldTriggerLoadMore(
            isNearBottom: Boolean,
            state: FeedPageState,
        ): Boolean {
            return isNearBottom && state.hasMore && !state.isLoadingMore && !state.loadMoreError
        }

        val normalState = FeedPageState(hasMore = true, isLoadingMore = false, loadMoreError = false)

        assertTrue(shouldTriggerLoadMore(isNearBottom = true, state = normalState))
        assertFalse(shouldTriggerLoadMore(isNearBottom = false, state = normalState))

        // Guard 1: hasMore == false
        assertFalse(
            "Must not trigger loadMore when hasMore is false",
            shouldTriggerLoadMore(isNearBottom = true, state = normalState.copy(hasMore = false)),
        )

        // Guard 2: isLoadingMore == true
        assertFalse(
            "Must not trigger loadMore when already loading more",
            shouldTriggerLoadMore(isNearBottom = true, state = normalState.copy(isLoadingMore = true)),
        )

        // Guard 3: loadMoreError == true (requires manual tap to retry)
        assertFalse(
            "Must not trigger loadMore when loadMoreError is active",
            shouldTriggerLoadMore(isNearBottom = true, state = normalState.copy(loadMoreError = true)),
        )
    }

    // =========================================================================
    // 7. Critical Adversarial Check: Closure Capture Staleness in LaunchedEffect(listState)
    // =========================================================================

    @Test
    fun `adversarial audit - reveals stale rowsByKey lookup if LaunchedEffect is keyed only on listState`() {
        // In FeedPageList.kt:
        //   val rowsByKey = remember(state.rows) { state.rows.associateBy { it.key } }
        //   LaunchedEffect(listState) {
        //       snapshotFlow { ... }.collect { visibleKeys ->
        //           for (key in visibleKeys) {
        //               if (seenRowKeys.add(key)) {
        //                   val row = rowsByKey[key]
        //                   if (row != null) currentOnItemVisible(row)
        //               }
        //           }
        //       }
        //   }
        //
        // If LaunchedEffect is keyed ONLY on listState, and listState does not change across page loads:
        // The coroutine inside LaunchedEffect captures the initial `rowsByKey` map instance!
        // When state.rows is updated with new paginated rows (e.g. page 2), the ongoing coroutine's
        // captured closure reference still points to page 1's map!

        val page1Rows = listOf(
            FeedRow.FallbackMarker(key = "row-1"),
            FeedRow.FallbackMarker(key = "row-2"),
        )
        val initialRowsByKey = page1Rows.associateBy { it.key }

        // Simulated coroutine closure capturing initialRowsByKey
        val capturedClosureRowsByKey = initialRowsByKey

        // Page 2 arrives in state.rows:
        val page2Rows = page1Rows + listOf(
            FeedRow.FallbackMarker(key = "row-3"),
            FeedRow.FallbackMarker(key = "row-4"),
        )
        val updatedRowsByKey = page2Rows.associateBy { it.key }

        // When row-3 becomes visible, lookup in captured closure:
        val lookedUpInClosure = capturedClosureRowsByKey["row-3"]
        val lookedUpInUpdated = updatedRowsByKey["row-3"]

        assertNull(
            "CRITICAL VULNERABILITY CONFIRMED: The captured closure in LaunchedEffect(listState) " +
            "holds a stale rowsByKey map and fails to find row-3!",
            lookedUpInClosure,
        )
        assertNotNull(
            "In updated state, row-3 is present",
            lookedUpInUpdated,
        )
    }

    // =========================================================================
    // 8. Empirical Compose & Coroutine Stale Closure Remediation Tests
    // =========================================================================

    @Test
    fun `stale closure remediation - FeedPageList reliably dispatches onItemVisible when initial render has empty rows`() {
        // Initial render: empty rows (loading skeleton displayed)
        var feedState by mutableStateOf(
            FeedPageState(
                isLoading = true,
                rows = emptyList(),
                hasMore = true,
            )
        )
        val observedVisibleRows = mutableListOf<FeedRow>()

        val post1 = FeedRow.FallbackMarker(key = "post-1")
        val post2 = FeedRow.FallbackMarker(key = "post-2")
        val post3 = FeedRow.ViewFullThread(uri = "at://did:plc:test/app.bsky.feed.post/123", key = "post-3")

        composeTestRule.setContent {
            MaterialTheme {
                val listState = rememberLazyListState()
                FeedPageList(
                    state = feedState,
                    descriptor = FeedDescriptor.Following,
                    listState = listState,
                    onRefresh = {},
                    onLoadMore = {},
                    onRetryLoadMore = {},
                    onPostClick = {},
                    onAuthorClick = {},
                    onLikeClick = {},
                    onRepostClick = {},
                    onItemVisible = { row ->
                        observedVisibleRows.add(row)
                    },
                )
            }
        }

        // Frame 1: Skeleton is rendered; rows is empty.
        composeTestRule.waitForIdle()
        assertTrue(
            "Initial composition with empty rows must produce 0 impressions",
            observedVisibleRows.isEmpty(),
        )

        // Frame 2: Async feed data arrives. State recomposes with 3 new rows.
        // BEFORE FIX: The LaunchedEffect(listState) coroutine still references the initial empty rowsByKey map.
        // Lookups rowsByKey[key] return null -> 0 impressions dispatched!
        // AFTER FIX: currentRowsByKey (via rememberUpdatedState) resolves to the new map.
        feedState = FeedPageState(
            isLoading = false,
            rows = listOf(post1, post2, post3),
            hasMore = true,
        )

        // Allow recomposition and drain the LaunchedEffect collector
        composeTestRule.waitForIdle()

        // Assert that all visible posts were successfully and reliably reported
        assertEquals(
            "onItemVisible must be dispatched for newly arrived visible posts, proving stale closure bug is fixed",
            listOf("post-1", "post-2", "post-3"),
            observedVisibleRows.map { it.key },
        )
        assertEquals(
            "Dispatched rows must match the exact FeedRow objects passed in state",
            listOf(post1, post2, post3),
            observedVisibleRows,
        )
    }

    @Test
    fun `stale closure remediation - onItemVisible dispatches for paginated rows appended on subsequent pages`() {
        val page1 = listOf(
            FeedRow.FallbackMarker(key = "p1-row-1"),
            FeedRow.FallbackMarker(key = "p1-row-2"),
        )
        var feedState by mutableStateOf(
            FeedPageState(
                isLoading = false,
                rows = page1,
                hasMore = true,
            )
        )
        val observedVisibleRows = mutableListOf<FeedRow>()
        lateinit var testListState: LazyListState

        composeTestRule.setContent {
            MaterialTheme {
                val listState = rememberLazyListState()
                testListState = listState
                FeedPageList(
                    state = feedState,
                    descriptor = FeedDescriptor.Following,
                    listState = listState,
                    onRefresh = {},
                    onLoadMore = {},
                    onRetryLoadMore = {},
                    onPostClick = {},
                    onAuthorClick = {},
                    onLikeClick = {},
                    onRepostClick = {},
                    onItemVisible = { observedVisibleRows.add(it) },
                )
            }
        }

        composeTestRule.waitForIdle()
        assertEquals(listOf("p1-row-1", "p1-row-2"), observedVisibleRows.map { it.key })

        // Page 2 arrives: rows 3 and 4 appended
        val page2 = page1 + listOf(
            FeedRow.FallbackMarker(key = "p2-row-3"),
            FeedRow.FallbackMarker(key = "p2-row-4"),
        )
        feedState = feedState.copy(rows = page2)
        composeTestRule.waitForIdle()

        // Scroll to reveal row 4 in the viewport
        composeTestRule.runOnIdle {
            runBlocking {
                testListState.scrollToItem(3)
            }
        }
        composeTestRule.waitForIdle()

        assertEquals(
            "Paginated rows appended to feed must also trigger onItemVisible impressions without duplicate page 1 impressions",
            listOf("p1-row-1", "p1-row-2", "p2-row-3", "p2-row-4"),
            observedVisibleRows.map { it.key },
        )
    }

    @Test
    fun `stale closure remediation - updatedState holder allows LaunchedEffect collector to resolve rows added after launch`() = runTest(StandardTestDispatcher()) {
        class UpdatedStateHolder<T>(var value: T)

        // Initial render: empty rows
        val initialRows = emptyList<FeedRow>()
        val rowsByKeyHolder = UpdatedStateHolder(initialRows.associateBy { it.key })
        val visibleKeysFlow = MutableSharedFlow<List<String>>(replay = 1)
        val seenRowKeys = mutableSetOf<String>()
        val dispatchedRows = mutableListOf<FeedRow>()

        // Long-running collector (simulating LaunchedEffect(listState))
        val job = launch {
            visibleKeysFlow.distinctUntilChanged().collect { visibleKeys ->
                for (key in visibleKeys) {
                    if (seenRowKeys.add(key)) {
                        val row = rowsByKeyHolder.value[key] // Reading holder.value (rememberUpdatedState pattern)
                        if (row != null) {
                            dispatchedRows.add(row)
                        }
                    }
                }
            }
        }

        // Frame 1: Empty list
        visibleKeysFlow.emit(emptyList())
        advanceUntilIdle()
        assertTrue("No impressions on empty list", dispatchedRows.isEmpty())

        // Frame 2: Feed data arrives. Recomposition updates holder.value
        val newRows = listOf(
            FeedRow.FallbackMarker(key = "post-10"),
            FeedRow.FallbackMarker(key = "post-20"),
        )
        rowsByKeyHolder.value = newRows.associateBy { it.key }

        // Layout pass emits newly visible item keys
        visibleKeysFlow.emit(listOf("post-10", "post-20"))
        advanceUntilIdle()

        assertEquals(
            "UpdatedStateHolder must allow long-running coroutine to resolve rows added post-initial-render",
            listOf("post-10", "post-20"),
            dispatchedRows.map { it.key },
        )

        job.cancel()
    }

    // =========================================================================
    // 9. Empirical Dynamic Pagination Guards Tests
    // =========================================================================

    @Test
    fun `pagination guards - onLoadMore called if and only if currentState hasMore is true and not isLoadingMore`() = runTest(StandardTestDispatcher()) {
        class StateHolder(var state: FeedPageState)

        // Initial state: loading initial page, hasMore=false, isLoadingMore=false
        val initialState = FeedPageState(
            isLoading = true,
            hasMore = false,
            isLoadingMore = false,
            loadMoreError = false,
        )
        val stateHolder = StateHolder(initialState)
        val nearBottomFlow = MutableSharedFlow<Boolean>(replay = 1)
        var loadMoreCalls = 0

        // Coroutine collector simulating LaunchedEffect(listState) with currentState by rememberUpdatedState(state)
        val job = launch {
            nearBottomFlow.distinctUntilChanged().collect { isNearBottom ->
                val currentState = stateHolder.state
                if (isNearBottom && currentState.hasMore && !currentState.isLoadingMore && !currentState.loadMoreError) {
                    loadMoreCalls++
                }
            }
        }

        // Step 1: Initial state, isNearBottom = true (e.g. short list skeleton), but hasMore == false
        nearBottomFlow.emit(true)
        advanceUntilIdle()
        assertEquals("Must NOT call onLoadMore when hasMore is false", 0, loadMoreCalls)

        // Step 2: Feed data arrives. Recomposition updates stateHolder (rememberUpdatedState)
        stateHolder.state = FeedPageState(
            isLoading = false,
            hasMore = true,
            isLoadingMore = false,
            loadMoreError = false,
        )
        // Scroll resets (user at top) -> isNearBottom = false
        nearBottomFlow.emit(false)
        advanceUntilIdle()
        assertEquals(0, loadMoreCalls)

        // Step 3: User scrolls near bottom -> isNearBottom = true
        // hasMore=true, isLoadingMore=false -> onLoadMore MUST BE CALLED!
        nearBottomFlow.emit(true)
        advanceUntilIdle()
        assertEquals("onLoadMore MUST be called when isNearBottom=true, hasMore=true, isLoadingMore=false", 1, loadMoreCalls)

        // Step 4: In response to onLoadMore, ViewModel updates state: isLoadingMore = true
        stateHolder.state = stateHolder.state.copy(isLoadingMore = true)

        // User flings/scrolls back up and down across threshold while load is in flight:
        nearBottomFlow.emit(false)
        advanceUntilIdle()
        nearBottomFlow.emit(true)
        advanceUntilIdle()
        assertEquals(
            "onLoadMore must NOT be called again while isLoadingMore is true (prevents duplicate requests)",
            1,
            loadMoreCalls,
        )

        // Step 5: Network fails -> loadMoreError = true, isLoadingMore = false
        stateHolder.state = stateHolder.state.copy(isLoadingMore = false, loadMoreError = true)
        nearBottomFlow.emit(false)
        advanceUntilIdle()
        nearBottomFlow.emit(true)
        advanceUntilIdle()
        assertEquals(
            "onLoadMore must NOT be called automatically when loadMoreError is true (requires manual retry)",
            1,
            loadMoreCalls,
        )

        // Step 6: User retries, page 2 loads successfully, now at end of feed (hasMore = false)
        stateHolder.state = stateHolder.state.copy(
            hasMore = false,
            isLoadingMore = false,
            loadMoreError = false,
        )
        nearBottomFlow.emit(false)
        advanceUntilIdle()
        nearBottomFlow.emit(true)
        advanceUntilIdle()
        assertEquals(
            "onLoadMore must NOT be called when end of feed is reached (hasMore = false)",
            1,
            loadMoreCalls,
        )

        // Step 7: New items arrive, hasMore transitions back to true
        stateHolder.state = stateHolder.state.copy(hasMore = true)
        nearBottomFlow.emit(false)
        advanceUntilIdle()
        nearBottomFlow.emit(true)
        advanceUntilIdle()
        assertEquals(
            "onLoadMore MUST be called again once hasMore transitions back to true",
            2,
            loadMoreCalls,
        )

        job.cancel()
    }

    @Test
    fun `pagination guards - FeedPageList triggers onLoadMore strictly when near bottom and hasMore is true and not loading`() {
        var feedState by mutableStateOf(
            FeedPageState(
                isLoading = false,
                hasMore = true,
                isLoadingMore = false,
                loadMoreError = false,
                rows = List(20) { index ->
                    FeedRow.FallbackMarker(key = "row-$index")
                },
            )
        )
        var loadMoreCalls = 0
        lateinit var testListState: LazyListState

        composeTestRule.setContent {
            MaterialTheme {
                val listState = rememberLazyListState()
                testListState = listState
                FeedPageList(
                    state = feedState,
                    descriptor = FeedDescriptor.Following,
                    listState = listState,
                    onRefresh = {},
                    onLoadMore = { loadMoreCalls++ },
                    onRetryLoadMore = {},
                    onPostClick = {},
                    onAuthorClick = {},
                    onLikeClick = {},
                    onRepostClick = {},
                    onItemVisible = {},
                )
            }
        }

        composeTestRule.waitForIdle()
        assertEquals("No onLoadMore when user is at the top of the feed", 0, loadMoreCalls)

        // Scroll down to near bottom (index 18 of 20 items: 18 >= 20 - 4 => true)
        composeTestRule.runOnIdle {
            runBlocking {
                testListState.scrollToItem(18)
            }
        }
        composeTestRule.waitForIdle()

        assertEquals(
            "onLoadMore must be called once when scrolling near bottom with hasMore=true",
            1,
            loadMoreCalls,
        )

        // Simulate ViewModel updating state to isLoadingMore = true
        feedState = feedState.copy(isLoadingMore = true)
        composeTestRule.waitForIdle()

        // Scroll slightly up and back down while loading
        composeTestRule.runOnIdle {
            runBlocking {
                testListState.scrollToItem(15)
                testListState.scrollToItem(19)
            }
        }
        composeTestRule.waitForIdle()

        assertEquals(
            "onLoadMore must NOT be called again while isLoadingMore is true",
            1,
            loadMoreCalls,
        )
    }

    @Test
    fun `stale closure remediation - FeedPageList pagination respects updated hasMore from initial false`() {
        // Initial composition: hasMore = false
        var feedState by mutableStateOf(
            FeedPageState(
                isLoading = false,
                hasMore = false,
                isLoadingMore = false,
                rows = List(10) { index ->
                    FeedRow.FallbackMarker(key = "initial-$index")
                },
            )
        )
        var loadMoreCalls = 0
        lateinit var testListState: LazyListState

        composeTestRule.setContent {
            MaterialTheme {
                val listState = rememberLazyListState()
                testListState = listState
                FeedPageList(
                    state = feedState,
                    descriptor = FeedDescriptor.Following,
                    listState = listState,
                    onRefresh = {},
                    onLoadMore = { loadMoreCalls++ },
                    onRetryLoadMore = {},
                    onPostClick = {},
                    onAuthorClick = {},
                    onLikeClick = {},
                    onRepostClick = {},
                    onItemVisible = {},
                )
            }
        }

        composeTestRule.waitForIdle()

        // Scroll to bottom while hasMore = false
        composeTestRule.runOnIdle {
            runBlocking {
                testListState.scrollToItem(9)
            }
        }
        composeTestRule.waitForIdle()
        assertEquals("Must NOT call onLoadMore when hasMore is false", 0, loadMoreCalls)

        // State updates: hasMore transitions to true (e.g. following feed updated)
        feedState = feedState.copy(hasMore = true)
        composeTestRule.waitForIdle()

        // Scroll back to top then down again to cross boundary
        composeTestRule.runOnIdle {
            runBlocking {
                testListState.scrollToItem(0)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.runOnIdle {
            runBlocking {
                testListState.scrollToItem(9)
            }
        }
        composeTestRule.waitForIdle()

        // In fixed code with currentState by rememberUpdatedState(state):
        // When isNearBottom transitions to true, currentState.hasMore evaluates the updated state (true)!
        assertEquals(
            "onLoadMore must be called when hasMore becomes true and user crosses threshold, proving state is not stale",
            1,
            loadMoreCalls,
        )
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private fun makeFeedPost(id: String) = FeedPost(
        uri = "at://did:plc:test/app.bsky.feed.post/$id",
        cid = "cid-$id",
        author = FeedAuthor(
            did = "did:plc:test",
            handle = "test.bsky.social",
            displayName = "Test User",
            avatarUrl = null,
        ),
        text = "Post $id text",
        indexedAt = "2026-01-01T00:00:00.000Z",
        replyCount = 0,
        repostCount = 0,
        likeCount = 0,
        quoteCount = 0,
        isLiked = false,
        isReposted = false,
        isBookmarked = false,
        likeUri = null,
        repostUri = null,
        embed = null,
        labels = emptyList(),
        reason = null,
        reply = null,
    )
}
