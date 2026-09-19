package blue.catbird.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import blue.catbird.data.local.db.entity.PushRegistrationIntentEntity

@Dao
interface PushRegistrationDao {
    @Query("SELECT * FROM push_registration_intents WHERE ownerUserDID = :owner AND deviceID = :device AND provider = :provider ORDER BY tokenGeneration DESC LIMIT 1")
    suspend fun latest(owner: String, device: String, provider: String): PushRegistrationIntentEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(intent: PushRegistrationIntentEntity)

    @Query("UPDATE push_registration_intents SET phase = 'acknowledged' WHERE ownerUserDID = :owner AND deviceID = :device AND provider = :provider AND tokenGeneration = :generation AND bindingDigest = :digest")
    suspend fun acknowledge(owner: String, device: String, provider: String, generation: Long, digest: String): Int

    @Query("UPDATE push_registration_intents SET phase = 'superseded' WHERE ownerUserDID = :owner AND deviceID = :device AND provider = :provider AND tokenGeneration < :generation")
    suspend fun supersedeBefore(owner: String, device: String, provider: String, generation: Long)
}
