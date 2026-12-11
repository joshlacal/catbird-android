package blue.catbird.data.local.entities

import androidx.room.Entity

@Entity(tableName = "search_history", primaryKeys = ["ownerDid", "serialized"])
data class SearchHistoryEntity(
    val ownerDid: String,
    val serialized: String, // SearchQueryParser.serializeHistoryEntry output
    val updatedAt: Long,
)

@Entity(tableName = "search_recent_profiles", primaryKeys = ["ownerDid", "did"])
data class RecentProfileEntity(
    val ownerDid: String,
    val did: String,
    val updatedAt: Long,
)

@Entity(tableName = "saved_searches", primaryKeys = ["ownerDid", "name"])
data class SavedSearchEntity(
    val ownerDid: String,
    val name: String,
    val query: String,
    val filters: String,
    val tab: String,
    val createdAt: Long,
    val lastUsed: Long,
)
