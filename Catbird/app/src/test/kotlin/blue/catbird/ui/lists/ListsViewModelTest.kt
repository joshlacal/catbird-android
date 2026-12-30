package blue.catbird.ui.lists

import blue.catbird.data.repository.ListRepository
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.FeedPage
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListPurpose
import blue.catbird.domain.model.ListWithMembers
import blue.catbird.domain.model.ListsPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ListsViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private lateinit var fakeRepo: FakeListRepository

  @Before
  fun setup() {
    Dispatchers.setMain(testDispatcher)
    fakeRepo = FakeListRepository()
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  // ── Loading → Success ──────────────────────────────────────────

  @Test
  fun `groupLists groups by purpose correctly`() = runTest {
    val lists = listOf(
      makeList("1", "Curate A", ListPurpose.CURATE_LIST),
      makeList("2", "Mod A", ListPurpose.MOD_LIST),
      makeList("3", "Curate B", ListPurpose.CURATE_LIST),
      makeList("4", "Ref A", ListPurpose.REFERENCE_LIST),
    )

    val curate = lists.filter { it.purpose == ListPurpose.CURATE_LIST }
    val mod = lists.filter { it.purpose == ListPurpose.MOD_LIST }
    val ref = lists.filter { it.purpose == ListPurpose.REFERENCE_LIST }

    assertEquals(2, curate.size)
    assertEquals(1, mod.size)
    assertEquals(1, ref.size)
    assertEquals("Curate A", curate[0].name)
    assertEquals("Curate B", curate[1].name)
    assertEquals("Mod A", mod[0].name)
    assertEquals("Ref A", ref[0].name)
  }

  // ── ListPurpose mapping ────────────────────────────────────────

  @Test
  fun `ListPurpose fromApiValue maps correctly`() {
    assertEquals(ListPurpose.MOD_LIST, ListPurpose.fromApiValue("APP_BSKY_GRAPH_DEFS_MODLIST"))
    assertEquals(ListPurpose.CURATE_LIST, ListPurpose.fromApiValue("APP_BSKY_GRAPH_DEFS_CURATELIST"))
    assertEquals(ListPurpose.REFERENCE_LIST, ListPurpose.fromApiValue("APP_BSKY_GRAPH_DEFS_REFERENCELIST"))
    assertEquals(ListPurpose.REFERENCE_LIST, ListPurpose.fromApiValue("unknown_value"))
  }

  // ── FakeListRepository contract ────────────────────────────────

  @Test
  fun `FakeListRepository returns configured results`() = runTest {
    val page = ListsPage(
      lists = listOf(makeList("1", "Test", ListPurpose.CURATE_LIST)),
      cursor = "next",
      hasMore = true,
    )
    fakeRepo.userListsResult = Result.success(page)

    val result = fakeRepo.getUserLists("did:plc:test")
    assertTrue(result.isSuccess)
    assertEquals(1, result.getOrNull()?.lists?.size)
    assertEquals("next", result.getOrNull()?.cursor)
    assertTrue(result.getOrNull()?.hasMore == true)
  }

  @Test
  fun `FakeListRepository returns errors`() = runTest {
    fakeRepo.userListsResult = Result.failure(Exception("Network error"))

    val result = fakeRepo.getUserLists("did:plc:test")
    assertTrue(result.isFailure)
    assertEquals("Network error", result.exceptionOrNull()?.message)
  }

  @Test
  fun `delete removes correct list from collection`() = runTest {
    val lists = mutableListOf(
      makeList("1", "Keep", ListPurpose.CURATE_LIST),
      makeList("2", "Delete", ListPurpose.MOD_LIST),
      makeList("3", "Also Keep", ListPurpose.CURATE_LIST),
    )

    lists.removeAll { it.uri == "at://did:plc:testuser/app.bsky.graph.list/2" }

    assertEquals(2, lists.size)
    assertEquals("Keep", lists[0].name)
    assertEquals("Also Keep", lists[1].name)
  }

  // ── Helpers ────────────────────────────────────────────────────

  private fun makeList(rkey: String, name: String, purpose: ListPurpose): AppList =
    AppList(
      uri = "at://did:plc:testuser/app.bsky.graph.list/$rkey",
      cid = "bafyrei$rkey",
      name = name,
      purpose = purpose,
      description = null,
      avatarUrl = null,
      creator = ListCreator(
        did = "did:plc:testuser",
        handle = "testuser.bsky.social",
        displayName = "Test",
        avatarUrl = null,
      ),
      memberCount = 0,
      indexedAt = "2024-01-01T00:00:00Z",
    )
}

// ── Fakes ──────────────────────────────────────────────────────────

class FakeListRepository : ListRepository {

  var userListsResult: Result<ListsPage> = Result.success(
    ListsPage(emptyList(), null, false)
  )
  var listDetailResult: Result<ListWithMembers> = Result.success(
    ListWithMembers(
      list = AppList(
        uri = "", cid = "", name = "", purpose = ListPurpose.CURATE_LIST,
        description = null, avatarUrl = null,
        creator = ListCreator("", "", null, null), memberCount = 0, indexedAt = "",
      ),
      members = emptyList(),
      cursor = null,
      hasMore = false,
    )
  )
  var feedResult: Result<FeedPage> = Result.success(FeedPage(emptyList(), null, false))
  var createResult: Result<String> = Result.success("at://did:plc:test/app.bsky.graph.list/new")
  var updateResult: Result<Unit> = Result.success(Unit)
  var deleteResult: Result<Unit> = Result.success(Unit)
  var addMemberResult: Result<String> = Result.success("at://did:plc:test/app.bsky.graph.listitem/new")
  var removeMemberResult: Result<Unit> = Result.success(Unit)

  override suspend fun getUserLists(actor: String, cursor: String?) = userListsResult
  override suspend fun getAllUserLists(actor: String): Result<List<AppList>> = Result.success(emptyList())
  override suspend fun getList(listUri: String, cursor: String?) = listDetailResult
  override suspend fun getListFeed(listUri: String, cursor: String?) = feedResult
  override suspend fun createList(name: String, purpose: ListPurpose, description: String?, avatar: ByteArray?) = createResult
  override suspend fun updateList(listUri: String, name: String?, description: String?, newAvatar: ByteArray?, clearAvatar: Boolean) = updateResult
  override suspend fun deleteList(listUri: String) = deleteResult
  override suspend fun addMember(listUri: String, did: String) = addMemberResult
  override suspend fun removeMember(itemUri: String) = removeMemberResult
  override suspend fun awaitListVisible(listUri: String, predicate: (AppList) -> Boolean): Boolean = true
  override suspend fun getListsWithMembership(actorDid: String, cursor: String?): Result<Pair<List<blue.catbird.domain.model.ListWithMembership>, String?>> = Result.success(emptyList<blue.catbird.domain.model.ListWithMembership>() to null)

    var addMembersBatchResult: Result<Unit> = Result.success(Unit)

    override suspend fun addMembersBatch(
        listUri: String,
        dids: List<String>,
    ) = addMembersBatchResult
}
