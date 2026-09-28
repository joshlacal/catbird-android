package blue.catbird.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import blue.catbird.data.local.entities.FeedCursorEntity

/**
 * Data Access Object for feed pagination cursors.
 */
@Dao
interface FeedCursorDao {

    @Query("SELECT * FROM feed_cursors WHERE feedKey = :feedKey AND ownerDid = :ownerDid LIMIT 1")
    suspend fun getCursor(feedKey: String, ownerDid: String): FeedCursorEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setCursor(cursor: FeedCursorEntity)

    @Query("DELETE FROM feed_cursors WHERE feedKey = :feedKey AND ownerDid = :ownerDid")
    suspend fun deleteCursor(feedKey: String, ownerDid: String)

    @Query("DELETE FROM feed_cursors WHERE ownerDid = :ownerDid")
    suspend fun deleteAllForOwner(ownerDid: String)

    @Query("DELETE FROM feed_cursors")
    suspend fun clearAll()
}
