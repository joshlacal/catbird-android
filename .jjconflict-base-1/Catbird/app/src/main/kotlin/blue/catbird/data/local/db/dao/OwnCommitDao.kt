package blue.catbird.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import blue.catbird.data.local.db.entity.OwnCommitEntity

@Dao
interface OwnCommitDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(commit: OwnCommitEntity)

    @Query("SELECT EXISTS(SELECT 1 FROM own_commits WHERE commitHash = :hash)")
    suspend fun exists(hash: String): Boolean

    @Query("DELETE FROM own_commits WHERE commitHash = :hash")
    suspend fun delete(hash: String)

    @Query("DELETE FROM own_commits WHERE createdAt < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long)
}
