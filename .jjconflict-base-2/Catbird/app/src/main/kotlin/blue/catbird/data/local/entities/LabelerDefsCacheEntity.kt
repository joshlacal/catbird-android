package blue.catbird.data.local.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "labeler_defs_cache")
data class LabelerDefsCacheEntity(
    @PrimaryKey
    val labelerDid: String,
    val rawJson: String,
    val fetchedAtMs: Long
)
