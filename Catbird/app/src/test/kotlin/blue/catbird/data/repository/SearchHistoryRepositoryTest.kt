package blue.catbird.data.repository

import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.local.dao.SearchHistoryDao
import blue.catbird.data.local.entities.RecentProfileEntity
import blue.catbird.data.local.entities.SavedSearchEntity
import blue.catbird.data.local.entities.SearchHistoryEntity
import blue.catbird.domain.search.SavedSearch
import blue.catbird.domain.search.SearchFilters
import blue.catbird.domain.search.SearchQueryParser
import blue.catbird.domain.search.SearchTab
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SearchHistoryRepositoryTest {
    private val dao: SearchHistoryDao = mockk(relaxed = true)
    private val authRepository: AuthRepository = mockk(relaxed = true)
    private lateinit var repo: SearchHistoryRepository

    @Before
    fun setup() {
        every { authRepository.authState } returns MutableStateFlow(AuthState.Authenticated("did:plc:user1"))
        repo = SearchHistoryRepository(dao, authRepository)
    }

    @Test
    fun `saved searches retain names filters and tabs for their owning account`() =
        runTest {
            val stored = slot<SavedSearchEntity>()
            coEvery { dao.save(capture(stored)) } returns Unit
            val search =
                SavedSearch(
                    name = "Marsh birds",
                    query = "heron",
                    filters = SearchFilters(lang = "en", excludeDomain = "birds.example"),
                    tab = SearchTab.LATEST,
                    createdAt = 100,
                )
            repo.save(search)
            val record = stored.captured
            assertEquals("did:plc:user1", record.ownerDid)
            every { dao.observeSaved("did:plc:user1") } returns MutableStateFlow(listOf(record))
            assertEquals(listOf(search), repo.observeSavedSearches().first())
            repo.deleteSavedSearch(search.name)
            coVerify { dao.deleteSaved("did:plc:user1", "Marsh birds") }
        }

    @Test
    fun `recordSearch upserts and trims terms`() =
        runTest {
            val slot = slot<SearchHistoryEntity>()
            coEvery { dao.upsertTerm(capture(slot)) } returns Unit

            val filters = SearchFilters(media = true)
            repo.recordSearch("cats", filters)

            coVerify { dao.upsertTerm(any()) }
            coVerify { dao.trimTerms("did:plc:user1") }
            assertEquals("did:plc:user1", slot.captured.ownerDid)
            assertTrue(slot.captured.serialized.contains("cats"))
        }

    @Test
    fun `observeTermHistory emits parsed search filters and query`() =
        runTest {
            val serialized1 = SearchQueryParser.serializeHistoryEntry("cats", SearchFilters(media = true))
            val serialized2 = SearchQueryParser.serializeHistoryEntry("dogs", SearchFilters())

            val entities =
                listOf(
                    SearchHistoryEntity(ownerDid = "did:plc:user1", serialized = serialized1, updatedAt = 200L),
                    SearchHistoryEntity(ownerDid = "did:plc:user1", serialized = serialized2, updatedAt = 100L),
                )
            every { dao.observeTerms("did:plc:user1") } returns MutableStateFlow(entities)

            val history = repo.observeTermHistory().first()
            assertEquals(2, history.size)
            assertEquals("cats", history[0].first)
            assertTrue(history[0].second.media)
            assertEquals("dogs", history[1].first)
            assertTrue(history[1].second.isEmpty())
        }

    @Test
    fun `recordProfile upserts and trims recent profiles`() =
        runTest {
            val slot = slot<RecentProfileEntity>()
            coEvery { dao.upsertProfile(capture(slot)) } returns Unit

            repo.recordProfile("did:plc:alice")

            coVerify { dao.upsertProfile(any()) }
            coVerify { dao.trimProfiles("did:plc:user1") }
            assertEquals("did:plc:user1", slot.captured.ownerDid)
            assertEquals("did:plc:alice", slot.captured.did)
        }
}
