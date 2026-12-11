package blue.catbird.feature.moderation.inbox

import blue.catbird.R
import blue.catbird.data.auth.AccountManager
import blue.catbird.petrel.generated.ToolsOzoneInboxGetUnreadCountUnreadCounts
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.util.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModerationInboxViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val repository = mockk<ModerationInboxRepository>()
    private val did = MutableStateFlow<String?>("did:plc:alice")
    private val accounts = mockk<AccountManager> { every { currentDid } returns did }

    @Test
    fun unreadDeniedAndUnsupportedRemainDistinct() {
        fun error(
            status: Int,
            body: String,
        ): Int =
            (runCatching { ATProtoResponse<Unit>(status, null, body).requireInboxData() }.exceptionOrNull() as InboxException).explanation
        assertEquals(R.string.inbox_refused, error(400, """{"error":"ScopeMissing"}"""))
        assertEquals(R.string.inbox_unsupported, error(501, ""))
        assertEquals(R.string.inbox_not_found, error(404, """{"error":"NotFound"}"""))
        assertEquals(R.string.inbox_already_appealed, error(400, """{"error":"AlreadyAppealed"}"""))
    }

    @Test
    fun pageUsesOpaqueCursorDeduplicatesAndStopsOnRepeatedCursor() =
        runTest(main.testDispatcher) {
            val id = checkNotNull(did.value)
            val token = "b/+?=="
            val row = InboxRow("42", R.string.inbox_update, "2026-12-08T10:00:00Z", true, null)
            coEvery { repository.counts(id) } returns ToolsOzoneInboxGetUnreadCountUnreadCounts(total = 0)
            coEvery { repository.standing(id) } throws InboxException(R.string.inbox_load_error)
            coEvery { repository.page(id, InboxSection.Activity, null) } returns InboxPage(listOf(row), token)
            coEvery { repository.page(id, InboxSection.Activity, token) } returns InboxPage(listOf(row, row.copy(key = "43")), token)
            val model = ModerationInboxViewModel(repository, accounts)
            model.more()
            model.more()
            assertEquals(
                listOf("42", "43"),
                model.state.value.items
                    .map { it.key },
            )
            assertNull(model.state.value.cursor)
            coVerify(exactly = 1) { repository.page(id, InboxSection.Activity, token) }
            coVerify(exactly = 0) { repository.markSeen(any(), any()) }
        }

    @Test
    fun switchingAccountsClearsRowsAndCancelsThePreviousDetail() =
        runTest(main.testDispatcher) {
            val alice = checkNotNull(did.value)
            val bob = "did:plc:bob"
            val target = InboxTarget.Report(42)
            val row = InboxRow("42", R.string.inbox_reported_content, "2026-12-08T10:00:00Z", false, target)
            coEvery { repository.counts(alice) } returns ToolsOzoneInboxGetUnreadCountUnreadCounts(total = 0)
            coEvery { repository.standing(alice) } throws InboxException(R.string.inbox_load_error)
            coEvery { repository.page(alice, InboxSection.Activity, null) } returns InboxPage(listOf(row), null)
            coEvery { repository.detail(alice, target) } coAnswers { awaitCancellation() }
            coEvery { repository.counts(bob) } throws InboxException(R.string.inbox_refused)
            val model = ModerationInboxViewModel(repository, accounts)
            model.open(target)
            did.value = bob
            assertEquals(emptyList<InboxRow>(), model.state.value.items)
            assertNull(model.state.value.overlay)
            assertEquals(R.string.inbox_refused, model.state.value.error)
        }
}
