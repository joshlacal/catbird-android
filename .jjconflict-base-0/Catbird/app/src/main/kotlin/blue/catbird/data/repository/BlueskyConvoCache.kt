package blue.catbird.data.repository

import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Date

/**
 * Serializes a [BlueskyConvo] to/from JSON for the Room cache
 * ([blue.catbird.data.local.db.entity.BlueskyConversationEntity.convoJson]).
 *
 * The domain models are intentionally left un-annotated (they are used broadly
 * across the app); this object owns dedicated `@Serializable` DTO mirrors and
 * the mapping so serialization concerns stay in the data layer. [Date] is
 * stored as epoch millis.
 */
internal object BlueskyConvoCache {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(convo: BlueskyConvo): String = json.encodeToString(convo.toDto())

    fun decode(raw: String): BlueskyConvo = json.decodeFromString<BlueskyConvoDto>(raw).toDomain()

    @Serializable
    private data class BlueskyConvoDto(
        val id: String,
        val rev: String,
        val members: List<BlueskyProfileDto>,
        val lastMessage: BlueskyMessageDto?,
        val unreadCount: Int,
        val muted: Boolean,
        val status: String?,
    )

    @Serializable
    private data class BlueskyProfileDto(
        val did: String,
        val handle: String,
        val displayName: String?,
        val avatarUrl: String?,
        val chatDisabled: Boolean,
    )

    @Serializable
    private data class BlueskyMessageDto(
        val id: String,
        val rev: String,
        val senderDid: String,
        val text: String,
        val sentAtEpochMs: Long,
        val isFromMe: Boolean,
        val isDeleted: Boolean,
        val isPending: Boolean,
    )

    private fun BlueskyConvo.toDto() = BlueskyConvoDto(
        id = id,
        rev = rev,
        members = members.map { it.toDto() },
        lastMessage = lastMessage?.toDto(),
        unreadCount = unreadCount,
        muted = muted,
        status = status,
    )

    private fun BlueskyProfile.toDto() = BlueskyProfileDto(
        did = did,
        handle = handle,
        displayName = displayName,
        avatarUrl = avatarUrl,
        chatDisabled = chatDisabled,
    )

    private fun BlueskyMessage.toDto() = BlueskyMessageDto(
        id = id,
        rev = rev,
        senderDid = senderDid,
        text = text,
        sentAtEpochMs = sentAt.time,
        isFromMe = isFromMe,
        isDeleted = isDeleted,
        isPending = isPending,
    )

    private fun BlueskyConvoDto.toDomain() = BlueskyConvo(
        id = id,
        rev = rev,
        members = members.map { it.toDomain() },
        lastMessage = lastMessage?.toDomain(),
        unreadCount = unreadCount,
        muted = muted,
        status = status,
    )

    private fun BlueskyProfileDto.toDomain() = BlueskyProfile(
        did = did,
        handle = handle,
        displayName = displayName,
        avatarUrl = avatarUrl,
        chatDisabled = chatDisabled,
    )

    private fun BlueskyMessageDto.toDomain() = BlueskyMessage(
        id = id,
        rev = rev,
        senderDid = senderDid,
        text = text,
        sentAt = Date(sentAtEpochMs),
        isFromMe = isFromMe,
        isDeleted = isDeleted,
        isPending = isPending,
    )
}
