package blue.catbird.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import blue.catbird.data.local.db.entity.DirectRequestDraftEntity
import blue.catbird.data.local.db.entity.DirectRequestEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DirectRequestDao {
    @Query("SELECT * FROM direct_request_drafts WHERE ownerUserDID = :owner AND draftID = :draftID")
    suspend fun draft(owner: String, draftID: String): DirectRequestDraftEntity?

    @Query("SELECT * FROM direct_request_drafts WHERE ownerUserDID = :owner AND phase NOT IN ('sent', 'existing', 'cancelled') ORDER BY updatedAtMs DESC")
    fun drafts(owner: String): Flow<List<DirectRequestDraftEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertDraft(draft: DirectRequestDraftEntity)

    @Query("UPDATE direct_request_drafts SET text = :text, updatedAtMs = :now WHERE ownerUserDID = :owner AND draftID = :draftID AND phase = 'draft'")
    suspend fun editDraft(owner: String, draftID: String, text: String, now: Long): Int

    @Query("UPDATE direct_request_drafts SET phase = :phase, requestID = :requestID, conversationID = :conversationID, firstMessageID = :firstMessageID, errorCode = :errorCode, updatedAtMs = :now WHERE ownerUserDID = :owner AND draftID = :draftID")
    suspend fun updateOutcome(owner: String, draftID: String, phase: String, requestID: String?, conversationID: String?, firstMessageID: String?, errorCode: String?, now: Long): Int

    @Query("SELECT * FROM direct_request_views WHERE ownerUserDID = :owner AND conversationID = :conversationID")
    suspend fun view(owner: String, conversationID: String): DirectRequestEntity?

    @Query("SELECT * FROM direct_request_views WHERE ownerUserDID = :owner AND conversationID = :conversationID")
    fun observeView(owner: String, conversationID: String): Flow<DirectRequestEntity?>

    @Query("SELECT * FROM direct_request_views WHERE ownerUserDID = :owner ORDER BY updatedAtMs DESC")
    fun views(owner: String): Flow<List<DirectRequestEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putView(view: DirectRequestEntity)
}
