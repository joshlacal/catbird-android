package blue.catbird.feature.chat.components

import android.view.ContextThemeWrapper
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.emoji2.emojipicker.EmojiPickerView

@Composable
internal fun ChatEmojiPicker(
    onEmojiSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnEmojiSelected by rememberUpdatedState(onEmojiSelected)
    val surfaceColor = MaterialTheme.colorScheme.surface
    val isDarkTheme = surfaceColor.luminance() < 0.5f
    val themeResId =
        if (isDarkTheme) {
            com.google.android.material.R.style.Theme_Material3_Dark_NoActionBar
        } else {
            com.google.android.material.R.style.Theme_Material3_Light_NoActionBar
        }

    key(isDarkTheme) {
        AndroidView(
            modifier =
                modifier
                    .fillMaxWidth()
                    .height(EMOJI_PICKER_HEIGHT),
            factory = { context ->
                EmojiPickerView(ContextThemeWrapper(context, themeResId)).apply {
                    setBackgroundColor(surfaceColor.toArgb())
                    setOnEmojiPickedListener { item ->
                        currentOnEmojiSelected(item.emoji)
                    }
                }
            },
            update = { view ->
                view.setBackgroundColor(surfaceColor.toArgb())
                view.setOnEmojiPickedListener { item ->
                    currentOnEmojiSelected(item.emoji)
                }
            },
        )
    }
}

private val EMOJI_PICKER_HEIGHT = 380.dp
