package blue.catbird.ui.video.pip

import android.os.Looper
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Drives the real manager with a real ExoPlayer: the platform side of the reducer. */
@RunWith(RobolectricTestRunner::class)
class VideoPipManagerHandoffTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var manager: VideoPipManager
    private lateinit var player: ExoPlayer

    @Before
    fun setUp() {
        manager = VideoPipManager(context)
        player = ExoPlayer.Builder(context).setLooper(Looper.getMainLooper()).build()
    }

    @After
    fun tearDown() {
        player.release()
    }

    @Test
    fun dialogDetachDuringPip_keepsRemoteControlsWorking() {
        manager.registerPlayer(player)
        manager.onPipModeChanged(true)
        manager.detachOwner(player)

        assertSame(player, manager.activePlayer)
        assertTrue(manager.state.value.showsPipSurface)

        manager.togglePlayPause()
        assertTrue(player.playWhenReady)
        manager.togglePlayPause()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(player.playWhenReady)
    }

    @Test
    fun closingPip_pausesAndReleasesReference() {
        manager.registerPlayer(player)
        manager.onPipModeChanged(true)
        manager.detachOwner(player)
        player.playWhenReady = true

        manager.onPipModeChanged(false)
        manager.onActivityStopped()

        assertNull(manager.activePlayer)
        assertFalse(player.playWhenReady)
        assertFalse(manager.isInPipMode.value)
    }

    @Test
    fun accountShellDisposed_pausesAndDropsPlayer() {
        manager.registerPlayer(player)
        manager.onPipModeChanged(true)
        manager.detachOwner(player)
        player.playWhenReady = true

        manager.onAccountShellDisposed(activity = null)

        assertNull(manager.activePlayer)
        assertFalse(player.playWhenReady)
        assertFalse(manager.state.value.showsPipSurface)
    }

    @Test
    fun detachOutsidePip_clearsImmediately() {
        manager.registerPlayer(player)
        manager.detachOwner(player)
        assertNull(manager.activePlayer)
    }
}
