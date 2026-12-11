package blue.catbird.data.repository

import android.content.Context
import androidx.core.content.edit
import blue.catbird.data.auth.AccountManager
import blue.catbird.di.ApplicationScope
import blue.catbird.domain.model.NotificationReason
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyNotificationDefsFilterablePreference
import blue.catbird.petrel.generated.AppBskyNotificationDefsPreference
import blue.catbird.petrel.generated.AppBskyNotificationDefsPreferences
import blue.catbird.petrel.generated.AppBskyNotificationGetPreferencesParameters
import blue.catbird.petrel.generated.AppBskyNotificationPutPreferencesInput
import blue.catbird.petrel.generated.AppBskyNotificationPutPreferencesV2Input
import blue.catbird.petrel.generated.getPreferences
import blue.catbird.petrel.generated.putPreferences
import blue.catbird.petrel.generated.putPreferencesV2
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

enum class PrefCategory(
    val hasInclude: Boolean,
) {
    LIKE(true),
    FOLLOW(true),
    REPLY(true),
    MENTION(true),
    QUOTE(true),
    REPOST(true),
    LIKE_VIA_REPOST(true),
    REPOST_VIA_REPOST(true),
    SUBSCRIBED_POST(false),
    STARTER_PACK_JOINED(false),
    VERIFIED(false),
    UNVERIFIED(false),
}

internal fun NotificationReason.preferenceCategory(): PrefCategory? =
    when (this) {
        NotificationReason.LIKE -> PrefCategory.LIKE
        NotificationReason.REPOST -> PrefCategory.REPOST
        NotificationReason.FOLLOW -> PrefCategory.FOLLOW
        NotificationReason.MENTION -> PrefCategory.MENTION
        NotificationReason.REPLY -> PrefCategory.REPLY
        NotificationReason.QUOTE -> PrefCategory.QUOTE
        NotificationReason.LIKE_VIA_REPOST -> PrefCategory.LIKE_VIA_REPOST
        NotificationReason.REPOST_VIA_REPOST -> PrefCategory.REPOST_VIA_REPOST
        NotificationReason.SUBSCRIBED_POST -> PrefCategory.SUBSCRIBED_POST
        NotificationReason.STARTERPACK_JOINED -> PrefCategory.STARTER_PACK_JOINED
        NotificationReason.VERIFIED -> PrefCategory.VERIFIED
        NotificationReason.UNVERIFIED -> PrefCategory.UNVERIFIED
        NotificationReason.UNKNOWN -> null
    }

@Serializable
data class NotificationPref(
    val push: Boolean,
    val list: Boolean,
    val include: PrefInclude? = null,
)

@Serializable
enum class PrefInclude(
    val wire: String,
) {
    ALL("all"),
    FOLLOWS("follows"),
    ;

    companion object {
        fun fromWire(value: String?): PrefInclude = entries.firstOrNull { it.wire == value } ?: ALL
    }
}

interface NotificationPrefsRepository {
    val preferences: StateFlow<Map<PrefCategory, NotificationPref>?>
    val isPriorityEnabled: StateFlow<Boolean>

    suspend fun refresh(): Result<Unit>

    suspend fun update(
        category: PrefCategory,
        pref: NotificationPref,
    ): Result<Unit>

    suspend fun setPriorityEnabled(enabled: Boolean): Result<Unit>

    suspend fun isPushEnabled(reason: NotificationReason): Boolean
}

