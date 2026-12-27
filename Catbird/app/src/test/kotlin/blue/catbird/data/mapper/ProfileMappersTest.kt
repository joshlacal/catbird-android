package blue.catbird.data.mapper

import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.AppBskyActorDefsKnownFollowers
import blue.catbird.petrel.generated.AppBskyActorDefsProfileAssociated
import blue.catbird.petrel.generated.AppBskyActorDefsProfileAssociatedChat
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewDetailed
import blue.catbird.petrel.generated.AppBskyActorDefsStatusView
import blue.catbird.petrel.generated.AppBskyActorDefsStatusViewEmbedUnion
import blue.catbird.petrel.generated.AppBskyActorDefsVerificationState
import blue.catbird.petrel.generated.AppBskyActorDefsVerificationView
import blue.catbird.petrel.generated.AppBskyActorDefsViewerState
import blue.catbird.petrel.generated.AppBskyEmbedExternalViewExternal
import blue.catbird.petrel.generated.AppBskyEmbedExternalView as StandaloneExternalView
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileMappersTest {

    @Test
    fun `toDomain maps full ProfileViewDetailed to ProfileDetailed`() {
        val detailed = AppBskyActorDefsProfileViewDetailed(
            did = DID.parse("did:plc:alice"),
            handle = Handle("alice.bsky.social"),
            displayName = "Alice",
            description = "A bio about Alice",
            avatar = URI.parse("https://example.com/avatar.jpg"),
            banner = URI.parse("https://example.com/banner.jpg"),
            followersCount = 100,
            followsCount = 50,
            postsCount = 200,
            viewer = AppBskyActorDefsViewerState(
                following = ATProtocolURI("at://did:plc:me/app.bsky.graph.follow/123"),
                followedBy = ATProtocolURI("at://did:plc:alice/app.bsky.graph.follow/456"),
                muted = true,
                blockedBy = false,
                knownFollowers = AppBskyActorDefsKnownFollowers(
                    count = 5,
                    followers = listOf(
                        AppBskyActorDefsProfileViewBasic(
                            did = DID.parse("did:plc:bob"),
                            handle = Handle("bob.bsky.social"),
                            displayName = "Bob",
                        )
                    )
                )
            ),
            associated = AppBskyActorDefsProfileAssociated(
                lists = 2,
                feedgens = 3,
                starterPacks = 1,
                labeler = false,
                chat = AppBskyActorDefsProfileAssociatedChat(allowIncoming = "all")
            ),
            verification = AppBskyActorDefsVerificationState(
                verifiedStatus = "valid",
                trustedVerifierStatus = "none",
                verifications = listOf(
                    AppBskyActorDefsVerificationView(
                        issuer = DID.parse("did:plc:verifier"),
                        issuerHandle = Handle("verifier.bsky.social"),
                        uri = ATProtocolURI("at://did:plc:verifier/app.bsky.graph.verification/1"),
                        isValid = true,
                        createdAt = ATProtocolDate("2024-01-01T00:00:00Z")
                    )
                )
            ),
            status = AppBskyActorDefsStatusView(
                status = "app.bsky.actor.status#live",
                record = buildJsonObject {},
                uri = ATProtocolURI("at://did:plc:alice/app.bsky.actor.status/self"),
                cid = CID("bafyreia123"),
                isDisabled = false,
                embed = AppBskyActorDefsStatusViewEmbedUnion.View(
                    StandaloneExternalView(
                        external = AppBskyEmbedExternalViewExternal(
                            uri = URI.parse("https://twitch.tv/alice"),
                            title = "Streaming Game",
                            description = "Come watch",
                        )
                    )
                )
            )
        )

        val domain = detailed.toDomain()

        assertEquals("did:plc:alice", domain.did)
        assertEquals("alice.bsky.social", domain.handle)
        assertEquals("Alice", domain.displayName)
        assertEquals("A bio about Alice", domain.description)
        assertEquals("https://example.com/avatar.jpg", domain.avatarUrl)
        assertEquals("https://example.com/banner.jpg", domain.bannerUrl)
        assertEquals(100, domain.followersCount)
        assertEquals(50, domain.followsCount)
        assertEquals(200, domain.postsCount)

        assertTrue(domain.isFollowing)
        assertTrue(domain.isFollowedBy)
        assertTrue(domain.isMuted)
        assertFalse(domain.isBlocked)

        assertEquals(2, domain.associated.listsCount)
        assertEquals(3, domain.associated.feedgensCount)
        assertEquals(1, domain.associated.starterPacksCount)
        assertEquals("all", domain.associated.chatAllowIncoming)

        assertNotNull(domain.knownFollowersPreview)
        assertEquals(5, domain.knownFollowersPreview?.count)
        assertEquals(1, domain.knownFollowersPreview?.followers?.size)
        assertEquals("did:plc:bob", domain.knownFollowersPreview?.followers?.first()?.did)

        assertNotNull(domain.verification)
        assertEquals("valid", domain.verification?.verifiedStatus)
        assertEquals(1, domain.verification?.verifications?.size)

        assertNotNull(domain.status)
        assertEquals("https://twitch.tv/alice", domain.status?.external?.uri)
        assertEquals("Streaming Game", domain.status?.external?.title)
    }

    @Test
    fun `toDomain handles minimal ProfileViewDetailed with all nulls`() {
        val minimal = AppBskyActorDefsProfileViewDetailed(
            did = DID.parse("did:plc:minimal"),
            handle = Handle("minimal.bsky.social"),
        )

        val domain = minimal.toDomain()

        assertEquals("did:plc:minimal", domain.did)
        assertEquals("minimal.bsky.social", domain.handle)
        assertNull(domain.displayName)
        assertNull(domain.description)
        assertEquals(0, domain.followersCount)
        assertEquals(0, domain.followsCount)
        assertEquals(0, domain.postsCount)
        assertFalse(domain.isFollowing)
        assertFalse(domain.isFollowedBy)
        assertFalse(domain.isMuted)
        assertFalse(domain.isBlocked)
        assertNull(domain.knownFollowersPreview)
        assertNull(domain.verification)
        assertNull(domain.status)
    }

    @Test
    fun `verification toDomain maps verified state`() {
        val state =
            AppBskyActorDefsVerificationState(
                verifiedStatus = "valid",
                trustedVerifierStatus = "none",
                verifications =
                    listOf(
                        AppBskyActorDefsVerificationView(
                            issuer = DID.parse("did:plc:verifier"),
                            issuerHandle = Handle("verifier.bsky.social"),
                            uri = ATProtocolURI("at://did:plc:verifier/app.bsky.graph.verification/1"),
                            isValid = true,
                            createdAt = ATProtocolDate("2025-01-01T00:00:00Z"),
                        ),
                    ),
            )

        val domain = state.toDomain()

        assertEquals("valid", domain.verifiedStatus)
        assertEquals("none", domain.trustedVerifierStatus)
        assertEquals(1, domain.verifications.size)
        assertEquals("did:plc:verifier", domain.verifications.first().issuerDid)
        assertEquals("verifier.bsky.social", domain.verifications.first().issuerHandle)
        assertTrue(domain.verifications.first().isValid)
    }

    @Test
    fun `verification toDomain maps trusted verifier state`() {
        val state =
            AppBskyActorDefsVerificationState(
                verifiedStatus = "none",
                trustedVerifierStatus = "valid",
                verifications = emptyList(),
            )

        val domain = state.toDomain()

        assertEquals("none", domain.verifiedStatus)
        assertEquals("valid", domain.trustedVerifierStatus)
        assertTrue(domain.verifications.isEmpty())
    }

    @Test
    fun `verification toDomain maps invalid and null fields safely`() {
        val invalid =
            AppBskyActorDefsVerificationState(
                verifiedStatus = "invalid",
                trustedVerifierStatus = "invalid",
                verifications =
                    listOf(
                        AppBskyActorDefsVerificationView(
                            issuer = DID.parse("did:plc:revoked"),
                            issuerHandle = null,
                            uri = ATProtocolURI("at://did:plc:revoked/app.bsky.graph.verification/2"),
                            isValid = false,
                            createdAt = ATProtocolDate("2025-01-02T00:00:00Z"),
                        ),
                    ),
            ).toDomain()

        assertEquals("invalid", invalid.verifiedStatus)
        assertEquals("invalid", invalid.trustedVerifierStatus)
        assertFalse(invalid.verifications.first().isValid)
        assertNull(invalid.verifications.first().issuerHandle)

        val nullState: AppBskyActorDefsVerificationState? = null
        assertNull(nullState?.toDomain())
    }

    @Test
    fun `toProfileView propagates verification across ProfileView, ProfileViewDetailed, and ProfileViewBasic`() {
        val verification =
            AppBskyActorDefsVerificationState(
                verifiedStatus = "valid",
                trustedVerifierStatus = "none",
                verifications = emptyList(),
            )

        val profileView =
            blue.catbird.petrel.generated
                .AppBskyActorDefsProfileView(
                    did = DID.parse("did:plc:view"),
                    handle = Handle("view.bsky.social"),
                    verification = verification,
                ).toProfileView()
        assertEquals("valid", profileView.verification?.verifiedStatus)

        val detailedView =
            AppBskyActorDefsProfileViewDetailed(
                did = DID.parse("did:plc:detailed"),
                handle = Handle("detailed.bsky.social"),
                verification = verification,
            ).toProfileView()
        assertEquals("valid", detailedView.verification?.verifiedStatus)

        val basicView =
            AppBskyActorDefsProfileViewBasic(
                did = DID.parse("did:plc:basic"),
                handle = Handle("basic.bsky.social"),
                verification = verification,
            ).toProfileView()
        assertEquals("valid", basicView.verification?.verifiedStatus)
    }
}
