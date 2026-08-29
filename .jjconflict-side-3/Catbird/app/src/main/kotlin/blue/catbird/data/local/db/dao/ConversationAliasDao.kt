package blue.catbird.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import blue.catbird.data.local.db.entity.ConversationAliasEntity

@Dao
interface ConversationAliasDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(alias: ConversationAliasEntity)

    @Query(
        """
        SELECT * FROM conversation_aliases
        WHERE ownerUserDID = :ownerUserDID AND aliasID = :aliasID
        ORDER BY aliasKind
        """,
    )
    suspend fun findByAliasID(
        ownerUserDID: String,
        aliasID: String,
    ): List<ConversationAliasEntity>

    @Query(
        """
        SELECT * FROM conversation_aliases
        WHERE ownerUserDID = :ownerUserDID AND groupId = :groupId
        ORDER BY canonicalConversationID, aliasKind, aliasID
        """,
    )
    suspend fun findByGroupID(
        ownerUserDID: String,
        groupId: ByteArray,
    ): List<ConversationAliasEntity>

    @Query(
        """
        SELECT * FROM conversation_aliases
        WHERE ownerUserDID = :ownerUserDID
          AND canonicalConversationID = :canonicalConversationID
        ORDER BY retiredAt, aliasKind, aliasID
        """,
    )
    suspend fun listForCanonical(
        ownerUserDID: String,
        canonicalConversationID: String,
    ): List<ConversationAliasEntity>
}
