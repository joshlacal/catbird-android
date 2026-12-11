package blue.catbird.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import blue.catbird.data.local.entities.RecentProfileEntity
import blue.catbird.data.local.entities.SavedSearchEntity
import blue.catbird.data.local.entities.SearchHistoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SearchHistoryDao : SavedSearchQueries {
    @Query("SELECT * FROM search_history WHERE ownerDid = :ownerDid ORDER BY updatedAt DESC LIMIT 6")
    fun observeTerms(ownerDid: String): Flow<List<SearchHistoryEntity>>

    @Upsert
    suspend fun upsertTerm(entity: SearchHistoryEntity)

    @Query("DELETE FROM search_history WHERE ownerDid = :ownerDid AND serialized = :serialized")
    suspend fun deleteTerm(
        ownerDid: String,
        serialized: String,
    )

    @Query(
        """DELETE FROM search_history WHERE ownerDid = :ownerDid AND serialized NOT IN (
            SELECT serialized FROM search_history WHERE ownerDid = :ownerDid ORDER BY updatedAt DESC LIMIT 6
        )""",
    )
    suspend fun trimTerms(ownerDid: String)

    @Query("SELECT * FROM search_recent_profiles WHERE ownerDid = :ownerDid ORDER BY updatedAt DESC LIMIT 10")
    fun observeProfiles(ownerDid: String): Flow<List<RecentProfileEntity>>

    @Upsert
    suspend fun upsertProfile(entity: RecentProfileEntity)

    @Query("DELETE FROM search_recent_profiles WHERE ownerDid = :ownerDid AND did = :did")
    suspend fun deleteProfile(
        ownerDid: String,
        did: String,
    )

    @Query(
        """DELETE FROM search_recent_profiles WHERE ownerDid = :ownerDid AND did NOT IN (
            SELECT did FROM search_recent_profiles WHERE ownerDid = :ownerDid ORDER BY updatedAt DESC LIMIT 10
        )""",
    )
    suspend fun trimProfiles(ownerDid: String)
}

interface SavedSearchQueries {
    @Query("SELECT * FROM saved_searches WHERE ownerDid = :ownerDid ORDER BY lastUsed DESC, rowid DESC")
    fun observeSaved(ownerDid: String): Flow<List<SavedSearchEntity>>

    @Upsert
    suspend fun upsertSaved(search: SavedSearchEntity)

    @Query(
        """DELETE FROM saved_searches WHERE ownerDid = :ownerDid AND name NOT IN (
            SELECT name FROM saved_searches WHERE ownerDid = :ownerDid ORDER BY lastUsed DESC, rowid DESC LIMIT 20
        )""",
    )
    suspend fun trimSaved(ownerDid: String)

    @Transaction
    suspend fun save(search: SavedSearchEntity) {
        upsertSaved(search)
        trimSaved(search.ownerDid)
    }

    @Query("UPDATE saved_searches SET lastUsed = :lastUsed WHERE ownerDid = :ownerDid AND name = :name")
    suspend fun touchSaved(
        ownerDid: String,
        name: String,
        lastUsed: Long,
    )

    @Query("DELETE FROM saved_searches WHERE ownerDid = :ownerDid AND name = :name")
    suspend fun deleteSaved(
        ownerDid: String,
        name: String,
    )
}
