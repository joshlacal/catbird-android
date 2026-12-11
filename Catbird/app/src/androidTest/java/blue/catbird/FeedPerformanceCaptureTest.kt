package blue.catbird

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import blue.catbird.data.feed.FeedPageState
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.feed.FeedRow
import blue.catbird.domain.feed.FeedSlice
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedImage
import blue.catbird.domain.model.FeedPost
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.feed.FeedPageList
import blue.catbird.ui.lightbox.LightboxController
import blue.catbird.ui.lightbox.LocalLightboxController
import coil3.decode.DataSource
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Enable with `-e captureFeedPerformance true`. CSVs are in the target application's cache. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.S)
class FeedPerformanceCaptureTest {
    @Test
    fun scrollPopulatedFeedAndMeasureImageLoads() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("captureFeedPerformance") == "true")
        val context = instrumentation.targetContext
        val artwork = File(context.cacheDir, "feed-profile.webp")
        context.resources.openRawResource(R.drawable.bird_companion_rest).use { source ->
            artwork.outputStream().use(source::copyTo)
        }
        val imageUri = artwork.toURI().toString()
        val rows =
            (0 until 100).map { index ->
                val post = fixturePost(index, imageUri)
                val slice = FeedSlice(post.uri, listOf(post), post.uri, isIncompleteThread = false)
                FeedRow.Slice(slice, 0, showReplyTo = false, key = post.uri)
            }
        val state = FeedPageState(rows = rows, hasMore = false)
        captureScroll(context, state)
        captureImageLoads(context, artwork)
    }

    private fun captureScroll(
        context: Context,
        state: FeedPageState,
    ) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ready = CountDownLatch(1)
        val frames = mutableListOf<String>()
        val listener =
            Window.OnFrameMetricsAvailableListener { _, frame, missed ->
                val total = frame.getMetric(FrameMetrics.TOTAL_DURATION)
                val deadline = frame.getMetric(FrameMetrics.DEADLINE)
                frames += "$total,$deadline,$missed"
            }
        lateinit var listState: LazyListState
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val lightbox = LightboxController()
                activity.setContent {
                    CompositionLocalProvider(LocalLightboxController provides lightbox) {
                        CatbirdTheme(dynamicColor = false) {
                            listState = rememberLazyListState()
                            FeedPageList(
                                state = state,
                                descriptor = FeedDescriptor.Following,
                                listState = listState,
                                onRefresh = {},
                                onLoadMore = {},
                                onRetryLoadMore = {},
                                onPostClick = {},
                                onAuthorClick = {},
                                onLikeClick = {},
                                onRepostClick = {},
                                modifier = Modifier.onGloballyPositioned { ready.countDown() },
                            )
                        }
                    }
                }
            }
            assertTrue(ready.await(30, TimeUnit.SECONDS))
            val device = UiDevice.getInstance(instrumentation)
            val composeWindows = Recomposer.runningRecomposers.value
            assertTrue(composeWindows.isNotEmpty())
            val initial = composeWindows.sumOf { it.changeCount }
            scenario.onActivity { it.window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper())) }
            try {
                repeat(8) {
                    val x = device.displayWidth / 2
                    assertTrue(device.swipe(x, device.displayHeight * 3 / 4, x, device.displayHeight / 4, 32))
                }
            } finally {
                scenario.onActivity { it.window.removeOnFrameMetricsAvailableListener(listener) }
            }
            scenario.onActivity {
                assertTrue("The feed did not scroll", listState.firstVisibleItemIndex > 0)
                assertTrue(frames.isNotEmpty())
                writeScrollMetrics(context, composeWindows.sumOf { it.changeCount } - initial, listState.firstVisibleItemIndex, frames)
            }
        }
    }

    private fun writeScrollMetrics(
        context: Context,
        recompositionPasses: Long,
        firstVisibleRow: Int,
        frames: List<String>,
    ) {
        File(context.cacheDir, "feed-scroll-summary.csv").writeText(
            "applied_recomposition_passes,first_visible_row\n$recompositionPasses,$firstVisibleRow\n",
        )
        File(context.cacheDir, "feed-scroll-frames.csv").printWriter().use { output ->
            output.println("total_ns,deadline_ns,dropped_reports")
            frames.forEach(output::println)
        }
    }

    private fun captureImageLoads(
        context: Context,
        artwork: File,
    ) {
        File(context.cacheDir, "feed-image-requests.csv").printWriter().use { output ->
            output.println("run,load,source,elapsed_ns")
            repeat(8) { iteration ->
                val request =
                    ImageRequest
                        .Builder(context)
                        .data(artwork)
                        .size(300, 300)
                        .memoryCacheKey(UUID.randomUUID().toString())
                        .build()
                for (load in listOf("cold", "warm")) {
                    val start = SystemClock.elapsedRealtimeNanos()
                    val result = runBlocking { context.imageLoader.execute(request) } as SuccessResult
                    val elapsed = SystemClock.elapsedRealtimeNanos() - start
                    if (load == "warm") assertEquals(DataSource.MEMORY_CACHE, result.dataSource)
                    output.println("$iteration,$load,${result.dataSource},$elapsed")
                }
            }
        }
    }

    private fun fixturePost(
        index: Int,
        imageUri: String,
    ): FeedPost {
        val uri = "at://did:example:field/app.bsky.feed.post/$index"
        val image = FeedImage(imageUri, imageUri, "Field sketch", 1 to 1)
        return FeedPost(
            uri = uri,
            cid = "post-$index",
            author = FeedAuthor("did:example:field", "field.example", "Field notes", null),
            text = "Field observation $index. A flock crossed the marsh and settled along the far bank.",
            indexedAt = "2026-11-24T12:00:00Z",
            replyCount = index,
            repostCount = 2,
            likeCount = 12,
            quoteCount = 1,
            isLiked = false,
            isReposted = false,
            isBookmarked = false,
            likeUri = null,
            repostUri = null,
            embed = if (index % 3 == 0) FeedEmbed.Images(listOf(image)) else null,
            reason = null,
            reply = null,
        )
    }
}
