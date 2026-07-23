package blue.catbird.di

import blue.catbird.data.repository.FeedRepository
import blue.catbird.services.feed.FeedStateStore
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.moderation.ContentFilterService
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Hilt module for feed system singletons.
 *
 * Note: [FeedTuner] is NOT provided here — each [FeedStateManager]
 * creates its own instance since dedup state is per-feed.
 */
@Module
@InstallIn(SingletonComponent::class)
object FeedModule {

  @Provides
  @Singleton
  fun provideFeedStateStore(
    feedRepository: FeedRepository,
    contentFilterService: ContentFilterService,
    postShadowManager: PostShadowManager,
  ): FeedStateStore = FeedStateStore(
    feedRepository = feedRepository,
    contentFilterService = contentFilterService,
    postShadowManager = postShadowManager,
  )
}
