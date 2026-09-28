package blue.catbird.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import blue.catbird.data.local.entities.LabelerDefsCacheEntity

@Dao
interface LabelerDefsCacheDao {
    @Query("SELECT * FROM labeler_defs_cache WHERE labelerDid = :did")
    suspend fun get(did: String): LabelerDefsCacheEntity?

    @Query("SELECT * FROM labeler_defs_cache")
    suspend fun getAll(): List<LabelerDefsCacheEntity>

    @Upsert
    suspend fun put(entity: LabelerDefsCacheEntity)

    @Query("DELETE FROM labeler_defs_cache WHERE labelerDid = :did")
    suspend fun clear(did: String)
}
