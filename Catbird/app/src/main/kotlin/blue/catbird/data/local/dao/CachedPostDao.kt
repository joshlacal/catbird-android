package blue.catbird.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import blue.catbird.data.local.entities.CachedPostEntity
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Object for local timeline and custom feed post caching.
 */
@Dao
interface CachedPostDao {

    @Query("""
        SELECT * FROM cached_posts 
        WHERE feedKey = :feedKey AND ownerDid = :ownerDid 
        ORDER BY position ASC 
        LIMIT :limit
    """)
    fun observeFeedPosts(feedKey: String, ownerDid: String, limit: Int = 100): Flow<List<CachedPostEntity>>

    @Query("""
        SELECT * FROM cached_posts 
        WHERE feedKey = :feedKey AND ownerDid = :ownerDid 
        ORDER BY position ASC 
        LIMIT :limit
    """)
    suspend fun getFeedPosts(feedKey: String, ownerDid: String, limit: Int = 100): List<CachedPostEntity>

    @Query("""
        SELECT * FROM cached_posts 
        WHERE uri = :postUri AND ownerDid = :ownerDid
        LIMIT 1
    """)
    suspend fun getPostByUri(postUri: String, ownerDid: String): CachedPostEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPosts(posts: List<CachedPostEntity>)

    @Query("DELETE FROM cached_posts WHERE feedKey = :feedKey AND ownerDid = :ownerDid")
    suspend fun deleteFeed(feedKey: String, ownerDid: String)

    @Query("DELETE FROM cached_posts WHERE feedKey = :feedKey AND ownerDid = :ownerDid AND position >= :fromPosition")
    suspend fun deleteFeedFromPosition(feedKey: String, ownerDid: String, fromPosition: Int)

    @Query("DELETE FROM cached_posts WHERE ownerDid = :ownerDid")
    suspend fun deleteAllForOwner(ownerDid: String)

    @Query("DELETE FROM cached_posts")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM cached_posts WHERE feedKey = :feedKey AND ownerDid = :ownerDid")
    suspend fun getPostCount(feedKey: String, ownerDid: String): Int

    /**
     * Atomically replace the first page or entire feed cache to prevent stale duplicates.
     */
    @Transaction
    suspend fun replaceFeed(feedKey: String, ownerDid: String, posts: List<CachedPostEntity>) {
        deleteFeed(feedKey, ownerDid)
        if (posts.isNotEmpty()) {
            insertPosts(posts)
        }
    }

    @Query("""
        UPDATE cached_posts 
        SET isLiked = :isLiked, likeCount = :likeCount, likeUri = :likeUri 
        WHERE uri = :postUri AND ownerDid = :ownerDid
    """)
    suspend fun updateLikeStatus(postUri: String, ownerDid: String, isLiked: Boolean, likeCount: Int, likeUri: String?)

    @Query("""
        UPDATE cached_posts 
        SET isReposted = :isReposted, repostCount = :repostCount, repostUri = :repostUri 
        WHERE uri = :postUri AND ownerDid = :ownerDid
    """)
    suspend fun updateRepostStatus(postUri: String, ownerDid: String, isReposted: Boolean, repostCount: Int, repostUri: String?)

    @Query("""
        UPDATE cached_posts 
        SET isBookmarked = :isBookmarked 
        WHERE uri = :postUri AND ownerDid = :ownerDid
    """)
    suspend fun updateBookmarkStatus(postUri: String, ownerDid: String, isBookmarked: Boolean)
}
