package blue.catbird.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates Ahead-Of-Time (AOT) baseline profiles for Catbird Android.
 *
 * Exercises the 5 Critical User Journeys (CUJs):
 * 1. Cold Launch & Initial Display (TTID)
 * 2. Timeline Feed Fling & LazyColumn Scrolling
 * 3. Thread / Post Detail View Navigation
 * 4. Post Composer Opening & Interaction
 * 5. Conversation List & Chat Detail Scroll
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    private val targetPackage = "blue.catbird"

    @Test
    fun generateBaselineProfile() = baselineProfileRule.collect(
        packageName = targetPackage,
        includeInStartupProfile = true,
        profileBlock = {
            // CUJ 1: Cold Launch & Initial Display (TTID)
            pressHome()
            startActivityAndWait()
            device.wait(Until.hasObject(By.res("feed_list")), 5_000)

            // CUJ 2: Timeline Feed Fling & Scroll
            val feedList = device.findObject(By.res("feed_list"))
                ?: device.findObject(By.res("feed_posts_list"))
            feedList?.let {
                it.setGestureMargin(device.displayWidth / 5)
                it.fling(Direction.DOWN)
                device.waitForIdle()
                it.fling(Direction.UP)
                device.waitForIdle()
            }

            // CUJ 3: Thread / Post Detail View Navigation
            val firstPost = device.findObject(By.res("post_card"))
                ?: device.findObject(By.res("post_card_content"))
            if (firstPost != null) {
                firstPost.click()
                device.wait(Until.hasObject(By.res("thread_content")), 3_000)
                val threadContent = device.findObject(By.res("thread_content"))
                    ?: device.findObject(By.res("thread_replies_list"))
                threadContent?.let {
                    it.setGestureMargin(device.displayWidth / 5)
                    it.scroll(Direction.DOWN, 0.5f)
                    device.waitForIdle()
                }
                device.pressBack()
                device.waitForIdle()
            }

            // CUJ 4: Post Composer Opening & Interaction
            val composeFab = device.findObject(By.res("fab_compose"))
                ?: device.findObject(By.desc("Compose"))
                ?: device.findObject(By.desc("New Post"))
            if (composeFab != null) {
                composeFab.click()
                device.wait(Until.hasObject(By.res("composer_input")), 3_000)
                val composerInput = device.findObject(By.res("composer_input"))
                composerInput?.text = "Testing Catbird baseline profile compilation #catbird"
                device.waitForIdle()
                device.pressBack()
                device.waitForIdle()
            }

            // CUJ 5: Conversation List & Chat Detail Scroll
            val chatTab = device.findObject(By.desc("Chat"))
                ?: device.findObject(By.text("Chat"))
            if (chatTab != null) {
                chatTab.click()
                device.wait(Until.hasObject(By.res("conversation_list")), 3_000)
                val firstConv = device.findObject(By.res("conversation_item"))
                if (firstConv != null) {
                    firstConv.click()
                    device.wait(Until.hasObject(By.res("chat_message_list")), 3_000)
                    val chatList = device.findObject(By.res("chat_message_list"))
                    chatList?.let {
                        it.setGestureMargin(device.displayWidth / 5)
                        it.scroll(Direction.DOWN, 0.5f)
                        device.waitForIdle()
                    }
                    device.pressBack()
                    device.waitForIdle()
                }
                val homeTab = device.findObject(By.desc("Home"))
                    ?: device.findObject(By.text("Home"))
                homeTab?.click()
                device.waitForIdle()
            }
        }
    )

    @Test
    fun startupJourney() = baselineProfileRule.collect(
        packageName = targetPackage,
        includeInStartupProfile = true,
        profileBlock = {
            pressHome()
            startActivityAndWait()
            device.wait(Until.hasObject(By.res("feed_list")), 5_000)
        }
    )

    @Test
    fun feedScrollJourney() = baselineProfileRule.collect(
        packageName = targetPackage,
        includeInStartupProfile = false,
        profileBlock = {
            pressHome()
            startActivityAndWait()
            device.wait(Until.hasObject(By.res("feed_list")), 5_000)
            val feedList = device.findObject(By.res("feed_list"))
                ?: device.findObject(By.res("feed_posts_list"))
            feedList?.let {
                it.setGestureMargin(device.displayWidth / 5)
                it.fling(Direction.DOWN)
                device.waitForIdle()
                it.fling(Direction.UP)
                device.waitForIdle()
            }
        }
    )
}
