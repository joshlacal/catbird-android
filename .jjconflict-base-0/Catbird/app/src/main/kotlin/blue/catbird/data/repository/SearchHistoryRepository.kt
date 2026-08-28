package blue.catbird.data.repository

import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.local.dao.SearchHistoryDao
import blue.catbird.data.local.entities.RecentProfileEntity
import blue.catbird.data.local.entities.SearchHistoryEntity
import blue.catbird.domain.search.SearchFilters
import blue.catbird.domain.search.SearchQueryParser
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class SearchHistoryRepository @Inject constructor(
    private val dao: SearchHistoryDao,
    private val authRepository: AuthRepository,
) {

    private val currentOwnerDid: String
        get() = (authRepository.authState.value as? AuthState.Authenticated)?.did ?: "pwi"

    fun observeTermHistory(): Flow<List<Pair<String, SearchFilters>>> {
        return authRepository.authState.flatMapLatest { state ->
            val did = (state as? AuthState.Authenticated)?.did ?: "pwi"
            dao.observeTerms(did).map { entities ->
                entities.map { entity ->
                    SearchQueryParser.parseHistoryEntry(entity.serialized)
                }
            }
        }
    }

    suspend fun recordSearch(q: String, filters: SearchFilters) {
        val trimmed = q.trim()
        if (trimmed.isEmpty() && filters.isEmpty()) return
        val did = currentOwnerDid
        val serialized = SearchQueryParser.serializeHistoryEntry(trimmed, filters)
        dao.upsertTerm(
            SearchHistoryEntity(
                ownerDid = did,
                serialized = serialized,
                updatedAt = System.currentTimeMillis(),
            )
        )
        dao.trimTerms(did)
    }

    suspend fun removeSearch(q: String, filters: SearchFilters) {
        val did = currentOwnerDid
        val serialized = SearchQueryParser.serializeHistoryEntry(q.trim(), filters)
        dao.deleteTerm(did, serialized)
    }

    fun observeRecentProfileDids(): Flow<List<String>> {
        return authRepository.authState.flatMapLatest { state ->
            val did = (state as? AuthState.Authenticated)?.did ?: "pwi"
            dao.observeProfiles(did).map { entities ->
                entities.map { it.did }
            }
        }
    }

    suspend fun recordProfile(profileDid: String) {
        if (profileDid.isBlank()) return
        val did = currentOwnerDid
        dao.upsertProfile(
            RecentProfileEntity(
                ownerDid = did,
                did = profileDid,
                updatedAt = System.currentTimeMillis(),
            )
        )
        dao.trimProfiles(did)
    }

    suspend fun removeProfile(profileDid: String) {
        val did = currentOwnerDid
        dao.deleteProfile(did, profileDid)
    }
}
