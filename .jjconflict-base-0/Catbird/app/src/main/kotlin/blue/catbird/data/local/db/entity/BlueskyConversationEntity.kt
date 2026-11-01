package blue.catbird.data.local.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Cache-first storage for Bluesky native DM conversation metadata
 * (chat.bsky.convo.*). Unlike MLS conversations, Bluesky DMs are otherwise
 * fully network-gated — [blue.catbird.data.repository.UnifiedChatRepository]
 * previously held them only in an in-memory StateFlow, so a cold start showed
 * no Bluesky rows until a `listConvos` round-trip completed.
 *
 * Persisting them here (in the per-user, SQLCipher-encrypted [MLSDatabase])
 * lets the chat list paint last-known Bluesky rows instantly while the network
 * reconciles in the background. The encrypted DB is the right home because
 * [lastMessagePreview] is DM plaintext (sensitive) and the DB is already keyed
 * per-user by DID, matching Bluesky's per-account scoping.
 *
 * Display columns are denormalized for cheap list reads; [convoJson] carries a
 * faithful serialization of the full [blue.catbird.domain.model.BlueskyConvo]
 * so the domain object can be reconstructed without a second round-trip.
 */
@Entity(
    tableName = "bluesky_conversations",
    primaryKeys = ["ownerDid", "convoId"],
    indices = [
        Index(value = ["ownerDid"]),
        Index(value = ["lastActivityAt"]),
    ],
)
data class BlueskyConversationEntity(
    val convoId: String,

    /** DID of the account that owns this cached row (per-user isolation). */
    val ownerDid: String,

    val title: String,

    val lastMessagePreview: String?,

    /** Epoch millis of the last message (0 when unknown). */
    val lastActivityAt: Long,

    val unreadCount: Int,

    val avatarUrl: String?,

    val isMuted: Boolean,

    /** Serialized full [blue.catbird.domain.model.BlueskyConvo]. */
    val convoJson: String,

    /** When this cache row was last written (epoch millis). */
    val updatedAt: Long,
)
