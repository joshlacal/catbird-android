package blue.catbird.feature.chat.workspaces

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import blue.catbird.theme.LocalCatbirdSemanticColors

/**
 * Meaning of a channel badge, notice or card. Mirrors the tones of the iOS design kit, where a
 * tinted fill and its icon carry the color and the words stay in the regular text color.
 */
internal enum class ChannelTone {
    NEUTRAL,
    ACCENT,
    SUCCESS,
    WARNING,
}

@Immutable
internal data class ChannelToneColors(
    val container: Color,
    val content: Color,
    val icon: Color,
)

private const val TINTED_FILL_ALPHA = 0.14f

@Composable
@ReadOnlyComposable
internal fun channelToneColors(tone: ChannelTone): ChannelToneColors {
    val scheme = MaterialTheme.colorScheme
    val semantic = LocalCatbirdSemanticColors.current
    return when (tone) {
        ChannelTone.NEUTRAL ->
            ChannelToneColors(
                container = scheme.surfaceContainerHigh,
                content = scheme.onSurfaceVariant,
                icon = scheme.onSurfaceVariant,
            )
        ChannelTone.ACCENT ->
            ChannelToneColors(
                container = scheme.primaryContainer,
                content = scheme.onPrimaryContainer,
                icon = scheme.onPrimaryContainer,
            )
        ChannelTone.SUCCESS -> tintedTone(semantic.success, scheme.surfaceContainerLow, scheme.onSurface)
        ChannelTone.WARNING -> tintedTone(semantic.warning, scheme.surfaceContainerLow, scheme.onSurface)
    }
}

private fun tintedTone(
    tint: Color,
    base: Color,
    content: Color,
): ChannelToneColors =
    ChannelToneColors(
        container = tint.copy(alpha = TINTED_FILL_ALPHA).compositeOver(base),
        content = content,
        icon = tint,
    )
