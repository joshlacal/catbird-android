package blue.catbird.ui.video.pip

/**
 * Picture-in-Picture hand-off state, kept free of Android types so every transition is
 * unit-testable. [VideoPipManager] feeds platform callbacks in as [PipEvent]s and applies
 * the returned [PipEffect]s to the real player and activity.
 *
 * The rule that fixes the broken hand-off: a player stays registered while PiP is pending
 * or showing, even after the composable that registered it (the fullscreen dialog) has left
 * composition. Registration is only dropped once PiP has ended and the activity either
 * stopped (PiP closed: pause too) or resumed (PiP expanded back into the app).
 */
data class PipPlaybackState(
    /** Token of the UI that registered the current player, or null when none is registered. */
    val owner: String? = null,
    /** False once the owning UI has left composition while PiP keeps the player alive. */
    val ownerAttached: Boolean = false,
    /** A PiP entry was requested and the system has not reported the mode change yet. */
    val handoffPending: Boolean = false,
    val inPip: Boolean = false,
    val isPlaying: Boolean = false,
    /** The activity stopped while still in PiP (some OEMs stop before the PiP-exit callback). */
    val stoppedInPip: Boolean = false,
    /** PiP ended; waiting for stop (closed) or resume (expanded) to decide what to do. */
    val pipExitPending: Boolean = false,
) {
    /** PiP is showing a player whose own screen is gone, so MainActivity must draw it. */
    val showsPipSurface: Boolean get() = inPip && owner != null && !ownerAttached
}

sealed interface PipEvent {
    data class Register(
        val owner: String,
        val isPlaying: Boolean,
    ) : PipEvent

    /**
     * The owning UI left composition. [ownerReleasesPlayer] is true when the owner is about
     * to release the player itself, so it can never be kept alive for PiP.
     */
    data class Unregister(
        val owner: String,
        val ownerReleasesPlayer: Boolean = false,
    ) : PipEvent

    data object RequestPip : PipEvent

    data object PipEnterFailed : PipEvent

    data class PipModeChanged(
        val inPip: Boolean,
    ) : PipEvent

    data class PlayingChanged(
        val isPlaying: Boolean,
    ) : PipEvent

    data object TogglePlayPause : PipEvent

    data object ActivityStopped : PipEvent

    data object ActivityResumed : PipEvent

    /** The signed-in account shell was torn down (account switch or sign-out). */
    data object ShellDisposed : PipEvent
}

enum class PipEffect {
    PLAY,
    PAUSE,

    /** Drop the player reference and its listener. */
    CLEAR_REGISTRATION,

    /** Close the PiP window. */
    EXIT_PIP,
}

data class PipTransition(
    val state: PipPlaybackState,
    val effects: Set<PipEffect> = emptySet(),
)

object PipPlaybackReducer {
    fun reduce(
        state: PipPlaybackState,
        event: PipEvent,
    ): PipTransition =
        when (event) {
            is PipEvent.Register ->
                PipTransition(
                    PipPlaybackState(
                        owner = event.owner,
                        ownerAttached = true,
                        inPip = state.inPip,
                        isPlaying = event.isPlaying,
                        stoppedInPip = state.stoppedInPip,
                    ),
                )

            is PipEvent.Unregister -> onUnregister(state, event)

            PipEvent.RequestPip ->
                if (state.owner == null) PipTransition(state) else PipTransition(state.copy(handoffPending = true))

            PipEvent.PipEnterFailed -> onPipEnterFailed(state)

            is PipEvent.PipModeChanged -> onPipModeChanged(state, event)

            is PipEvent.PlayingChanged -> PipTransition(state.copy(isPlaying = event.isPlaying))

            PipEvent.TogglePlayPause -> onTogglePlayPause(state)

            PipEvent.ActivityStopped -> onActivityStopped(state)

            PipEvent.ActivityResumed ->
                if (state.pipExitPending) cleared(state) else PipTransition(state.copy(stoppedInPip = false))

            PipEvent.ShellDisposed -> onShellDisposed(state)
        }

    private fun onUnregister(
        state: PipPlaybackState,
        event: PipEvent.Unregister,
    ): PipTransition =
        when {
            // A stale dispose from a previous item must not drop the newer registration.
            event.owner != state.owner -> PipTransition(state)
            event.ownerReleasesPlayer ->
                if (state.inPip || state.handoffPending) cleared(state, PipEffect.EXIT_PIP) else cleared(state)
            state.inPip || state.handoffPending -> PipTransition(state.copy(ownerAttached = false))
            else -> cleared(state)
        }

    private fun onPipEnterFailed(state: PipPlaybackState): PipTransition {
        val next = state.copy(handoffPending = false)
        return if (next.owner != null && !next.ownerAttached && !next.inPip) cleared(next) else PipTransition(next)
    }

    private fun onPipModeChanged(
        state: PipPlaybackState,
        event: PipEvent.PipModeChanged,
    ): PipTransition =
        if (event.inPip) {
            PipTransition(state.copy(inPip = true, handoffPending = false, pipExitPending = false))
        } else {
            val next = state.copy(inPip = false, handoffPending = false)
            when {
                next.owner == null || next.ownerAttached -> PipTransition(next.copy(stoppedInPip = false))
                next.stoppedInPip -> cleared(next, PipEffect.PAUSE)
                else -> PipTransition(next.copy(pipExitPending = true))
            }
        }

    private fun onTogglePlayPause(state: PipPlaybackState): PipTransition =
        when {
            state.owner == null -> PipTransition(state)
            state.isPlaying -> PipTransition(state.copy(isPlaying = false), setOf(PipEffect.PAUSE))
            else -> PipTransition(state.copy(isPlaying = true), setOf(PipEffect.PLAY))
        }

    private fun onActivityStopped(state: PipPlaybackState): PipTransition =
        when {
            state.inPip -> PipTransition(state.copy(stoppedInPip = true))
            state.pipExitPending -> cleared(state, PipEffect.PAUSE)
            state.owner != null -> PipTransition(state.copy(isPlaying = false), setOf(PipEffect.PAUSE))
            else -> PipTransition(state)
        }

    private fun onShellDisposed(state: PipPlaybackState): PipTransition =
        if (state.owner == null) {
            PipTransition(state)
        } else {
            val effects =
                buildSet {
                    add(PipEffect.PAUSE)
                    add(PipEffect.CLEAR_REGISTRATION)
                    if (state.inPip || state.handoffPending) add(PipEffect.EXIT_PIP)
                }
            PipTransition(PipPlaybackState(inPip = state.inPip), effects)
        }

    private fun cleared(
        state: PipPlaybackState,
        vararg extra: PipEffect,
    ): PipTransition =
        PipTransition(
            PipPlaybackState(inPip = state.inPip),
            setOf(PipEffect.CLEAR_REGISTRATION) + extra,
        )
}
