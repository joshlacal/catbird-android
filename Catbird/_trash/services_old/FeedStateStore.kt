package blue.catbird.services.feed

import blue.catbird.data.repository.FeedRepository
import blue.catbird.domain.model.FeedType
import blue.catbird.services.moderation.ContentFilterService
import kotlinx.coroutines.CoroutineScope
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FeedStateStore @Inject constructor(
  private val feedRepository: FeedRepository,
  private val contentFilterService: ContentFilterService,
  private val postShadowManager: PostShadowManager,
) {
  private val managers = ConcurrentHashMap<String, FeedStateManager>()

  fun getManager(
    feedType: FeedType,
    userDID: String,
    coroutineScope: CoroutineScope,
  ): FeedStateManager {
    val key = "$userDID-${feedType.identifier}"
    return managers.getOrPut(key) {
      FeedStateManager(
        feedType = feedType,
        feedRepository = feedRepository,
        feedTuner = FeedTuner(),
        contentFilterService = contentFilterService,
        postShadowManager = postShadowManager,
        coroutineScope = coroutineScope,
      )
    }
  }

  fun clearManager(feedType: FeedType, userDID: String) {
    val key = "$userDID-${feedType.identifier}"
    managers.remove(key)?.onCleared()
  }

  fun clearAll() {
    managers.values.forEach { it.onCleared() }
    managers.clear()
    postShadowManager.clearAll()
  }
}
