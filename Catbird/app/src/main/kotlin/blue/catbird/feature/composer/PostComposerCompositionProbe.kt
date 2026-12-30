package blue.catbird.feature.composer

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Test seam for recomposition regressions in [PostComposerScreen]. Null in production (one
 * CompositionLocal read per scope); tests provide a callback and count how often the
 * screen root, top bar, and inactive thread cards recompose while the user types.
 */
internal enum class PostComposerCompositionProbe {
    SCREEN_ROOT,
    TOP_BAR,
    INACTIVE_POST_CARD,
}

internal val LocalPostComposerCompositionProbe =
    staticCompositionLocalOf<((PostComposerCompositionProbe) -> Unit)?> { null }
