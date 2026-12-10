package blue.catbird.feature.video

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoFeedPlaybackStateTest {
    private val active = VideoFeedPlaybackState().onPageActiveChanged(true)

    @Test
    fun activePagePlays_inactiveDoesNot() {
        assertTrue(active.shouldPlay)
        assertFalse(VideoFeedPlaybackState().shouldPlay)
    }

    @Test
    fun tapPausesAndResumes() {
        val paused = active.onTogglePlayPause()
        assertFalse(paused.shouldPlay)
        assertTrue(paused.showsPausedIndicator)
        assertTrue(paused.onTogglePlayPause().shouldPlay)
    }

    @Test
    fun tapOnInactivePage_isIgnored() {
        val inactive = VideoFeedPlaybackState()
        assertFalse(inactive.onTogglePlayPause().userPaused)
    }

    @Test
    fun backgroundingPauses_resumeRestoresOnlyIfNotUserPaused() {
        val bg = active.onLifecyclePaused()
        assertFalse(bg.shouldPlay)
        assertTrue(bg.onLifecycleResumed().shouldPlay)

        val userPausedBg = active.onTogglePlayPause().onLifecyclePaused().onLifecycleResumed()
        assertFalse(userPausedBg.shouldPlay)
    }

    @Test
    fun leavingPageClearsUserPause() {
        val back = active.onTogglePlayPause().onPageActiveChanged(false).onPageActiveChanged(true)
        assertTrue(back.shouldPlay)
        assertFalse(back.showsPausedIndicator)
    }
}
