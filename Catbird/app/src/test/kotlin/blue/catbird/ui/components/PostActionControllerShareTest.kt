package blue.catbird.ui.components

import blue.catbird.domain.model.ShareSubject
import blue.catbird.navigation.Routes
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PostActionControllerShareTest {
    @Test
    fun `openShare dispatches PostMenuTarget as ShareSubject Post with target preserved`() {
        var captured: PostShareRequest? = null
        val controller =
            PostActionController(
                translationService = mockk(relaxed = true),
                onOpenMenu = {},
                onOpenShare = { captured = it },
                onOpenReport = {},
                onTranslateTarget = {},
            )
        val target =
            PostMenuTarget(
                uri = "at://did:plc:alice/app.bsky.feed.post/3kpost",
                cid = "bafy123",
                authorDid = "did:plc:alice",
                authorHandle = "alice.bsky.social",
                text = "Hello world",
                labels = listOf("!no-unauthenticated"),
            )

        controller.openShare(target)

        assertEquals(target, captured?.target)
        assertEquals(
            ShareSubject.Post(
                uri = "at://did:plc:alice/app.bsky.feed.post/3kpost",
                authorHandleOrDid = "alice.bsky.social",
                labels = listOf("!no-unauthenticated"),
            ),
            captured?.subject,
        )
    }

    @Test
    fun `openShare dispatches discovery ShareSubject types without PostMenuTarget`() {
        val captured = mutableListOf<PostShareRequest>()
        val controller =
            PostActionController(
                translationService = mockk(relaxed = true),
                onOpenMenu = {},
                onOpenShare = { captured += it },
                onOpenReport = {},
                onTranslateTarget = {},
            )

        val profile =
            ShareSubject.Profile(
                handle = "bob.bsky.social",
                did = "did:plc:bob",
                labels = listOf("!no-unauthenticated"),
            )
        val feed =
            ShareSubject.Feed(
                shareUrl = "https://bsky.app/profile/bob.bsky.social/feed/whats-hot",
                displayName = "What's Hot",
            )
        val list =
            ShareSubject.List(
                shareUrl = "https://bsky.app/profile/did:plc:bob/lists/3klist",
                displayName = "Friends",
            )

        controller.openShare(profile)
        controller.openShare(feed)
        controller.openShare(list)

        assertEquals(listOf(profile, feed, list), captured.map { it.subject })
        assertTrue(captured.all { it.target == null })
    }

    @Test
    fun `buildBskyShareRoute uses pendingEmbedUri for posts and pendingText for non-post subjects`() {
        val postRoute =
            buildBskyShareRoute(
                convoId = "convo-1",
                postUri = "at://did:plc:alice/app.bsky.feed.post/3kpost",
                shareUrl = "https://bsky.app/profile/alice.bsky.social/post/3kpost",
            )
        assertEquals(
            Routes.bskyConversation(
                convoId = "convo-1",
                pendingEmbedUri = "at://did:plc:alice/app.bsky.feed.post/3kpost",
            ),
            postRoute,
        )
        assertTrue(postRoute.contains("pendingEmbedUri="))

        val profileUrl = "https://bsky.app/profile/bob.bsky.social"
        val profileRoute =
            buildBskyShareRoute(
                convoId = "convo-1",
                postUri = null,
                shareUrl = profileUrl,
            )
        assertEquals(
            Routes.bskyConversation(
                convoId = "convo-1",
                pendingText = profileUrl,
            ),
            profileRoute,
        )
        assertTrue(profileRoute.contains("pendingText=https%3A%2F%2Fbsky.app%2Fprofile%2Fbob.bsky.social"))
    }

    @Test
    fun `ChatPickerRequest allows nullable postUri for discovery entities`() {
        val request =
            ChatPickerRequest(
                postUri = null,
                shareUrl = "https://bsky.app/profile/did:plc:bob/lists/3klist",
            )
        assertNull(request.postUri)
        assertEquals("https://bsky.app/profile/did:plc:bob/lists/3klist", request.shareUrl)
    }
}
