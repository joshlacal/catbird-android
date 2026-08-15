package blue.catbird.ui.feed.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.FeedPost
import blue.catbird.services.feed.FeedTuner
import blue.catbird.ui.feed.FeedPostViewModel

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
  Column(modifier = modifier.fillMaxWidth()) {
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
private fun RenderPost(
  post: FeedPost,
  vm: FeedPostViewModel,
  isParentPost: Boolean,
  hasVisibleThreadContext: Boolean,
  onNavigateToPost: (String) -> Unit,
  onNavigateToProfile: (String) -> Unit,
  onReply: (FeedPost) -> Unit,
  onLike: (FeedPost) -> Unit,
  onRepost: (FeedPost) -> Unit,
  onShare: (FeedPost) -> Unit,
) {
  ThreadPostCard(
    post = post.copy(
      isLiked = vm.isLiked,
      isReposted = vm.isReposted,
      likeCount = vm.likeCount,
      repostCount = vm.repostCount,
      replyCount = vm.replyCount,
    ),
    isParentPost = isParentPost,
    onPostClick = { onNavigateToPost(post.uri) },
    onAuthorClick = { onNavigateToProfile(post.author.did) },
    onReply = { onReply(post) },
    onRepost = { onRepost(post) },
    onLike = { onLike(post) },
    onShare = { onShare(post) },
    hasVisibleThreadContext = hasVisibleThreadContext,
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
  // For 2-post slices (parent+reply), show connector on parent
  val showThreadConnectors = slice.items.size == 2 && slice.items[1].post.reply != null

  slice.items.forEachIndexed { index, item ->
    val isLast = index == slice.items.lastIndex
    val vm = getViewModel(item.post)
    RenderPost(
      post = item.post,
      vm = vm,
      isParentPost = showThreadConnectors && !isLast,
      hasVisibleThreadContext = showThreadConnectors,
      onNavigateToPost = onNavigateToPost,
      onNavigateToProfile = onNavigateToProfile,
      onReply = onReply,
      onLike = onLike,
      onRepost = onRepost,
      onShare = onShare,
    )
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
  slice.items.forEachIndexed { index, item ->
    val isLast = index == slice.items.lastIndex
    val vm = getViewModel(item.post)
    RenderPost(
      post = item.post,
      vm = vm,
      isParentPost = !isLast,
      hasVisibleThreadContext = true,
      onNavigateToPost = onNavigateToPost,
      onNavigateToProfile = onNavigateToProfile,
      onReply = onReply,
      onLike = onLike,
      onRepost = onRepost,
      onShare = onShare,
    )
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

  val rootItem = items.first()
  val lastTwo = items.takeLast(2)
  val hiddenCount = items.size - 3

  // Root post with connector
  val rootVm = getViewModel(rootItem.post)
  RenderPost(
    post = rootItem.post,
    vm = rootVm,
    isParentPost = true,
    hasVisibleThreadContext = true,
    onNavigateToPost = onNavigateToPost,
    onNavigateToProfile = onNavigateToProfile,
    onReply = onReply,
    onLike = onLike,
    onRepost = onRepost,
    onShare = onShare,
  )

  // "Show N more replies" separator
  ThreadSeparator(
    hiddenCount = hiddenCount,
    onClick = { slice.rootUri?.let { onNavigateToPost(it) } },
    modifier = Modifier.padding(start = 54.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
  )

  // Last 2 posts
  lastTwo.forEachIndexed { index, item ->
    val isLast = index == lastTwo.lastIndex
    val vm = getViewModel(item.post)
    RenderPost(
      post = item.post,
      vm = vm,
      isParentPost = !isLast,
      hasVisibleThreadContext = true,
      onNavigateToPost = onNavigateToPost,
      onNavigateToProfile = onNavigateToProfile,
      onReply = onReply,
      onLike = onLike,
      onRepost = onRepost,
      onShare = onShare,
    )
  }
}
