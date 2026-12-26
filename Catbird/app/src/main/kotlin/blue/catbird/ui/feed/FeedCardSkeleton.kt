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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import blue.catbird.theme.PostSpacing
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
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), thickness = PostSpacing.Divider)
        }
    }
}

@Composable
private fun SingleFeedCardSkeleton(animateAvatar: Boolean) {
    val fill = MaterialTheme.colorScheme.surfaceContainerHighest
    val line = MaterialTheme.shapes.extraSmall
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = PostSpacing.Margin)
                .padding(top = PostSpacing.Top, bottom = PostSpacing.Bottom),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(PostSpacing.AvatarGap)) {
            // Keep the same gutter as the tappable avatar after loading.
            Box(Modifier.size(PostSpacing.AvatarTarget), contentAlignment = Alignment.Center) {
                val avatar = Modifier.size(PostSpacing.Avatar)
                Box(
                    modifier =
                        if (animateAvatar) {
                            avatar.loadingPulse().background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                        } else {
                            avatar.background(fill, CircleShape)
                        },
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.fillMaxWidth(0.5f).height(16.dp).background(fill, line))
                Box(Modifier.fillMaxWidth(0.4f).height(12.dp).background(fill, line))
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth().height(14.dp).background(fill, line))
                Box(Modifier.fillMaxWidth(0.75f).height(14.dp).background(fill, line))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = PostSpacing.ActionsGap),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            repeat(5) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(20.dp).background(fill, line))
                }
            }
        }
    }
}
