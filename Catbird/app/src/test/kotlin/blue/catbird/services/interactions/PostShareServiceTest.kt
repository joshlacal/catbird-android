package blue.catbird.services.interactions

import android.content.Context
import blue.catbird.domain.model.ShareSubject
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.petrel.generated.AppBskyRichtextFacet
import blue.catbird.petrel.generated.AppBskyRichtextFacetByteSlice
import blue.catbird.petrel.generated.AppBskyRichtextFacetFeaturesUnion
import blue.catbird.petrel.generated.AppBskyRichtextFacetLink
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class PostShareServiceTest {
    private val context = mockk<Context>(relaxed = true)
    private val service = PostShareService(context)

    @Test
    fun postShareUrl_buildsValidBskyUrl() {
        val url = service.postShareUrl("alice.bsky.social", "at://did:plc:123/app.bsky.feed.post/3kabc")
        assertEquals("https://bsky.app/profile/alice.bsky.social/post/3kabc", url)
    }

    @Test
    fun postShareUrl_fallsBackWhenHandleBlank() {
        val url = service.postShareUrl("", "at://did:plc:123/app.bsky.feed.post/3kabc")
        assertEquals("https://bsky.app/profile/handle.invalid/post/3kabc", url)
    }

    @Test
    fun profileShareUrl_buildsValidBskyUrl() {
        val url = service.profileShareUrl("bob.bsky.social")
        assertEquals("https://bsky.app/profile/bob.bsky.social", url)
    }

    @Test
    fun copyPostText_expandsLinkFacets() {
        val text = "Check out this link: example"
        val start = text.indexOf("example")
        val end = start + "example".length

        val record =
            AppBskyFeedPost(
                text = text,
                createdAt = ATProtocolDate("2026-01-01T00:00:00Z"),
                facets =
                    listOf(
                        AppBskyRichtextFacet(
                            index = AppBskyRichtextFacetByteSlice(byteStart = start.toLong(), byteEnd = end.toLong()),
                            features =
                                listOf(
                                    AppBskyRichtextFacetFeaturesUnion.Link(
                                        AppBskyRichtextFacetLink(uri = URI.parse("https://example.com")),
                                    ),
                                ),
                        ),
                    ),
            )

        val result = service.copyPostText(record)
        assertEquals("Check out this link: example (https://example.com)", result)
    }

    @Test
    fun copyPostText_ignoresFacetOutsideTextEvenWhenItsLowBitsAreValidOffsets() {
        val record =
            AppBskyFeedPost(
                text = "example",
                createdAt = ATProtocolDate("2026-01-01T00:00:00Z"),
                facets =
                    listOf(
                        AppBskyRichtextFacet(
                            index = AppBskyRichtextFacetByteSlice(byteStart = 1L shl 32, byteEnd = (1L shl 32) + 7),
                            features =
                                listOf(
                                    AppBskyRichtextFacetFeaturesUnion.Link(
                                        AppBskyRichtextFacetLink(uri = URI.parse("https://example.com")),
                                    ),
                                ),
                        ),
                    ),
            )

        assertEquals(record.text, service.copyPostText(record))
    }

    @Test
    fun shareUrl_resolvesAllShareSubjectTypes() {
        val postUrl =
            service.shareUrl(
                ShareSubject.Post(
                    uri = "at://did:plc:123/app.bsky.feed.post/3kabc",
                    authorHandleOrDid = "alice.bsky.social",
                ),
            )
        assertEquals("https://bsky.app/profile/alice.bsky.social/post/3kabc", postUrl)

        val profileUrl =
            service.shareUrl(
                ShareSubject.Profile(
                    handle = "bob.bsky.social",
                    did = "did:plc:bob",
                ),
            )
        assertEquals("https://bsky.app/profile/bob.bsky.social", profileUrl)

        val invalidHandleProfileUrl =
            service.shareUrl(
                ShareSubject.Profile(
                    handle = "handle.invalid",
                    did = "did:plc:bob",
                ),
            )
        assertEquals("https://bsky.app/profile/did:plc:bob", invalidHandleProfileUrl)

        val feedUrl =
            service.shareUrl(
                ShareSubject.Feed(
                    shareUrl = "https://bsky.app/profile/alice.bsky.social/feed/whats-hot",
                    displayName = "What's Hot",
                ),
            )
        assertEquals("https://bsky.app/profile/alice.bsky.social/feed/whats-hot", feedUrl)

        val listUrl =
            service.shareUrl(
                ShareSubject.List(
                    shareUrl = "https://bsky.app/profile/did:plc:bob/lists/3klist",
                    displayName = "Friends",
                ),
            )
        assertEquals("https://bsky.app/profile/did:plc:bob/lists/3klist", listUrl)
    }
}