@Singleton
class NotificationPrefsRepositoryImpl
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val atProtoClient: ATProtoClient,
        private val accountManager: AccountManager,
        @ApplicationScope private val scope: CoroutineScope,
    ) : NotificationPrefsRepository {
        private val json = Json { ignoreUnknownKeys = true }
        private val _preferences = MutableStateFlow<Map<PrefCategory, NotificationPref>?>(null)
        override val preferences: StateFlow<Map<PrefCategory, NotificationPref>?> = _preferences.asStateFlow()

        private val _isPriorityEnabled = MutableStateFlow(false)
        override val isPriorityEnabled: StateFlow<Boolean> = _isPriorityEnabled.asStateFlow()

        init {
            scope.launch {
                accountManager.currentDid.collectLatest { did ->
                    if (did != null) {
                        _preferences.value = loadFromDiskCache(did)
                        _isPriorityEnabled.value = prefsForDid(did).getBoolean("priority_enabled", false)
                        refresh()
                    } else {
                        _preferences.value = null
                        _isPriorityEnabled.value = false
                    }
                }
            }
        }

        override suspend fun setPriorityEnabled(enabled: Boolean): Result<Unit> {
            _isPriorityEnabled.value = enabled
            accountManager.currentDid.value?.let { did ->
                prefsForDid(did).edit { putBoolean("priority_enabled", enabled) }
            }

            return runCatching {
                val input = AppBskyNotificationPutPreferencesInput(priority = enabled)
                val response =
                    atProtoClient.app.bsky.notification
                        .putPreferences(input)
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("Failed to put priority notification preferences (HTTP ${response.responseCode})")
                }
            }.onFailure { Timber.e(it, "Failed to persist priority preference to server") }
        }

        override suspend fun refresh(): Result<Unit> =
            runCatching {
                val did = accountManager.currentDid.value ?: return@runCatching
                val response =
                    atProtoClient.app.bsky.notification
                        .getPreferences(AppBskyNotificationGetPreferencesParameters())
                val data =
                    response.data
                        ?: throw IllegalStateException("Failed to get notification preferences (HTTP ${response.responseCode})")

                val map = mapFromDefs(data.preferences)
                if (accountManager.currentDid.value == did) {
                    _preferences.value = map
                    saveToDiskCache(did, map)
                }
                Unit
            }.onFailure { Timber.w(it, "Failed to refresh notification preferences") }

        override suspend fun update(
            category: PrefCategory,
            pref: NotificationPref,
        ): Result<Unit> {
            val previous = _preferences.value
            val optimistic = (previous ?: emptyMap()) + (category to pref)
            _preferences.value = optimistic

            val did = accountManager.currentDid.value
            if (did != null) {
                saveToDiskCache(did, optimistic)
            }

            return runCatching {
                val input =
                    when (category) {
                        PrefCategory.LIKE ->
                            AppBskyNotificationPutPreferencesV2Input(
                                like = pref.toFilterableDef(),
                            )
                        PrefCategory.FOLLOW ->
                            AppBskyNotificationPutPreferencesV2Input(
                                follow = pref.toFilterableDef(),
                            )
                        PrefCategory.REPLY ->
                            AppBskyNotificationPutPreferencesV2Input(
                                reply = pref.toFilterableDef(),
                            )
                        PrefCategory.MENTION ->
                            AppBskyNotificationPutPreferencesV2Input(
                                mention = pref.toFilterableDef(),
                            )
                        PrefCategory.QUOTE ->
                            AppBskyNotificationPutPreferencesV2Input(
                                quote = pref.toFilterableDef(),
                            )
                        PrefCategory.REPOST ->
                            AppBskyNotificationPutPreferencesV2Input(
                                repost = pref.toFilterableDef(),
                            )
                        PrefCategory.LIKE_VIA_REPOST ->
                            AppBskyNotificationPutPreferencesV2Input(
                                likeViaRepost = pref.toFilterableDef(),
                            )
                        PrefCategory.REPOST_VIA_REPOST ->
                            AppBskyNotificationPutPreferencesV2Input(
                                repostViaRepost = pref.toFilterableDef(),
                            )
                        PrefCategory.SUBSCRIBED_POST ->
                            AppBskyNotificationPutPreferencesV2Input(
                                subscribedPost = pref.toSimpleDef(),
                            )
                        PrefCategory.STARTER_PACK_JOINED ->
                            AppBskyNotificationPutPreferencesV2Input(starterpackJoined = pref.toSimpleDef())
                        PrefCategory.VERIFIED ->
                            AppBskyNotificationPutPreferencesV2Input(verified = pref.toSimpleDef())
                        PrefCategory.UNVERIFIED ->
                            AppBskyNotificationPutPreferencesV2Input(unverified = pref.toSimpleDef())
                    }

                val response =
                    atProtoClient.app.bsky.notification
                        .putPreferencesV2(input)
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("Failed to update notification preferences (HTTP ${response.responseCode})")
                }
                response.data?.preferences?.takeIf { accountManager.currentDid.value == did }?.let {
                    val updatedMap = mapFromDefs(it)
                    _preferences.value = updatedMap
                    if (did != null) {
                        saveToDiskCache(did, updatedMap)
                    }
                }
                Unit
            }.onFailure { err ->
                Timber.e(err, "Failed to put notification preferences, rolling back")
                if (accountManager.currentDid.value != did) return@onFailure
                _preferences.value = previous
                if (did != null && previous != null) {
                    saveToDiskCache(did, previous)
                }
                refresh()
            }
        }

        override suspend fun isPushEnabled(reason: NotificationReason): Boolean {
            val category = reason.preferenceCategory() ?: return true
            val current = _preferences.value
            if (current != null) {
                return current[category]?.push ?: true
            }

            val did = accountManager.currentDid.value
            if (did != null) {
                val diskMap = loadFromDiskCache(did)
                if (diskMap != null) {
                    return diskMap[category]?.push ?: true
                }
            }

            return true
        }

        private fun mapFromDefs(defs: AppBskyNotificationDefsPreferences): Map<PrefCategory, NotificationPref> {
            return mapOf(
                PrefCategory.LIKE to defs.like.toDomain(),
                PrefCategory.FOLLOW to defs.follow.toDomain(),
                PrefCategory.REPLY to defs.reply.toDomain(),
                PrefCategory.MENTION to defs.mention.toDomain(),
                PrefCategory.QUOTE to defs.quote.toDomain(),
                PrefCategory.REPOST to defs.repost.toDomain(),
                PrefCategory.LIKE_VIA_REPOST to defs.likeViaRepost.toDomain(),
                PrefCategory.REPOST_VIA_REPOST to defs.repostViaRepost.toDomain(),
                PrefCategory.SUBSCRIBED_POST to defs.subscribedPost.toDomain(),
                PrefCategory.STARTER_PACK_JOINED to defs.starterpackJoined.toDomain(),
                PrefCategory.VERIFIED to defs.verified.toDomain(),
                PrefCategory.UNVERIFIED to defs.unverified.toDomain(),
            )
        }

        private fun AppBskyNotificationDefsFilterablePreference.toDomain() =
            NotificationPref(
                push = push,
                list = list,
                include = PrefInclude.fromWire(include),
            )

        private fun AppBskyNotificationDefsPreference.toDomain() =
            NotificationPref(
                push = push,
                list = list,
                include = null,
            )

        private fun NotificationPref.toFilterableDef() =
            AppBskyNotificationDefsFilterablePreference(
                include = (include ?: PrefInclude.ALL).wire,
                list = list,
                push = push,
            )

        private fun NotificationPref.toSimpleDef() =
            AppBskyNotificationDefsPreference(
                list = list,
                push = push,
            )

        private fun prefsForDid(did: String) = context.getSharedPreferences("notification_prefs_$did", Context.MODE_PRIVATE)

        private fun saveToDiskCache(
            did: String,
            map: Map<PrefCategory, NotificationPref>,
        ) {
            try {
                val strMap = map.mapKeys { it.key.name }
                val raw = json.encodeToString(strMap)
                prefsForDid(did).edit { putString("prefs_json", raw) }
            } catch (e: Exception) {
                Timber.w(e, "Failed to save notification prefs to disk")
            }
        }

        private fun loadFromDiskCache(did: String): Map<PrefCategory, NotificationPref>? {
            val raw = prefsForDid(did).getString("prefs_json", null) ?: return null
            return try {
                val strMap = json.decodeFromString<Map<String, NotificationPref>>(raw)
                buildMap {
                    // Before these channels were editable separately, all three shared this cache key.
                    strMap["EVERYTHING_ELSE"]?.let { legacy ->
                        put(PrefCategory.STARTER_PACK_JOINED, legacy)
                        put(PrefCategory.VERIFIED, legacy)
                        put(PrefCategory.UNVERIFIED, legacy)
                    }
                    for (category in PrefCategory.entries) {
                        strMap[category.name]?.let { put(category, it) }
                    }
                }
            } catch (e: Exception) {
                Timber.w(e, "Failed to parse notification prefs from disk")
                null
            }
        }
    }
