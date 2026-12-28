package blue.catbird.ui.feed

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.theme.CatbirdMotionTransitions
import blue.catbird.theme.LocalAccessibilityPreferences
import kotlinx.coroutines.launch

internal suspend fun LazyListState.scrollToLatest(reduceMotion: Boolean) {
    if (reduceMotion) scrollToItem(0) else animateScrollToItem(0)
}

/** Keep the scroll alive when AnimatedVisibility hides the pill near the top of the list. */
@Composable
internal fun LoadLatestPill(
    listState: LazyListState,
    visible: Boolean,
    hasNewPosts: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
    LoadLatestPill(
        visible = visible,
        hasNewPosts = hasNewPosts,
        onClick = {
            scope.launch {
                listState.scrollToLatest(reduceMotion)
            }
            onClick()
        },
        modifier = modifier,
    )
}

@Composable
fun LoadLatestPill(
    visible: Boolean,
    hasNewPosts: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = CatbirdMotionTransitions.floatingPillEnter(withScale = true),
        exit = CatbirdMotionTransitions.floatingPillExit(withScale = true),
        modifier = modifier,
    ) {
        val containerColor =
            if (hasNewPosts) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            }
        val contentColor =
            if (hasNewPosts) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSecondaryContainer
            }
        Surface(
            shape = CircleShape,
            color = containerColor,
            contentColor = contentColor,
            tonalElevation = 6.dp,
            shadowElevation = 6.dp,
            modifier =
                Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onClick)
                    .minimumInteractiveComponentSize(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.ArrowUpward,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                if (hasNewPosts) {
                    Box(
                        modifier =
                            Modifier
                                .size(7.dp)
                                .background(contentColor.copy(alpha = 0.9f), CircleShape),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = if (hasNewPosts) stringResource(R.string.feed_load_new_posts) else stringResource(R.string.feed_back_to_top),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
