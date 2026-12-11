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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class SearchHistoryRepository
    @Inject
    constructor(
        private val dao: SearchHistoryDao,
        private val authRepository: AuthRepository,
    ) {
        private val currentOwnerDid: String
            get() = (authRepository.authState.value as? AuthState.Authenticated)?.did ?: "pwi"

        private val json = Json { ignoreUnknownKeys = true }

        fun observeSavedSearches(): Flow<List<SavedSearch>> =
            authRepository.authState.flatMapLatest { state ->
                val did = (state as? AuthState.Authenticated)?.did ?: "pwi"
                dao.observeSaved(did).map { records ->
                    records.mapNotNull { record ->
                        val filters =
                            runCatching { json.decodeFromString<SearchFilters>(record.filters) }.getOrNull()
                                ?: return@mapNotNull null
                        val tab = SearchTab.entries.firstOrNull { it.name == record.tab } ?: SearchTab.TOP
                        SavedSearch(record.name, record.query, filters, tab, record.createdAt)
                    }
                }
            }

        suspend fun save(search: SavedSearch) {
            val name = search.name.trim()
            if (name.isEmpty() || (search.query.isBlank() && search.filters.isEmpty())) return
            dao.save(
                SavedSearchEntity(
                    ownerDid = currentOwnerDid,
                    name = name,
                    query = search.query,
                    filters = json.encodeToString(search.filters),
                    tab = search.tab.name,
                    createdAt = search.createdAt,
                    lastUsed = search.createdAt,
                ),
            )
        }

        suspend fun markSavedSearchUsed(name: String) = dao.touchSaved(currentOwnerDid, name, System.currentTimeMillis())

        suspend fun deleteSavedSearch(name: String) = dao.deleteSaved(currentOwnerDid, name)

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

        suspend fun recordSearch(
            q: String,
            filters: SearchFilters,
        ) {
            val trimmed = q.trim()
            if (trimmed.isEmpty() && filters.isEmpty()) return
            val did = currentOwnerDid
            val serialized = SearchQueryParser.serializeHistoryEntry(trimmed, filters)
            dao.upsertTerm(
                SearchHistoryEntity(
                    ownerDid = did,
                    serialized = serialized,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            dao.trimTerms(did)
        }

        suspend fun removeSearch(
            q: String,
            filters: SearchFilters,
        ) {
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
                ),
            )
            dao.trimProfiles(did)
        }

        suspend fun removeProfile(profileDid: String) {
            val did = currentOwnerDid
            dao.deleteProfile(did, profileDid)
        }
    }
