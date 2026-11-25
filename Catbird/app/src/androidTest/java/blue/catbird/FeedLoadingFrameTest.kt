package blue.catbird

import android.animation.ValueAnimator
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.feed.FeedCardSkeleton
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A real-window frame capture of the five loading rows used by FeedPageList. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 31)
class FeedLoadingFrameTest {
    @Test
    fun captureLoadingFrames() {
        assumeTrue("The frame capture requires system animations", ValueAnimator.areAnimatorsEnabled())
        val handlerThread = HandlerThread("feed-frame-metrics").apply { start() }
        val samples = ArrayList<String>()
        val firstFrame = CountDownLatch(1)
        val handler = Handler(handlerThread.looper)
        var firstVsync = 0L
        val listener = Window.OnFrameMetricsAvailableListener { _, frame, missedReports ->
            val vsync = frame.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
            if (firstVsync == 0L) {
                firstVsync = vsync
                firstFrame.countDown()
            }
            val elapsed = vsync - firstVsync
            if (elapsed in 0L..5_000_000_000L) {
                val draw = frame.getMetric(FrameMetrics.DRAW_DURATION)
                val total = frame.getMetric(FrameMetrics.TOTAL_DURATION)
                val deadline = frame.getMetric(FrameMetrics.DEADLINE)
                val layout = frame.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION)
                val sync = frame.getMetric(FrameMetrics.SYNC_DURATION)
                val command = frame.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION)
                val swap = frame.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION)
                val gpu = frame.getMetric(FrameMetrics.GPU_DURATION)
                samples.add("$elapsed,$draw,$total,$deadline,$missedReports,$layout,$sync,$command,$swap,$gpu")
            }
        }
        try {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.window.addOnFrameMetricsAvailableListener(listener, handler)
                    activity.setContent {
                        CatbirdTheme(darkTheme = false, dynamicColor = false) {
                            Surface { FeedCardSkeleton(count = 5) }
                        }
                    }
                }
                assertTrue("The loading window never drew", firstFrame.await(30, TimeUnit.SECONDS))
                // A fixed interval also measures the work avoided when a loading animation settles.
                SystemClock.sleep(5_000)
                scenario.onActivity { it.window.removeOnFrameMetricsAvailableListener(listener) }
                val drained = CountDownLatch(1)
                handler.post { drained.countDown() }
                assertTrue("Frame metrics handler stalled", drained.await(5, TimeUnit.SECONDS))
                val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
                File(cache, "feed-loading-frames.csv").printWriter().use { writer ->
                    writer.println("elapsed_ns,draw_ns,total_ns,deadline_ns,dropped_reports,layout_ns,sync_ns,command_ns,swap_ns,gpu_ns")
                    samples.forEach(writer::println)
                }
            }
        } finally {
            handlerThread.quitSafely()
        }
    }
}

@RunWith(AndroidJUnit4::class)
class FeedLoadingSemanticsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun exposesOneIndeterminateIndicatorWhileScrolling() {
        compose.setContent {
            CatbirdTheme {
                Surface(modifier = Modifier.height(240.dp)) { FeedCardSkeleton(count = 5) }
            }
        }
        val indicator = SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo,
            ProgressBarRangeInfo.Indeterminate,
        )
        compose.onNode(indicator).assertIsDisplayed().performScrollToIndex(4)
        compose.onNode(indicator).assertIsDisplayed()
    }
}
