package blue.catbird.feature.video

/**
 * Playback intent for one vertical-feed page. Kept pure so the rules are unit-tested:
 * a page plays only while it is the current page, the user has not paused it, and the
 * app is in the foreground. Leaving a page clears the user pause so returning to it plays.
 */
data class VideoFeedPlaybackState(
    val isActivePage: Boolean = false,
    val userPaused: Boolean = false,
    val lifecyclePaused: Boolean = false,
) {
    val shouldPlay: Boolean get() = isActivePage && !userPaused && !lifecyclePaused

    /** Show the centered play glyph only for a deliberate pause on the visible page. */
    val showsPausedIndicator: Boolean get() = isActivePage && userPaused

    fun onPageActiveChanged(active: Boolean): VideoFeedPlaybackState =
        copy(isActivePage = active, userPaused = if (active) userPaused else false)

    fun onTogglePlayPause(): VideoFeedPlaybackState =
        if (isActivePage) copy(userPaused = !userPaused) else this

    /** ON_PAUSE / ON_STOP: the app left the foreground, so no audio may keep playing. */
    fun onLifecyclePaused(): VideoFeedPlaybackState = copy(lifecyclePaused = true)

    fun onLifecycleResumed(): VideoFeedPlaybackState = copy(lifecyclePaused = false)
}
