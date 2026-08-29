package blue.catbird.data.local.entities

import androidx.room.Entity

/**
 * Tracks the pagination cursor and refresh timestamp for each cached feed and user.
 */
@Entity(
    tableName = "feed_cursors",
    primaryKeys = ["feedKey", "ownerDid"]
)
data class FeedCursorEntity(
    val feedKey: String,
    val ownerDid: String,
    val cursor: String?,
    val lastUpdated: Long = System.currentTimeMillis(),
    val hasMore: Boolean = true
)
