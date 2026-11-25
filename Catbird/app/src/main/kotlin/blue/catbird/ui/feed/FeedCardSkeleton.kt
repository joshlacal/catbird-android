package blue.catbird.ui.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import blue.catbird.ui.components.loadingPulse

/**
 * Loading rows for a timeline before the first posts arrive.
 */
@Composable
fun FeedCardSkeleton(
    count: Int = 5,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        contentPadding = contentPadding,
        modifier = modifier.fillMaxSize().progressSemantics(),
    ) {
        items(count) { index ->
            SingleFeedCardSkeleton(animateAvatar = index == 0)
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
        }
    }
}

@Composable
private fun SingleFeedCardSkeleton(animateAvatar: Boolean) {
    val fill = MaterialTheme.colorScheme.surfaceContainerHighest
    val line = MaterialTheme.shapes.extraSmall
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Confine motion to one avatar. All text and action placeholders stay stationary.
        val avatar = Modifier.size(44.dp)
        Box(
            modifier = if (animateAvatar) {
                avatar.loadingPulse().background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
            } else {
                avatar.background(fill, CircleShape)
            },
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Author header skeleton (Name, handle, timestamp)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(120.dp)
                        .height(14.dp)
                        .background(fill, line),
                )
                Box(
                    modifier = Modifier
                        .width(80.dp)
                        .height(12.dp)
                        .background(fill, line),
                )
            }

            // Post content lines skeleton
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(14.dp)
                    .background(fill, line),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.75f)
                    .height(14.dp)
                    .background(fill, line),
            )

            Spacer(modifier = Modifier.height(4.dp))

            // Action bar icons skeleton (reply, repost, like, share)
            Row(
                modifier = Modifier.fillMaxWidth(0.85f),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                repeat(4) {
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .background(fill, line),
                    )
                }
            }
        }
    }
}
