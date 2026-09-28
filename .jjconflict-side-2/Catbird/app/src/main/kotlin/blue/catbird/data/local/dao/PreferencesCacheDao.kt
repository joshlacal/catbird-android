package blue.catbird.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import blue.catbird.data.local.entities.PreferencesCacheEntity

@Dao
interface PreferencesCacheDao {
    @Query("SELECT * FROM preferences_cache WHERE ownerDid = :did")
    suspend fun get(did: String): PreferencesCacheEntity?

    @Upsert
    suspend fun put(entity: PreferencesCacheEntity)

    @Query("DELETE FROM preferences_cache WHERE ownerDid = :did")
    suspend fun clear(did: String)
}
