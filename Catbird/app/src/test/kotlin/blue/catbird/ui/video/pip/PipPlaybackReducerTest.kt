package blue.catbird.ui.video.pip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PipPlaybackReducerTest {
    private fun run(
        vararg events: PipEvent,
        from: PipPlaybackState = PipPlaybackState(),
    ): Pair<PipPlaybackState, List<Set<PipEffect>>> {
        var state = from
        val effects = mutableListOf<Set<PipEffect>>()
        events.forEach {
            val t = PipPlaybackReducer.reduce(state, it)
            state = t.state
            effects += t.effects
        }
        return state to effects
    }

    private val register = PipEvent.Register("dialog", isPlaying = true)

    @Test
    fun dialogDismissedForPip_keepsPlayerRegistered() {
        val (state, effects) = run(register, PipEvent.RequestPip, PipEvent.Unregister("dialog"), PipEvent.PipModeChanged(true))
        assertEquals("dialog", state.owner)
        assertFalse(state.ownerAttached)
        assertTrue(state.inPip)
        assertTrue(state.showsPipSurface)
        assertTrue(effects.none { PipEffect.CLEAR_REGISTRATION in it })
    }

    @Test
    fun dismissWithoutPip_clearsRegistration() {
        val (state, effects) = run(register, PipEvent.Unregister("dialog"))
        assertNull(state.owner)
        assertEquals(setOf(PipEffect.CLEAR_REGISTRATION), effects.last())
    }

    @Test
    fun pipRefused_dropsDetachedOwner() {
        val (state, effects) = run(register, PipEvent.RequestPip, PipEvent.Unregister("dialog"), PipEvent.PipEnterFailed)
        assertNull(state.owner)
        assertTrue(PipEffect.CLEAR_REGISTRATION in effects.last())
    }

    @Test
    fun remoteTogglePausesThenResumes() {
        val (paused, e1) = run(register, PipEvent.RequestPip, PipEvent.PipModeChanged(true), PipEvent.TogglePlayPause)
        assertFalse(paused.isPlaying)
        assertEquals(setOf(PipEffect.PAUSE), e1.last())
        val (resumed, e2) = run(PipEvent.TogglePlayPause, from = paused)
        assertTrue(resumed.isPlaying)
        assertEquals(setOf(PipEffect.PLAY), e2.last())
    }

    @Test
    fun toggleWithoutPlayer_isNoOp() {
        val (state, effects) = run(PipEvent.TogglePlayPause)
        assertEquals(PipPlaybackState(), state)
        assertTrue(effects.single().isEmpty())
    }

    @Test
    fun closingPipWindow_pausesAndClears() {
        val inPip = run(register, PipEvent.RequestPip, PipEvent.Unregister("dialog"), PipEvent.PipModeChanged(true)).first
        val (state, effects) = run(PipEvent.PipModeChanged(false), PipEvent.ActivityStopped, from = inPip)
        assertNull(state.owner)
        assertFalse(state.inPip)
        assertEquals(setOf(PipEffect.CLEAR_REGISTRATION, PipEffect.PAUSE), effects.last())
    }

    @Test
    fun closingPipWindow_stopBeforeModeCallback_pausesAndClears() {
        val inPip = run(register, PipEvent.RequestPip, PipEvent.Unregister("dialog"), PipEvent.PipModeChanged(true)).first
        val (state, effects) = run(PipEvent.ActivityStopped, PipEvent.PipModeChanged(false), from = inPip)
        assertNull(state.owner)
        assertTrue(effects.first().isEmpty())
        assertEquals(setOf(PipEffect.CLEAR_REGISTRATION, PipEffect.PAUSE), effects.last())
    }

    @Test
    fun expandingPipBackToApp_clearsWithoutPausing() {
        val inPip = run(register, PipEvent.RequestPip, PipEvent.Unregister("dialog"), PipEvent.PipModeChanged(true)).first
        val (state, effects) = run(PipEvent.PipModeChanged(false), PipEvent.ActivityResumed, from = inPip)
        assertNull(state.owner)
        assertEquals(setOf(PipEffect.CLEAR_REGISTRATION), effects.last())
    }

    @Test
    fun lifecycleStopOutsidePip_pausesButKeepsAttachedOwner() {
        val (state, effects) = run(register, PipEvent.ActivityStopped)
        assertEquals("dialog", state.owner)
        assertEquals(setOf(PipEffect.PAUSE), effects.last())
    }

    @Test
    fun lifecycleStopInPip_keepsPlaying() {
        val (_, effects) = run(register, PipEvent.RequestPip, PipEvent.PipModeChanged(true), PipEvent.ActivityStopped)
        assertTrue(effects.last().isEmpty())
    }

    @Test
    fun switchItem_staleDisposeDoesNotDropNewPlayer() {
        val (state, effects) = run(register, PipEvent.Register("next", isPlaying = false), PipEvent.Unregister("dialog"))
        assertEquals("next", state.owner)
        assertTrue(state.ownerAttached)
        assertTrue(effects.last().isEmpty())
    }

    @Test
    fun accountSwitchInPip_pausesClearsAndExitsPip() {
        val inPip = run(register, PipEvent.RequestPip, PipEvent.Unregister("dialog"), PipEvent.PipModeChanged(true)).first
        val (state, effects) = run(PipEvent.ShellDisposed, from = inPip)
        assertNull(state.owner)
        assertFalse(state.showsPipSurface)
        assertEquals(setOf(PipEffect.PAUSE, PipEffect.CLEAR_REGISTRATION, PipEffect.EXIT_PIP), effects.last())
    }

    @Test
    fun accountSwitchOutsidePip_pausesAndClearsOnly() {
        val (_, effects) = run(register, PipEvent.ShellDisposed)
        assertEquals(setOf(PipEffect.PAUSE, PipEffect.CLEAR_REGISTRATION), effects.last())
    }

    @Test
    fun ownerReleasingItsPlayerInPip_exitsPip() {
        val (state, effects) = run(register, PipEvent.PipModeChanged(true), PipEvent.Unregister("dialog", ownerReleasesPlayer = true))
        assertNull(state.owner)
        assertEquals(setOf(PipEffect.CLEAR_REGISTRATION, PipEffect.EXIT_PIP), effects.last())
    }

    @Test
    fun autoEnteredPipWithAttachedOwner_doesNotDrawOverlay() {
        val (state, _) = run(register, PipEvent.PipModeChanged(true))
        assertFalse(state.showsPipSurface)
    }
}
