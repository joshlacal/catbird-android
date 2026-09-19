package blue.catbird.data.local.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "own_commits")
data class OwnCommitEntity(
    @PrimaryKey val commitHash: String,
    val createdAt: Long = System.currentTimeMillis(),
)
