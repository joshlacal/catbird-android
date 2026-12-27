package blue.catbird.feature.composer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.canMovePhotos

@Composable
internal fun ComposerPhotoFrame(
    post: ComposerPostDraft,
    position: Int,
    onMove: ((String, Int) -> Unit)?,
    actions: @Composable ColumnScope.() -> Unit,
    photo: @Composable BoxScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            modifier = Modifier.width(164.dp),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.size(164.dp, 120.dp), content = photo)
                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                actions()
            }
        }
        if (onMove != null && post.canMovePhotos) {
            val image = post.images[position]
            val number = position + 1
            val count = post.images.size

            Row(
                modifier = Modifier.width(164.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalIconButton(onClick = { onMove(image.id, -1) }, enabled = position > 0, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.composer_photo_earlier, number, count))
                }
                Text(number.toString(), Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelLarge)
                FilledTonalIconButton(onClick = { onMove(image.id, 1) }, enabled = number < count, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, stringResource(R.string.composer_photo_later, number, count))
                }
            }
        }
    }
}

// Wait for the new keyed row to lay out. Scrolling in the click handler can anchor
// the old neighbor first and then hide the moved photo when the new order arrives.
@Composable
internal fun rememberPhotoMover(
    post: ComposerPostDraft,
    scroll: LazyListState,
    onMove: ((String, Int) -> Unit)?,
): ((String, Int) -> Unit)? {
    var movedId by remember(post.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(post.images) {
        val id = movedId ?: return@LaunchedEffect
        withFrameNanos { }
        val index = post.images.indexOfFirst { it.id == id }
        if (index >= 0 && !scroll.fullyVisible(index)) scroll.scrollToItem(index)
        movedId = null
    }
    if (onMove == null) return null
    return { id, offset ->
        movedId = id
        onMove(id, offset)
    }
}

private fun LazyListState.fullyVisible(index: Int): Boolean {
    val layout = layoutInfo
    val item = layout.visibleItemsInfo.firstOrNull { it.index == index } ?: return false
    return item.offset >= layout.viewportStartOffset && item.offset + item.size <= layout.viewportEndOffset
}
