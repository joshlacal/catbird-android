package blue.catbird.feature.circles.ui

import android.graphics.Bitmap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.feature.circles.data.CircleAvailability
import blue.catbird.feature.circles.data.CircleImage
import blue.catbird.feature.circles.data.CirclePostItem
import blue.catbird.feature.circles.media.CirclePhotos

@Composable
internal fun CirclesScreen(
    onBack: () -> Unit,
    onOpenCircle: ((String) -> Unit)? = null,
    onOpenThread: ((String) -> Unit)? = null,
    model: CirclesViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsStateWithLifecycle()
    key(state.ownerDid) {
        CirclesContent(state, onBack, onOpenCircle, onOpenThread, model::refresh, model::nextPage, model::loadImage, model::toggleLike)
    }
}

@Composable
internal fun CirclesContent(
    state: CirclesState,
    onBack: () -> Unit,
    onOpenCircle: ((String) -> Unit)?,
    onOpenThread: ((String) -> Unit)?,
    onRefresh: () -> Unit,
    onNextPage: () -> Unit,
    loadImage: suspend (CircleImage) -> Bitmap,
    onToggleLike: (String) -> Unit,
) {
    val title =
        when {
            onOpenCircle != null -> R.string.circle_list_title
            onOpenThread != null -> R.string.circle_feed_title
            else -> R.string.circle_thread_title
        }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.circle_back)) }
                },
                actions = {
                    IconButton(onClick = onRefresh, enabled = !state.loading && !state.writing) {
                        Icon(Icons.Default.Refresh, stringResource(R.string.circle_refresh))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            items(state.circles, key = { it.space }) { circle ->
                ListItem(
                    headlineContent = { Text(circle.name, style = MaterialTheme.typography.titleMedium) },
                    supportingContent = {
                        Text(
                            stringResource(if (circle.encrypted) R.string.circle_encrypted else R.string.circle_members_only),
                        )
                    },
                    modifier = Modifier.clickable(role = Role.Button) { onOpenCircle?.invoke(circle.space) },
                )
                HorizontalDivider()
            }
            items(state.posts, key = { it.uri }) { item ->
                CirclePostRow(item, onOpenThread, loadImage)
                if (item.canLike) CircleLikeAction(item, state.likes[item.uri], state.loading, onToggleLike)
                HorizontalDivider()
            }
            item { CircleListFooter(state, onOpenCircle != null, onRefresh, onNextPage) }
        }
    }
}

private fun circleListFooterStatus(
    state: CirclesState,
    listingCircles: Boolean,
): Int? =
    when {
        state.failed -> R.string.circle_failed
        state.availability == CircleAvailability.Unsupported -> R.string.circle_unsupported
        state.availability == CircleAvailability.AccessRequired -> R.string.circle_access_required
        state.availability == CircleAvailability.Disabled -> R.string.circle_disabled
        !state.loading && state.circles.isEmpty() && state.posts.isEmpty() ->
            if (listingCircles) R.string.circle_list_empty else R.string.circle_feed_empty
        else -> null
    }

@Composable
private fun CircleListFooter(
    state: CirclesState,
    listingCircles: Boolean,
    onRefresh: () -> Unit,
    onNextPage: () -> Unit,
) {
    val status = circleListFooterStatus(state, listingCircles)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.loading) LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
        if (status != null) Text(stringResource(status), Modifier.padding(vertical = 12.dp))
        if (!state.loading && (state.failed || state.nextCursor != null)) {
            Button(enabled = !state.writing, onClick = if (state.nextCursor == null) onRefresh else onNextPage) {
                Text(stringResource(if (state.failed) R.string.circle_retry else R.string.circle_load_more))
            }
        }
    }
}

@Composable
private fun CirclePostRow(
    item: CirclePostItem,
    onOpenThread: ((String) -> Unit)?,
    loadImage: suspend (CircleImage) -> Bitmap,
) {
    val post = item.post
    val openLabel = stringResource(R.string.circle_open_thread)
    val action =
        if (post != null && onOpenThread != null) {
            Modifier.clickable(role = Role.Button, onClickLabel = openLabel) { onOpenThread(item.uri) }
        } else {
            Modifier
        }
    Column(
        Modifier
            .fillMaxWidth()
            .then(action)
            .heightIn(min = 48.dp)
            .padding(start = 16.dp + 12.dp * item.depth.coerceIn(0, 3), end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (post == null) {
            Text(
                item.unavailableReason ?: stringResource(R.string.circle_post_unavailable),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(post.author.displayName?.takeIf { it.isNotBlank() } ?: post.author.handle, style = MaterialTheme.typography.titleMedium)
            Text(post.text, style = MaterialTheme.typography.bodyLarge)
            if (item.images.isNotEmpty()) CirclePhotos(item.images, loadImage)
        }
    }
}
