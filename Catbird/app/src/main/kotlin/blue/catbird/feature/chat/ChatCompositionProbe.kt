package blue.catbird.feature.chat

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Test seam for recomposition regressions in the chat screens. Null in production (one
 * CompositionLocal read per scope); tests provide a callback and count how often the
 * screen root and message rows recompose while the user types.
 */
internal enum class ChatCompositionProbe { SCREEN_ROOT, MESSAGE_ROW }

internal val LocalChatCompositionProbe = staticCompositionLocalOf<((ChatCompositionProbe) -> Unit)?> { null }
