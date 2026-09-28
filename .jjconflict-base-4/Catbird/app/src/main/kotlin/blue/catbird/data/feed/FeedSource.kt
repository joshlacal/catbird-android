package blue.catbird.data.feed

import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.model.FeedPost

data class FeedFetchResult(
    val posts: List<FeedPost>,
    val cursor: String?,
)

interface FeedSource {
    val descriptor: FeedDescriptor
    suspend fun fetch(cursor: String?, limit: Int = 30): FeedFetchResult
    suspend fun peekLatest(): FeedPost?
}
