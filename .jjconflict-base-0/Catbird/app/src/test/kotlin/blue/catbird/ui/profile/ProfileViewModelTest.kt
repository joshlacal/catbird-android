package blue.catbird.ui.profile

import blue.catbird.data.repository.ProfileRepository
import blue.catbird.feature.profile.ProfileTab
import blue.catbird.feature.profile.ProfileUiState
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPage
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FollowPage
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private lateinit var fakeRepo: FakeProfileRepository

  @Before
  fun setup() {
    Dispatchers.setMain(testDispatcher)
    fakeRepo = FakeProfileRepository()
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  // ── ProfileRepository unit tests ──────────────────────────────────────

  @Test
  fun `getProfile returns detailed profile`() = runTest {
    val result = fakeRepo.getProfile("did:plc:alice")
    assertTrue(result.isSuccess)
    val profile = result.getOrThrow()
    assertEquals("did:plc:alice", profile.did)
    assertEquals("alice.bsky.social", profile.handle)
    assertEquals("Alice", profile.displayName)
    assertEquals(42, profile.followersCount)
    assertEquals(10, profile.followsCount)
    assertEquals(100, profile.postsCount)
  }

  @Test
  fun `getProfile returns failure for unknown actor`() = runTest {
    val result = fakeRepo.getProfile("did:plc:unknown")
    assertTrue(result.isFailure)
  }

  @Test
  fun `getAuthorFeed returns posts with cursor`() = runTest {
    val result = fakeRepo.getAuthorFeed("did:plc:alice", null, null)
    assertTrue(result.isSuccess)
    val page = result.getOrThrow()
    assertEquals(2, page.posts.size)
    assertEquals("cursor-2", page.cursor)
    assertTrue(page.hasMore)
  }

  @Test
  fun `getFollowers returns profiles`() = runTest {
    val result = fakeRepo.getFollowers("did:plc:alice", null)
    assertTrue(result.isSuccess)
    val page = result.getOrThrow()
    assertEquals(1, page.profiles.size)
    assertEquals("did:plc:bob", page.profiles[0].did)
  }

  @Test
  fun `getFollowing returns profiles`() = runTest {
    val result = fakeRepo.getFollowing("did:plc:alice", null)
    assertTrue(result.isSuccess)
    val page = result.getOrThrow()
    assertEquals(1, page.profiles.size)
    assertEquals("did:plc:carol", page.profiles[0].did)
  }

  @Test
  fun `followUser returns follow URI`() = runTest {
    val result = fakeRepo.followUser("did:plc:bob")
    assertTrue(result.isSuccess)
    assertTrue(result.getOrThrow().startsWith("at://"))
  }

  @Test
  fun `unfollowUser succeeds`() = runTest {
    val result = fakeRepo.unfollowUser("at://did:plc:alice/app.bsky.graph.follow/abc123")
    assertTrue(result.isSuccess)
  }

  @Test
  fun `blockUser returns block URI`() = runTest {
    val result = fakeRepo.blockUser("did:plc:bob")
    assertTrue(result.isSuccess)
    assertTrue(result.getOrThrow().startsWith("at://"))
  }

  @Test
  fun `unblockUser succeeds`() = runTest {
    val result = fakeRepo.unblockUser("at://did:plc:alice/app.bsky.graph.block/abc123")
    assertTrue(result.isSuccess)
  }

  @Test
  fun `muteUser succeeds`() = runTest {
    val result = fakeRepo.muteUser("did:plc:bob")
    assertTrue(result.isSuccess)
  }

  @Test
  fun `unmuteUser succeeds`() = runTest {
    val result = fakeRepo.unmuteUser("did:plc:bob")
    assertTrue(result.isSuccess)
  }

  @Test
  fun `updateProfile succeeds`() = runTest {
    val result = fakeRepo.updateProfile("New Name", "New bio", null, null)
    assertTrue(result.isSuccess)
  }

  // ── ProfileTab tests ──────────────────────────────────────────────────
  // (Pre-rebuild this enum was named FeedTab; the rebuilt counterpart is
  // blue.catbird.feature.profile.ProfileTab with identical filters/labels.)

  @Test
  fun `ProfileTab has correct AT Protocol filters`() {
    assertEquals("posts_no_replies", ProfileTab.POSTS.filter)
    assertEquals("posts_with_replies", ProfileTab.REPLIES.filter)
    assertEquals("posts_with_media", ProfileTab.MEDIA.filter)
    assertEquals(null, ProfileTab.LIKES.filter)
  }

  @Test
  fun `ProfileTab has correct display labels`() {
    assertEquals("Posts", ProfileTab.POSTS.label)
    assertEquals("Replies", ProfileTab.REPLIES.label)
    assertEquals("Media", ProfileTab.MEDIA.label)
    assertEquals("Likes", ProfileTab.LIKES.label)
  }

  // ── ProfileUiState tests ──────────────────────────────────────────────
  // (Pre-rebuild ProfileUiState was a sealed class with a Success case;
  // the rebuilt counterpart is a single data class.)

  @Test
  fun `ProfileUiState holds profile and feed posts`() {
    val profile = makeProfile("did:plc:alice")
    val posts = listOf(makeFeedPost("at://did:plc:alice/app.bsky.feed.post/1"))
    val state = ProfileUiState(
      profile = profile,
      isOwnProfile = true,
      posts = mapOf(ProfileTab.POSTS to posts),
      selectedTab = ProfileTab.POSTS,
      isLoading = false,
      hasMore = mapOf(ProfileTab.POSTS to false),
    )
    assertEquals("did:plc:alice", state.profile?.did)
    assertEquals(1, state.currentPosts.size)
    assertTrue(state.isOwnProfile)
    assertEquals(ProfileTab.POSTS, state.selectedTab)
  }
}

