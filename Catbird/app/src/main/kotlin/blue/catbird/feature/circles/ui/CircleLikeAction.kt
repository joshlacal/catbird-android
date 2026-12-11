package blue.catbird.feature.circles.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.feature.circles.data.CirclePostItem

@Composable
internal fun CircleLikeAction(
    item: CirclePostItem,
    status: CircleLikeStatus?,
    loading: Boolean,
    onClick: (String) -> Unit,
) {
    val post = item.post ?: return
    Column(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp)) {
        TextButton(
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            enabled = !loading && status != CircleLikeStatus.Pending,
            onClick = { onClick(item.uri) },
        ) {
            Text(stringResource(if (post.isLiked) R.string.circle_unlike else R.string.circle_like, post.likeCount))
        }
        if (status == CircleLikeStatus.Failed) {
            Text(stringResource(R.string.circle_like_failed), color = MaterialTheme.colorScheme.error)
        }
    }
}
