package blue.catbird.data.prefs

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.local.dao.PreferencesCacheDao
import blue.catbird.data.local.entities.PreferencesCacheEntity
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.FeedViewPrefs
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.settings.ContentLabelPref
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.data.settings.ThreadSort
import blue.catbird.di.ApplicationScope
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPref
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPrefPostgateEmbeddingRulesUnion
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion
import blue.catbird.petrel.generated.AppBskyActorDefsPreferencesPreferencesUnion
import blue.catbird.petrel.generated.AppBskyActorGetPreferencesParameters
import blue.catbird.petrel.generated.AppBskyActorPutPreferencesInput
import blue.catbird.petrel.generated.getPreferences
import blue.catbird.petrel.generated.putPreferences
import blue.catbird.util.Tid
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import javax.inject.Inject
import javax.inject.Singleton

class PreferencesAccountChangedException(
    message: String = "Active account changed during preferences update",
) : IllegalStateException(message)

data class AccountPreferencesSnapshot(
    val accountDid: String,
    val preferences: BskyPreferences,
)

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class PreferencesRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val atProtoClient: ATProtoClient,
        private val dao: PreferencesCacheDao,
        private val authRepository: AuthRepository,
        private val settingsRepository: SettingsRepository,
        @ApplicationScope private val scope: CoroutineScope,
    ) {
        private val _preferences = MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        val preferences: StateFlow<BskyPreferences> = _preferences.asStateFlow()

        private val _preferencesSnapshot = MutableStateFlow<AccountPreferencesSnapshot?>(null)
        val preferencesSnapshot: StateFlow<AccountPreferencesSnapshot?> = _preferencesSnapshot.asStateFlow()

        private val writeMutex = Mutex()
        private val prefs: SharedPreferences = context.getSharedPreferences("catbird_preferences_meta", Context.MODE_PRIVATE)

        private val json =
            Json {
                ignoreUnknownKeys = true
                isLenient = true
                encodeDefaults = true
            }

        init {
            scope.launch {
                authRepository.authState
                    .map { (it as? AuthState.Authenticated)?.did }
                    .distinctUntilChanged()
                    .collectLatest { did ->
                        if (did != null) {
                            if (_preferencesSnapshot.value?.accountDid != did) {
                                _preferencesSnapshot.value = null
                            }
                            loadCachedPreferences(did)
                            refresh()
                        } else {
                            _preferencesSnapshot.value = null
                            _preferences.value = PreferencesMapper.LOGGED_OUT_DEFAULTS
                        }
                    }
            }
        }

        private fun currentAuthenticatedDid(): String? = (authRepository.authState.value as? AuthState.Authenticated)?.did

        private suspend fun loadCachedPreferences(did: String) {
            try {
                val cached = dao.get(did)
                if (cached != null && currentAuthenticatedDid() == did) {
                    val raw = json.decodeFromString<List<AppBskyActorDefsPreferencesPreferencesUnion>>(cached.rawJson)
                    val parsed = withLocalThreadView(did, PreferencesMapper.fromUnion(raw))
                    _preferences.value = parsed
                    _preferencesSnapshot.value = AccountPreferencesSnapshot(accountDid = did, preferences = parsed)
                }
            } catch (e: Exception) {
                Timber.w(e, "Failed to load cached preferences for $did")
            }
        }

        suspend fun refresh(): Result<BskyPreferences> {
            val currentDid =
                currentAuthenticatedDid()
                    ?: return Result.success(PreferencesMapper.LOGGED_OUT_DEFAULTS)

            return runCatching {
                val raw = fetchRemote().getOrThrow()
                if (currentAuthenticatedDid() != currentDid) {
                    return@runCatching _preferences.value
                }
                val parsed = PreferencesMapper.fromUnion(raw)

                // Check and run one-shot legacy migration if needed
                val migrated = checkAndMigrateLegacyPrefs(currentDid, raw, parsed)
                val finalPrefs =
                    if (migrated != null) {
                        // Legacy prefs were migrated and pushed
                        migrated
                    } else {
                        if (currentAuthenticatedDid() != currentDid) {
                            return@runCatching _preferences.value
                        }
                        publish(currentDid, raw, parsed)
                        parsed
                    }
                finalPrefs
            }.onFailure { e ->
                Timber.e(e, "Failed to refresh preferences from server")
            }
        }

        private suspend fun fetchRemote(): Result<List<AppBskyActorDefsPreferencesPreferencesUnion>> {
            return runCatching {
                val resp =
                    atProtoClient.app.bsky.actor
                        .getPreferences(AppBskyActorGetPreferencesParameters())
                val output = resp.data
                if (resp.responseCode in 200..299 && output != null) {
                    output.preferences
                } else {
                    throw IllegalStateException("getPreferences failed: ${resp.responseCode} ${resp.errorBody}")
                }
            }
        }

        /**
         * `app.bsky.actor.defs#threadViewPref` has no tree-view field in the lexicon (the official
         * app writes an unlexiconed `lab_treeViewEnabled`), so the mapper always decodes it as
         * false. Tree view is therefore stored locally, keyed by account DID, and overlaid on
         * every decode so refreshes, restarts and unrelated writes cannot reset it.
         */
        private fun withLocalThreadView(
            did: String,
            parsed: BskyPreferences,
        ): BskyPreferences {
            val key = treeViewKey(did)
            if (!prefs.contains(key)) return parsed
            return parsed.copy(
                threadViewPrefs = parsed.threadViewPrefs.copy(treeViewEnabled = prefs.getBoolean(key, false)),
            )
        }

        private fun treeViewKey(did: String) = "thread_tree_view_$did"

        private suspend fun publish(
            did: String,
            raw: List<AppBskyActorDefsPreferencesPreferencesUnion>,
            decoded: BskyPreferences,
        ) {
            if (currentAuthenticatedDid() != did) {
                return
            }
            val parsed = withLocalThreadView(did, decoded)
            _preferences.value = parsed
            _preferencesSnapshot.value = AccountPreferencesSnapshot(accountDid = did, preferences = parsed)
            try {
                val rawJson = json.encodeToString(raw)
                dao.put(PreferencesCacheEntity(ownerDid = did, rawJson = rawJson, fetchedAtMs = System.currentTimeMillis()))
                // Persist subscribed labelers keyset for header injection (Task 4 seam)
                prefs.edit {
                    putStringSet("labelers_$did", parsed.moderationPrefs.labelers.toSet())
                }
            } catch (e: Exception) {
                Timber.w(e, "Failed to cache preferences entity for $did")
            }
        }

        private suspend fun mutate(
            expectedDid: String? = null,
            transform: (BskyPreferences) -> BskyPreferences,
        ): Result<Unit> =
            writeMutex.withLock {
                val currentDid =
                    (authRepository.authState.value as? AuthState.Authenticated)?.did
                        ?: return Result.failure(IllegalStateException("User is not authenticated"))
                if (expectedDid != null && currentDid != expectedDid) {
                    return Result.failure(PreferencesAccountChangedException())
                }

                runCatching {
                    val freshRaw = fetchRemote().getOrThrow()
                    ensureActiveAccountMatches(expectedDid)
                    val freshDomain = PreferencesMapper.fromUnion(freshRaw)
                    val updated =
                        try {
                            transform(freshDomain)
                        } catch (conflict: MutedWordConflictException) {
                            publish(currentDid, freshRaw, freshDomain)
                            throw conflict
                        }
                    val updatedRaw = PreferencesMapper.toUnion(updated)

                    val input =
                        AppBskyActorPutPreferencesInput(
                            preferences = updatedRaw,
                        )
                    val resp =
                        atProtoClient.app.bsky.actor
                            .putPreferences(input)
                    check(resp.responseCode in 200..299) { "putPreferences failed: ${resp.responseCode} ${resp.errorBody}" }
                    ensureActiveAccountMatches(expectedDid)
                    publish(currentDid, updatedRaw, updated)
                }.onFailure { e ->
                    Timber.e(e, "Preferences mutation failed")
                }
            }

        private fun ensureActiveAccountMatches(expectedDid: String?) {
            if (expectedDid == null) return
            val activeDid = (authRepository.authState.value as? AuthState.Authenticated)?.did
            if (activeDid != expectedDid) {
                throw PreferencesAccountChangedException()
            }
        }

        private suspend fun checkAndMigrateLegacyPrefs(
            did: String,
            raw: List<AppBskyActorDefsPreferencesPreferencesUnion>,
            current: BskyPreferences,
        ): BskyPreferences? {
            val migrationKey = "prefs_migrated_$did"
            if (prefs.getBoolean(migrationKey, false)) return null

            val hasServerContentPrefs =
                raw.any {
                    it is AppBskyActorDefsPreferencesPreferencesUnion.ContentLabelPref ||
                        it is AppBskyActorDefsPreferencesPreferencesUnion.FeedViewPref
                }

            if (hasServerContentPrefs) {
                prefs.edit { putBoolean(migrationKey, true) }
                return null
            }

            // Migrate local settings into server
            return try {
                val migrated =
                    current.copy(
                        moderationPrefs =
                            current.moderationPrefs.copy(
                                adultContentEnabled = settingsRepository.adultContentEnabled,
                                labels =
                                    current.moderationPrefs.labels +
                                        mapOf(
                                            "nsfw" to toDomainLabelPref(settingsRepository.getContentLabelPref("nsfw")),
                                            "nudity" to toDomainLabelPref(settingsRepository.getContentLabelPref("nudity")),
                                            "suggestive" to toDomainLabelPref(settingsRepository.getContentLabelPref("suggestive")),
                                            "gore" to toDomainLabelPref(settingsRepository.getContentLabelPref("gore")),
                                            "hate" to toDomainLabelPref(settingsRepository.getContentLabelPref("hate")),
                                            "spam" to toDomainLabelPref(settingsRepository.getContentLabelPref("spam")),
                                            "impersonation" to toDomainLabelPref(settingsRepository.getContentLabelPref("impersonation")),
                                        ),
                            ),
                        feedViewPrefs =
                            current.feedViewPrefs.copy(
                                hideReplies = settingsRepository.feedHideReplies,
                                hideReposts = settingsRepository.feedHideReposts,
                                hideQuotePosts = settingsRepository.feedHideQuotePosts,
                            ),
                        threadViewPrefs =
                            current.threadViewPrefs.copy(
                                sort =
                                    when (settingsRepository.threadSort) {
                                        ThreadSort.OLDEST -> "oldest"
                                        ThreadSort.NEWEST -> "newest"
                                        ThreadSort.MOST_LIKED -> "most-likes"
                                    },
                            ),
                    )

                val updatedRaw = PreferencesMapper.toUnion(migrated)
                val resp =
                    atProtoClient.app.bsky.actor.putPreferences(
                        AppBskyActorPutPreferencesInput(preferences = updatedRaw),
                    )
                if (resp.responseCode in 200..299 && currentAuthenticatedDid() == did) {
                    publish(did, updatedRaw, migrated)
                    prefs.edit { putBoolean(migrationKey, true) }
                    migrated
                } else {
                    null
                }
            } catch (e: Exception) {
                Timber.w(e, "Legacy preferences migration failed for $did")
                null
            }
        }

        private fun toDomainLabelPref(pref: ContentLabelPref): LabelPreference =
            when (pref) {
                ContentLabelPref.SHOW -> LabelPreference.IGNORE
                ContentLabelPref.WARN -> LabelPreference.WARN
                ContentLabelPref.HIDE -> LabelPreference.HIDE
            }

        suspend fun setAdultContentEnabled(enabled: Boolean): Result<Unit> =
            mutate { current ->
                current.copy(
                    moderationPrefs = current.moderationPrefs.copy(adultContentEnabled = enabled),
                )
            }

        suspend fun setContentLabelPref(
            label: String,
            pref: LabelPreference,
            labelerDid: String?,
        ): Result<Unit> =
            mutate { current ->
                if (labelerDid == null) {
                    val updatedLabels = current.moderationPrefs.labels.toMutableMap()
                    updatedLabels[label] = pref
                    current.copy(moderationPrefs = current.moderationPrefs.copy(labels = updatedLabels))
                } else {
                    val updatedLabelersPrefs =
                        current.moderationPrefs.labelersPrefs
                            .mapValues { it.value.toMutableMap() }
                            .toMutableMap()
                    val labelerMap = updatedLabelersPrefs.getOrPut(labelerDid) { mutableMapOf() }
                    labelerMap[label] = pref
                    current.copy(moderationPrefs = current.moderationPrefs.copy(labelersPrefs = updatedLabelersPrefs))
                }
            }

        suspend fun setFeedViewPrefs(transform: (FeedViewPrefs) -> FeedViewPrefs): Result<Unit> =
            mutate { current ->
                current.copy(feedViewPrefs = transform(current.feedViewPrefs))
            }

        suspend fun setThreadViewPrefs(
            sort: String? = null,
            treeViewEnabled: Boolean? = null,
        ): Result<Unit> {
            if (treeViewEnabled != null) {
                val did =
                    (authRepository.authState.value as? AuthState.Authenticated)?.did
                        ?: return Result.failure(IllegalStateException("User is not authenticated"))
                prefs.edit { putBoolean(treeViewKey(did), treeViewEnabled) }
                val updated = withLocalThreadView(did, _preferences.value)
                _preferences.value = updated
                val currentSnapshot = _preferencesSnapshot.value
                if (currentSnapshot != null && currentSnapshot.accountDid == did) {
                    _preferencesSnapshot.value = currentSnapshot.copy(preferences = updated)
                }
            }
            // Tree view is local-only; only a sort change needs a server write.
            return if (sort == null) {
                Result.success(Unit)
            } else {
                mutate { current ->
                    current.copy(threadViewPrefs = current.threadViewPrefs.copy(sort = sort))
                }
            }
        }

        internal suspend fun loadFeedLibrary(): Result<SavedFeedLibrary> =
            runCatching {
                val did = checkNotNull(authRepository.currentAuthenticatedDidOrNull())
                atProtoClient.forFeedLibrary(did) {
                    val raw = fetchRemote().getOrThrow()
                    requireFeedOwner(did)
                    SavedFeedLibrary.read(did, raw)
                }
            }

        internal suspend fun overwriteSavedFeeds(
            library: SavedFeedLibrary,
            feeds: List<SavedFeed>,
        ): Result<Unit> =
            writeMutex.withLock {
                runCatching {
                    val did = library.did
                    requireFeedOwner(did)
                    atProtoClient.forFeedLibrary(did) {
                        val fresh = fetchRemote().getOrThrow()
                        val updated = library.replacing(fresh, feeds)
                        requireFeedOwner(did)
                        val response =
                            atProtoClient.app.bsky.actor
                                .putPreferences(AppBskyActorPutPreferencesInput(updated))
                        check(response.responseCode in 200..299)
                        requireFeedOwner(did)
                        publish(did, updated, PreferencesMapper.fromUnion(updated))
                    }
                }
            }

        private fun requireFeedOwner(did: String) {
            if (authRepository.currentAuthenticatedDidOrNull() != did || atProtoClient.getDid() != did) throw FeedLibraryChanged()
        }

        suspend fun addSavedFeeds(feeds: List<SavedFeed>): Result<Unit> =
            mutate { current ->
                val assigned = feeds.map { if (it.id.isBlank()) it.copy(id = Tid.next()) else it }
                current.copy(savedFeeds = current.savedFeeds + assigned)
            }

        suspend fun updateSavedFeeds(feeds: List<SavedFeed>): Result<Unit> =
            mutate { current ->
                val updateMap = feeds.associateBy { it.id }
                val updated = current.savedFeeds.map { updateMap[it.id] ?: it }
                current.copy(savedFeeds = updated)
            }

        suspend fun removeSavedFeeds(ids: List<String>): Result<Unit> =
            mutate { current ->
                val idSet = ids.toSet()
                current.copy(savedFeeds = current.savedFeeds.filterNot { it.id in idSet })
            }

        suspend fun upsertMutedWords(words: List<MutedWord>): Result<Unit> =
            mutate { current ->
                val migratedExisting =
                    current.moderationPrefs.mutedWords.map {
                        if (it.id.isNullOrBlank()) it.copy(id = Tid.next()) else it
                    }
                val assigned = words.map { if (it.id.isNullOrBlank()) it.copy(id = Tid.next()) else it }
                val map =
                    migratedExisting
                        .associateBy { it.id }
                        .toMutableMap()
                for (w in assigned) {
                    map[w.id] = w
                }
                current.copy(moderationPrefs = current.moderationPrefs.copy(mutedWords = map.values.toList()))
            }

        suspend fun updateMutedWord(
            word: MutedWord,
            original: MutedWord? = null,
        ): Result<Unit> =
            mutate { current ->
                val existing = current.moderationPrefs.mutedWords
                val targetId = original?.id?.takeIf { it.isNotBlank() } ?: word.id?.takeIf { it.isNotBlank() }
                val targetIndex =
                    if (targetId != null) {
                        existing.indexOfFirst { it.id == targetId }
                    } else {
                        resolveLegacyMutedWordIndex(
                            existing = existing,
                            target = original ?: word,
                            allowLegacyFallbacks = original == null,
                        )
                    }
                if (targetIndex < 0) {
                    throw MutedWordConflictException()
                }
                val resolvedId = existing[targetIndex].id?.takeIf { it.isNotBlank() } ?: targetId ?: Tid.next()
                val updated =
                    existing.mapIndexed { index, item ->
                        when {
                            index == targetIndex -> word.copy(id = resolvedId)
                            item.id.isNullOrBlank() -> item.copy(id = Tid.next())
                            else -> item
                        }
                    }
                current.copy(moderationPrefs = current.moderationPrefs.copy(mutedWords = updated))
            }

        suspend fun removeMutedWords(words: List<MutedWord>): Result<Unit> {
            if (words.isEmpty()) return Result.success(Unit)
            return mutate { current ->
                val existing = current.moderationPrefs.mutedWords
                val indicesToRemove = mutableSetOf<Int>()
                for (target in words) {
                    val targetId = target.id?.takeIf { it.isNotBlank() }
                    if (targetId != null) {
                        val matched =
                            existing.indices.filter { index ->
                                index !in indicesToRemove && existing[index].id == targetId
                            }
                        if (matched.isEmpty()) {
                            throw MutedWordConflictException()
                        }
                        indicesToRemove.addAll(matched)
                    } else {
                        val matchIndex =
                            resolveLegacyMutedWordIndex(
                                existing = existing,
                                target = target,
                                excludedIndices = indicesToRemove,
                                allowLegacyFallbacks = false,
                            )
                        if (matchIndex < 0) {
                            throw MutedWordConflictException()
                        }
                        indicesToRemove.add(matchIndex)
                    }
                }
                val remaining =
                    existing.mapIndexedNotNull { index, item ->
                        when {
                            index in indicesToRemove -> null
                            item.id.isNullOrBlank() -> item.copy(id = Tid.next())
                            else -> item
                        }
                    }
                current.copy(moderationPrefs = current.moderationPrefs.copy(mutedWords = remaining))
            }
        }

        private fun resolveLegacyMutedWordIndex(
            existing: List<MutedWord>,
            target: MutedWord,
            excludedIndices: Set<Int> = emptySet(),
            allowLegacyFallbacks: Boolean = false,
        ): Int {
            val isLegacy = { index: Int -> index !in excludedIndices && existing[index].id.isNullOrBlank() }
            val legacyMatch =
                existing.indices.firstOrNull { index ->
                    isLegacy(index) && existing[index].matchesLegacyFields(target, includeExpiry = true)
                } ?: if (allowLegacyFallbacks) {
                    existing.indices.firstOrNull { index ->
                        isLegacy(index) && existing[index].matchesLegacyFields(target, includeExpiry = false)
                    } ?: existing.indices.firstOrNull { index ->
                        isLegacy(index) && existing[index].value == target.value
                    }
                } else {
                    null
                }
            if (legacyMatch != null) return legacyMatch

            val migratedExactMatches =
                existing.indices.filter { index ->
                    index !in excludedIndices &&
                        !existing[index].id.isNullOrBlank() &&
                        existing[index].matchesLegacyFields(target, includeExpiry = true)
                }
            return migratedExactMatches.singleOrNull() ?: -1
        }

        private fun MutedWord.matchesLegacyFields(
            other: MutedWord,
            includeExpiry: Boolean,
        ): Boolean {
            val matchesCore = value == other.value && targets == other.targets && actorTarget == other.actorTarget
            return matchesCore && (!includeExpiry || expiresAt == other.expiresAt)
        }

        suspend fun hidePost(uri: String): Result<Unit> =
            mutate { current ->
                current.copy(moderationPrefs = current.moderationPrefs.copy(hiddenPosts = current.moderationPrefs.hiddenPosts + uri))
            }

        suspend fun addLabeler(did: String): Result<Unit> =
            mutate { current ->
                if (current.moderationPrefs.labelers.size >= 20 && !current.moderationPrefs.labelers.contains(did)) {
                    throw IllegalStateException("Maximum 20 labelers allowed")
                }
                if (current.moderationPrefs.labelers.contains(did)) {
                    current
                } else {
                    current.copy(moderationPrefs = current.moderationPrefs.copy(labelers = current.moderationPrefs.labelers + did))
                }
            }

        suspend fun removeLabeler(did: String): Result<Unit> =
            mutate { current ->
                current.copy(moderationPrefs = current.moderationPrefs.copy(labelers = current.moderationPrefs.labelers - did))
            }

        /**
         * Atomically applies a hashtag-only mute or unmute mutation against current server
         * preferences, preserving unrelated targets, actor scope, expiry, identity, expired rules,
         * and same-value legacy (`id == null`) rules.
         */
        suspend fun setHashtagMuted(
            rawTag: String,
            muted: Boolean,
            now: Instant = Instant.now(),
        ): Result<Unit> {
            if (HashtagMuteRules.normalizeTagForMute(rawTag).isBlank()) {
                return Result.success(Unit)
            }
            return mutate { current ->
                val updatedWords =
                    HashtagMuteRules.applyTagMuteMutation(
                        mutedWords = current.moderationPrefs.mutedWords,
                        rawTag = rawTag,
                        muted = muted,
                        now = now,
                        nextId = Tid::next,
                    )
                current.copy(moderationPrefs = current.moderationPrefs.copy(mutedWords = updatedWords))
            }
        }

        suspend fun setVerificationHideBadges(hide: Boolean): Result<Unit> =
            mutate { current ->
                current.copy(verificationHideBadges = hide)
            }

        suspend fun setInterests(
            tags: List<String>,
            expectedDid: String? = null,
        ): Result<Unit> =
            mutate(expectedDid = expectedDid) { current ->
                current.copy(interests = tags)
            }

        suspend fun setBirthDate(date: LocalDate): Result<Unit> =
            mutate { current ->
                current.copy(birthDate = date.atStartOfDay(ZoneOffset.UTC).toInstant())
            }

        suspend fun setPostInteractionSettings(
            threadgateAllowRules: List<AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion>?,
            postgateEmbeddingRules: List<AppBskyActorDefsPostInteractionSettingsPrefPostgateEmbeddingRulesUnion>?,
        ): Result<Unit> =
            mutate { current ->
                val newPref =
                    AppBskyActorDefsPostInteractionSettingsPref(
                        threadgateAllowRules = threadgateAllowRules,
                        postgateEmbeddingRules = postgateEmbeddingRules,
                    )
                current.copy(postInteractionSettings = newPref)
            }
    }

class MutedWordConflictException(
    message: String = "Muted word was modified or removed on another device",
) : IllegalStateException(message)