// ── Test helpers ─────────────────────────────────────────────────────────

private fun makeProfile(did: String) = ProfileDetailed(
  did = did,
  handle = "alice.bsky.social",
  displayName = "Alice",
  description = "Hello world",
  avatarUrl = null,
  bannerUrl = null,
  followersCount = 42,
  followsCount = 10,
  postsCount = 100,
  isFollowing = false,
  isFollowedBy = false,
  followUri = null,
  isBlocked = false,
  blockUri = null,
  isMuted = false,
  labels = emptyList(),
  indexedAt = "2024-01-01T00:00:00Z",
)

private fun makeFeedPost(uri: String) = FeedPost(
  uri = uri,
  cid = "bafyrei123",
  author = FeedAuthor(
    did = "did:plc:alice",
    handle = "alice.bsky.social",
    displayName = "Alice",
    avatarUrl = null,
  ),
  text = "Hello world",
  indexedAt = "2024-01-01T00:00:00Z",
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
  labels = emptyList(),
  reason = null,
  reply = null,
)

// ── Fake ProfileRepository ──────────────────────────────────────────────

private class FakeProfileRepository : ProfileRepository {

  override fun getMember(did: String) = kotlinx.coroutines.flow.flowOf(null)
  override suspend fun fetchProfiles(dids: List<String>) {}
  override suspend fun fetchProfilesForOwner(ownerUserDID: String, dids: List<String>) {}
  override suspend fun updateMemberProfile(did: String) {}
  override suspend fun searchProfiles(query: String, limit: Int) = emptyList<blue.catbird.data.repository.ActorSearchProfile>()

  override suspend fun getProfile(actor: String): Result<ProfileDetailed> {
    if (actor == "did:plc:unknown") return Result.failure(Exception("Not found"))
    return Result.success(makeProfile(actor))
  }

  override suspend fun getAuthorFeed(actor: String, filter: String?, cursor: String?): Result<FeedPage> {
    val posts = listOf(
      makeFeedPost("at://$actor/app.bsky.feed.post/1"),
      makeFeedPost("at://$actor/app.bsky.feed.post/2"),
    )
    return Result.success(FeedPage(posts = posts, cursor = "cursor-2", hasMore = true))
  }

  override suspend fun getActorLikes(actor: String, cursor: String?, isCurrentUser: Boolean): Result<FeedPage> {
    return Result.success(FeedPage(posts = emptyList(), cursor = null, hasMore = false))
  }

  override suspend fun getKnownFollowers(actor: String, cursor: String?): Result<FollowPage> {
    return Result.success(FollowPage(profiles = emptyList(), cursor = null, hasMore = false))
  }

  override suspend fun getFollowers(actor: String, cursor: String?): Result<FollowPage> {
    return Result.success(FollowPage(
      profiles = listOf(ProfileView(
        did = "did:plc:bob",
        handle = "bob.bsky.social",
        displayName = "Bob",
        avatarUrl = null,
        description = null,
        isFollowing = false,
        followUri = null,
        isFollowedBy = false,
      )),
      cursor = null,
      hasMore = false,
    ))
  }

  override suspend fun getFollowing(actor: String, cursor: String?): Result<FollowPage> {
    return Result.success(FollowPage(
      profiles = listOf(ProfileView(
        did = "did:plc:carol",
        handle = "carol.bsky.social",
        displayName = "Carol",
        avatarUrl = null,
        description = null,
        isFollowing = false,
        followUri = null,
        isFollowedBy = false,
      )),
      cursor = null,
      hasMore = false,
    ))
  }

  override suspend fun followUser(did: String): Result<String> =
    Result.success("at://did:plc:self/app.bsky.graph.follow/abc123")

  override suspend fun unfollowUser(followUri: String): Result<Unit> =
    Result.success(Unit)

  override suspend fun blockUser(did: String): Result<String> =
    Result.success("at://did:plc:self/app.bsky.graph.block/abc123")

  override suspend fun unblockUser(blockUri: String): Result<Unit> =
    Result.success(Unit)

  override suspend fun muteUser(did: String): Result<Unit> =
    Result.success(Unit)

  override suspend fun unmuteUser(did: String): Result<Unit> =
    Result.success(Unit)

  override suspend fun updateProfile(
    displayName: String?,
    description: String?,
    avatar: ByteArray?,
    banner: ByteArray?,
  ): Result<Unit> = Result.success(Unit)

  override suspend fun getSelfProfileRecord(): Result<blue.catbird.data.repository.SelfProfileRecord> =
    Result.success(blue.catbird.data.repository.SelfProfileRecord(null, null))

  override suspend fun uploadBlob(data: ByteArray): Result<blue.catbird.petrel.core.types.Blob> =
    Result.failure(Exception("Not implemented"))

  override suspend fun updateProfileRecord(record: kotlinx.serialization.json.JsonObject, swapRecord: String?): Result<Unit> =
    Result.success(Unit)
}
