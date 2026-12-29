package blue.catbird.data.repository

import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.LiveExternal
import blue.catbird.domain.model.LiveStatus
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostViewEmbedUnion
import blue.catbird.ui.components.toPostCardData
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class FeedLiveStatusMappingTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun liveStatusJson(
        statusType: String = "app.bsky.actor.status#live",
        streamUri: String = "https://twitch.tv/alice",
        title: String = "Alice Live",
        expiresAt: String = "2099-01-01T00:00:00Z",
        isDisabled: Boolean = false,
    ): String =
        """
        {
          "uri": "at://did:plc:ewvi7nxzyoun6zhxrhs64oiz/app.bsky.actor.status/self",
          "cid": "bafyreig6tezt4cjl2od6b7l3bntyydf3amyjvkqkgzjv5bgwpj7i5uy7mi",
          "status": "$statusType",
          "record": {
            "${'$'}type": "app.bsky.actor.status",
            "status": "$statusType",
            "createdAt": "2026-01-01T00:00:00Z"
          },
          "embed": {
            "${'$'}type": "app.bsky.embed.external#view",
            "external": {
              "uri": "$streamUri",
              "title": "$title",
              "description": "Streaming now",
              "thumb": "https://example.com/thumb.jpg"
            }
          },
          "expiresAt": "$expiresAt",
          "isActive": true,
          "isDisabled": $isDisabled
        }
        """.trimIndent()

    @Test
    fun profileViewBasicToDomainModelPreservesLiveStatus() {
        val wire =
            """
            {
              "did": "did:plc:ewvi7nxzyoun6zhxrhs64oiz",
              "handle": "alice.test",
              "displayName": "Alice",
              "status": ${liveStatusJson()}
            }
            """.trimIndent()

        val author = json.decodeFromString<AppBskyActorDefsProfileViewBasic>(wire).toDomainModel()

        val liveStatus = author.status
        assertNotNull(liveStatus)
        assertEquals("at://did:plc:ewvi7nxzyoun6zhxrhs64oiz/app.bsky.actor.status/self", liveStatus?.uri)
        assertEquals(Instant.parse("2099-01-01T00:00:00Z"), liveStatus?.expiresAt)
        assertFalse(liveStatus?.isDisabled ?: true)
        assertEquals("https://twitch.tv/alice", liveStatus?.external?.uri)
        assertEquals("Alice Live", liveStatus?.external?.title)
        assertEquals("https://example.com/thumb.jpg", liveStatus?.external?.thumbUrl)
    }

    @Test
    fun profileViewBasicToDomainModelIgnoresNonLiveStatus() {
        val wire =
            """
            {
              "did": "did:plc:ewvi7nxzyoun6zhxrhs64oiz",
              "handle": "alice.test",
              "status": ${liveStatusJson(statusType = "app.bsky.actor.status#other")}
            }
            """.trimIndent()

        val author = json.decodeFromString<AppBskyActorDefsProfileViewBasic>(wire).toDomainModel()

        assertNull(author.status)
    }

    @Test
    fun quoteEmbedPreservesQuotedAuthorLiveStatus() {
        val wire =
            """
            {
              "${'$'}type": "app.bsky.embed.record#view",
              "record": {
                "${'$'}type": "app.bsky.embed.record#viewRecord",
                "uri": "at://did:plc:ewvi7nxzyoun6zhxrhs64oiz/app.bsky.feed.post/3ju",
                "cid": "bafyreig6tezt4cjl2od6b7l3bntyydf3amyjvkqkgzjv5bgwpj7i5uy7mi",
                "author": {
                  "did": "did:plc:ewvi7nxzyoun6zhxrhs64oiz",
                  "handle": "alice.test",
                  "displayName": "Alice",
                  "status": ${liveStatusJson(streamUri = "https://stream.place/alice", title = "Streamplace Live")}
                },
                "value": {"text": "Quoted post"},
                "indexedAt": "2026-01-01T00:00:00Z"
              }
            }
            """.trimIndent()

        val embed = json.decodeFromString<AppBskyFeedDefsPostViewEmbedUnion>(wire).toDomainModel() as FeedEmbed.Record

        val quotedStatus = embed.post.author.status
        assertNotNull(quotedStatus)
        assertEquals("https://stream.place/alice", quotedStatus?.external?.uri)
        assertEquals("Streamplace Live", quotedStatus?.external?.title)
    }

    @Test
    fun feedPostToPostCardDataPropagatesAuthorLiveStatus() {
        val liveStatus =
            LiveStatus(
                uri = "at://did:plc:alice/app.bsky.actor.status/self",
                cid = "cid-live",
                expiresAt = Instant.parse("2099-01-01T00:00:00Z"),
                isDisabled = false,
                external =
                    LiveExternal(
                        uri = "https://twitch.tv/alice",
                        title = "Evening Stream",
                        description = "Live coding",
                        thumbUrl = null,
                    ),
            )
        val post =
            FeedPost(
                uri = "at://did:plc:alice/app.bsky.feed.post/1",
                cid = "cid-1",
                author =
                    FeedAuthor(
                        did = "did:plc:alice",
                        handle = "alice.bsky.social",
                        displayName = "Alice",
                        avatarUrl = null,
                        status = liveStatus,
                    ),
                text = "Going live now!",
                indexedAt = "2026-01-01T00:00:00Z",
                replyCount = 0,
                repostCount = 0,
                likeCount = 0,
                quoteCount = 0,
                isLiked = false,
                isReposted = false,
                isBookmarked = false,
                likeUri = null,
                repostUri = null,
                embed = null,
                reason = null,
                reply = null,
            )

        val cardData = post.toPostCardData()

        assertEquals(liveStatus, cardData.authorLiveStatus)
    }
}
