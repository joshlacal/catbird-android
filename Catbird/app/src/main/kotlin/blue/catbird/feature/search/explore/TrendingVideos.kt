package blue.catbird.feature.search.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.feature.video.VideoFeedItem
import blue.catbird.feature.video.VideoFeedUiState
import blue.catbird.services.moderation.ModerationUi
import coil3.compose.AsyncImage

private const val PREVIEW_COUNT = 10

internal data class VideoPreview(
    val uri: String,
    val handle: String,
    val thumbnail: String?,
    val alt: String?,
    val covered: Boolean,
)

// FeedPager filters hidden posts. Never pass covered media to the image loader or TalkBack.
internal fun VideoFeedItem.preview(): VideoPreview? {
    val restrictions = listOfNotNull(post.moderationListUi, post.moderationMediaUi)
    if (restrictions.any(ModerationUi::filter)) return null
    val covered = restrictions.any { it.blur || it.alert || it.noOverride }
    return VideoPreview(
        uri = post.uri,
        handle = post.author.handle,
        thumbnail = thumbnailUrl.takeUnless { covered },
        alt = altText.takeUnless { covered },
        covered = covered,
    )
}

@Composable
internal fun TrendingVideos(
    state: VideoFeedUiState,
    onOpen: (String?) -> Unit,
    onRetry: () -> Unit,
) {
    val previews =
        remember(state.items) {
            state.items
                .asSequence()
                .mapNotNull { it.preview() }
                .distinctBy { it.uri }
                .take(PREVIEW_COUNT)
                .toList()
        }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClickLabel = "Open The Vids") { onOpen(null) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier =
                    Modifier
                        .size(32.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                        .padding(4.dp),
            )
            Text(
                stringResource(R.string.search_trending_videos),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
        }
        when {
            previews.isNotEmpty() ->
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(previews, key = { it.uri }) { video ->
                        VideoTile(video) { onOpen(video.uri) }
                    }
                }
            state.isLoading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            else ->
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        if (state.error ==
                            null
                        ) {
                            stringResource(R.string.search_no_videos_right_now)
                        } else {
                            stringResource(R.string.search_couldn_t_load_videos)
                        },
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.common_retry))
                    }
                }
        }
    }
}

@Composable
private fun VideoTile(
    video: VideoPreview,
    onClick: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .width(132.dp)
                .clip(MaterialTheme.shapes.medium)
                .clickable(role = Role.Button, onClickLabel = "Open video", onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(176.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = video.thumbnail,
                contentDescription = video.alt,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Icon(
                if (video.covered) Icons.Filled.VisibilityOff else Icons.Filled.PlayArrow,
                contentDescription = if (video.covered) "Content warning" else null,
                tint = MaterialTheme.colorScheme.inverseOnSurface,
                modifier =
                    Modifier
                        .size(40.dp)
                        .background(MaterialTheme.colorScheme.inverseSurface, CircleShape)
                        .padding(8.dp),
            )
        }
        Text(
            "@${video.handle}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )
    }
}
