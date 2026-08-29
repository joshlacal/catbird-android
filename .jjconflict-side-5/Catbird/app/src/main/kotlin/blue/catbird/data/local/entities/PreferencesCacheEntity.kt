package blue.catbird.data.local.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "preferences_cache")
data class PreferencesCacheEntity(
    @PrimaryKey
    val ownerDid: String,
    val rawJson: String,
    val fetchedAtMs: Long
)
