package blue.catbird.ui.feed.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import blue.catbird.domain.model.FeedPost
import blue.catbird.services.feed.FeedTuner
import blue.catbird.ui.feed.FeedPostViewModel
import blue.catbird.ui.theme.CatbirdTheme

@Composable
fun ThreadSliceCard(
  slice: FeedTuner.FeedSlice,
  getViewModel: (FeedPost) -> FeedPostViewModel,
  onNavigateToPost: (String) -> Unit,
  onNavigateToProfile: (String) -> Unit,
  onReply: (FeedPost) -> Unit,
  onLike: (FeedPost) -> Unit,
  onRepost: (FeedPost) -> Unit,
  onShare: (FeedPost) -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(spacing.small),
  ) {
    when (slice.displayMode) {
      FeedTuner.ThreadDisplayMode.STANDARD -> {
        StandardContent(slice, getViewModel, onNavigateToPost, onNavigateToProfile, onReply, onLike, onRepost, onShare)
      }
      FeedTuner.ThreadDisplayMode.EXPANDED -> {
        ExpandedContent(slice, getViewModel, onNavigateToPost, onNavigateToProfile, onReply, onLike, onRepost, onShare)
      }
      FeedTuner.ThreadDisplayMode.COLLAPSED -> {
        CollapsedContent(slice, getViewModel, onNavigateToPost, onNavigateToProfile, onReply, onLike, onRepost, onShare)
      }
    }
  }
}

@Composable
private fun PostFromViewModel(
  vm: FeedPostViewModel,
  post: FeedPost,
  onNavigateToPost: (String) -> Unit,
  onNavigateToProfile: (String) -> Unit,
  onReply: (FeedPost) -> Unit,
  onLike: (FeedPost) -> Unit,
  onRepost: (FeedPost) -> Unit,
  onShare: (FeedPost) -> Unit,
) {
  FeedPostCard(
    post = post.copy(
      isLiked = vm.isLiked,
      isReposted = vm.isReposted,
      likeCount = vm.likeCount,
      repostCount = vm.repostCount,
      replyCount = vm.replyCount,
    ),
    onPostClick = { onNavigateToPost(post.uri) },
    onAuthorClick = { onNavigateToProfile(post.author.did) },
    onReply = { onReply(post) },
    onRepost = { onRepost(post) },
    onLike = { onLike(post) },
    onShare = { onShare(post) },
  )
}

@Composable
private fun StandardContent(
  slice: FeedTuner.FeedSlice,
  getViewModel: (FeedPost) -> FeedPostViewModel,
  onNavigateToPost: (String) -> Unit,
  onNavigateToProfile: (String) -> Unit,
  onReply: (FeedPost) -> Unit,
  onLike: (FeedPost) -> Unit,
  onRepost: (FeedPost) -> Unit,
  onShare: (FeedPost) -> Unit,
) {
  for (item in slice.items) {
    val vm = getViewModel(item.post)
    PostFromViewModel(vm, item.post, onNavigateToPost, onNavigateToProfile, onReply, onLike, onRepost, onShare)
  }
}

@Composable
private fun ExpandedContent(
  slice: FeedTuner.FeedSlice,
  getViewModel: (FeedPost) -> FeedPostViewModel,
  onNavigateToPost: (String) -> Unit,
  onNavigateToProfile: (String) -> Unit,
  onReply: (FeedPost) -> Unit,
  onLike: (FeedPost) -> Unit,
  onRepost: (FeedPost) -> Unit,
  onShare: (FeedPost) -> Unit,
) {
  val spacing = CatbirdTheme.spacing

  slice.items.forEachIndexed { index, item ->
    val isLast = index == slice.items.lastIndex
    val vm = getViewModel(item.post)

    if (!isLast) {
      Row(modifier = Modifier.height(IntrinsicSize.Min)) {
        ThreadConnectorLine(modifier = Modifier.padding(start = spacing.large))
        Box(modifier = Modifier.weight(1f)) {
          PostFromViewModel(vm, item.post, onNavigateToPost, onNavigateToProfile, onReply, onLike, onRepost, onShare)
        }
      }
    } else {
      PostFromViewModel(vm, item.post, onNavigateToPost, onNavigateToProfile, onReply, onLike, onRepost, onShare)
    }
  }
}

@Composable
private fun CollapsedContent(
  slice: FeedTuner.FeedSlice,
  getViewModel: (FeedPost) -> FeedPostViewModel,
  onNavigateToPost: (String) -> Unit,
  onNavigateToProfile: (String) -> Unit,
  onReply: (FeedPost) -> Unit,
  onLike: (FeedPost) -> Unit,
  onRepost: (FeedPost) -> Unit,
  onShare: (FeedPost) -> Unit,
) {
  val items = slice.items
  if (items.size < 3) {
    StandardContent(slice, getViewModel, onNavigateToPost, onNavigateToProfile, onReply, onLike, onRepost, onShare)
    return
  }

  val spacing = CatbirdTheme.spacing
  val rootItem = items.first()
  val lastTwo = items.takeLast(2)
  val hiddenCount = items.size - 3

  // Root post with connector
  Row(modifier = Modifier.height(IntrinsicSize.Min)) {
    ThreadConnectorLine(modifier = Modifier.padding(start = spacing.large))
    Box(modifier = Modifier.weight(1f)) {
      val vm = getViewModel(rootItem.post)
      PostFromViewModel(vm, rootItem.post, onNavigateToPost, onNavigateToProfile, onReply, onLike, onRepost, onShare)
    }
  }

  // "Show N more replies" separator
  ThreadSeparator(
    hiddenCount = hiddenCount,
    onClick = { slice.rootUri?.let { onNavigateToPost(it) } },
    modifier = Modifier.padding(horizontal = spacing.medium),
  )

  // Last 2 posts
  lastTwo.forEachIndexed { index, item ->
    val isLast = index == lastTwo.lastIndex
    val vm = getViewModel(item.post)

    if (!isLast) {
      Row(modifier = Modifier.height(IntrinsicSize.Min)) {
        ThreadConnectorLine(modifier = Modifier.padding(start = spacing.large))
        Box(modifier = Modifier.weight(1f)) {
          PostFromViewModel(vm, item.post, onNavigateToPost, onNavigateToProfile, onReply, onLike, onRepost, onShare)
        }
      }
    } else {
      PostFromViewModel(vm, item.post, onNavigateToPost, onNavigateToProfile, onReply, onLike, onRepost, onShare)
    }
  }
}
