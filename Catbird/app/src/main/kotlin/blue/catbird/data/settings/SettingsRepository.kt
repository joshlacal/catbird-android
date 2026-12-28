package blue.catbird.data.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import blue.catbird.domain.model.postLanguageTags
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Theme mode for the app.
 */
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
    ;

    companion object {
        fun fromOrdinal(ordinal: Int): ThemeMode = entries.getOrElse(ordinal) { SYSTEM }
    }
}

/**
 * App lock timeout duration before requiring re-authentication.
 */
enum class AppLockTimeout(
    val label: String,
    val durationMs: Long,
) {
    IMMEDIATELY("Immediately", 0L),
    ONE_MINUTE("1 minute", 60_000L),
    FIVE_MINUTES("5 minutes", 300_000L),
    FIFTEEN_MINUTES("15 minutes", 900_000L),
    ONE_HOUR("1 hour", 3_600_000L),
    ;

    companion object {
        fun fromOrdinal(ordinal: Int): AppLockTimeout = entries.getOrElse(ordinal) { IMMEDIATELY }
    }
}

/**
 * Scope of biometric app locking.
 */
enum class LockScope(
    val label: String,
) {
    ENTIRE_APP("Entire app"),
    PRIVATE_CHATS_ONLY("Private chats only"),
    ;

    companion object {
        fun fromOrdinal(ordinal: Int): LockScope = entries.getOrElse(ordinal) { ENTIRE_APP }
    }
}

/**
 * Text size scale for the app.
 */
enum class TextSize(
    val label: String,
    val scale: Float,
) {
    SMALL("Small", 0.85f),
    DEFAULT("Default", 1.0f),
    LARGE("Large", 1.15f),
    EXTRA_LARGE("Extra Large", 1.3f),
    ;

    companion object {
        fun fromOrdinal(ordinal: Int): TextSize = entries.getOrElse(ordinal) { DEFAULT }
    }
}

/**
 * Thread sort order preference.
 */
enum class ThreadSort(
    val label: String,
) {
    OLDEST("Oldest first"),
    NEWEST("Newest first"),
    MOST_LIKED("Most liked first"),
    ;

    companion object {
        fun fromOrdinal(ordinal: Int): ThreadSort = entries.getOrElse(ordinal) { OLDEST }
    }
}

/**
 * Content label visibility preference.
 */
enum class ContentLabelPref(
    val label: String,
) {
    SHOW("Show"),
    WARN("Warn"),
    HIDE("Hide"),
    ;

    companion object {
        fun fromOrdinal(ordinal: Int): ContentLabelPref = entries.getOrElse(ordinal) { WARN }
    }
}

/**
 * External embed player display consent preference.
 */
enum class ExternalEmbedPref {
    SHOW,
    HIDE,
    UNSET,
}

enum class DarkThemeStyle {
    DIM,
    DARK,
    ;

    companion object {
        fun fromOrdinal(ordinal: Int): DarkThemeStyle = entries.getOrElse(ordinal) { DIM }
    }
}

enum class AppFontFamily {
    SYSTEM,
    THEME,
    ;

    companion object {
        fun fromOrdinal(ordinal: Int): AppFontFamily = entries.getOrElse(ordinal) { SYSTEM }
    }
}

sealed class AccentChoice {
    data object Dynamic : AccentChoice()

    data class Brand(
        val tokenKey: String,
    ) : AccentChoice()

    companion object {
        fun fromString(str: String?): AccentChoice = if (str == "dynamic") Dynamic else Brand(str ?: "catbird")

        fun toString(choice: AccentChoice): String =
            when (choice) {
                is Dynamic -> "dynamic"
                is Brand -> choice.tokenKey
            }
    }
}

@Immutable
data class UiPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val darkThemeStyle: DarkThemeStyle = DarkThemeStyle.DIM,
    val accentColor: AccentChoice = AccentChoice.Brand("catbird"),
    val fontFamily: AppFontFamily = AppFontFamily.SYSTEM,
    val textSize: TextSize = TextSize.DEFAULT,
    val largeAltBadgeEnabled: Boolean = false,
    val hapticsDisabled: Boolean = false,
    val interfaceSoundsEnabled: Boolean = true,
    val reduceMotion: Boolean = false,
    val increaseContrast: Boolean = false,
)

@Serializable
data class PendingStarterPackContext(
    val uri: String? = null,
    val shortCode: String? = null,
    val name: String? = null,
    val creatorHandle: String? = null,
)

data class MLSPushTokenTerminalFailureNotice(
    val responseCode: Int?,
    val reason: String,
    val attempts: Int,
    val occurredAtMs: Long,
)

/**
 * Repository for persisting user settings via SharedPreferences.
 *
 * Provides reactive [Flow] accessors for each preference so UI can
 * observe changes in real-time.
 */
class SettingsRepository(
    context: Context,
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // -- Appearance -----------------------------------------------------------

    var themeMode: ThemeMode
        get() = ThemeMode.fromOrdinal(prefs.getInt(KEY_THEME, ThemeMode.SYSTEM.ordinal))
        set(value) = prefs.edit { putInt(KEY_THEME, value.ordinal) }

    var textSize: TextSize
        get() = TextSize.fromOrdinal(prefs.getInt(KEY_TEXT_SIZE, TextSize.DEFAULT.ordinal))
        set(value) = prefs.edit { putInt(KEY_TEXT_SIZE, value.ordinal) }

    fun observeTheme(): Flow<ThemeMode> = observeKey(KEY_THEME) { themeMode }

    fun observeTextSize(): Flow<TextSize> = observeKey(KEY_TEXT_SIZE) { textSize }

    var darkThemeStyle: DarkThemeStyle
        get() = DarkThemeStyle.fromOrdinal(prefs.getInt(KEY_DARK_THEME_STYLE, DarkThemeStyle.DIM.ordinal))
        set(value) = prefs.edit { putInt(KEY_DARK_THEME_STYLE, value.ordinal) }

    fun observeDarkThemeStyle(): Flow<DarkThemeStyle> = observeKey(KEY_DARK_THEME_STYLE) { darkThemeStyle }

    var fontFamily: AppFontFamily
        get() = AppFontFamily.fromOrdinal(prefs.getInt(KEY_FONT_FAMILY, AppFontFamily.SYSTEM.ordinal))
        set(value) = prefs.edit { putInt(KEY_FONT_FAMILY, value.ordinal) }

    fun observeFontFamily(): Flow<AppFontFamily> = observeKey(KEY_FONT_FAMILY) { fontFamily }

    var accentColor: AccentChoice
        get() = AccentChoice.fromString(prefs.getString(KEY_ACCENT_COLOR, null))
        set(value) = prefs.edit { putString(KEY_ACCENT_COLOR, AccentChoice.toString(value)) }

    fun observeAccentColor(): Flow<AccentChoice> = observeKey(KEY_ACCENT_COLOR) { accentColor }

    // -- Accessibility ---------------------------------------------------------

    var reduceMotion: Boolean
        get() = prefs.getBoolean(KEY_REDUCE_MOTION, false)
        set(value) = prefs.edit { putBoolean(KEY_REDUCE_MOTION, value) }

    var increaseContrast: Boolean
        get() = prefs.getBoolean(KEY_INCREASE_CONTRAST, false)
        set(value) = prefs.edit { putBoolean(KEY_INCREASE_CONTRAST, value) }

    var requireAltText: Boolean
        get() = prefs.getBoolean(KEY_REQUIRE_ALT_TEXT, false)
        set(value) = prefs.edit { putBoolean(KEY_REQUIRE_ALT_TEXT, value) }

    fun observeRequireAltText(): Flow<Boolean> = observeKey(KEY_REQUIRE_ALT_TEXT) { requireAltText }

    var hapticsDisabled: Boolean
        get() = prefs.getBoolean(KEY_HAPTICS_DISABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_HAPTICS_DISABLED, value) }

    fun observeHapticsDisabled(): Flow<Boolean> = observeKey(KEY_HAPTICS_DISABLED) { hapticsDisabled }

    var interfaceSoundsEnabled: Boolean
        get() = prefs.getBoolean(KEY_INTERFACE_SOUNDS_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_INTERFACE_SOUNDS_ENABLED, value) }

    fun observeInterfaceSoundsEnabled(): Flow<Boolean> = observeKey(KEY_INTERFACE_SOUNDS_ENABLED) { interfaceSoundsEnabled }

    val uiPreferences: UiPreferences
        get() =
            UiPreferences(
                themeMode = themeMode,
                darkThemeStyle = darkThemeStyle,
                accentColor = accentColor,
                fontFamily = fontFamily,
                textSize = textSize,
                largeAltBadgeEnabled = largeAltBadgeEnabled,
                hapticsDisabled = hapticsDisabled,
                interfaceSoundsEnabled = interfaceSoundsEnabled,
                reduceMotion = reduceMotion,
                increaseContrast = increaseContrast,
            )

    // Use one listener and the same snapshot for startup and subsequent updates.
    fun observeUiPreferences(): Flow<UiPreferences> =
        observeKey(
            KEY_THEME,
            KEY_DARK_THEME_STYLE,
            KEY_ACCENT_COLOR,
            KEY_FONT_FAMILY,
            KEY_TEXT_SIZE,
            KEY_LARGE_ALT_BADGE,
            KEY_HAPTICS_DISABLED,
            KEY_INTERFACE_SOUNDS_ENABLED,
            KEY_REDUCE_MOTION,
            KEY_INCREASE_CONTRAST,
        ) { uiPreferences }

    // -- Content preferences --------------------------------------------------

    var adultContentEnabled: Boolean
        get() = prefs.getBoolean(KEY_ADULT_CONTENT, false)
        set(value) = prefs.edit { putBoolean(KEY_ADULT_CONTENT, value) }

    fun observeAdultContent(): Flow<Boolean> = observeKey(KEY_ADULT_CONTENT) { adultContentEnabled }

    var threadSort: ThreadSort
        get() = ThreadSort.fromOrdinal(prefs.getInt(KEY_THREAD_SORT, ThreadSort.OLDEST.ordinal))
        set(value) = prefs.edit { putInt(KEY_THREAD_SORT, value.ordinal) }

    fun getContentLabelPref(label: String): ContentLabelPref =
        ContentLabelPref.fromOrdinal(
            prefs.getInt("$KEY_CONTENT_LABEL_PREFIX$label", ContentLabelPref.WARN.ordinal),
        )

    fun setContentLabelPref(
        label: String,
        pref: ContentLabelPref,
    ) = prefs.edit { putInt("$KEY_CONTENT_LABEL_PREFIX$label", pref.ordinal) }

    fun observeContentLabelPref(label: String): Flow<ContentLabelPref> =
        observeKey("$KEY_CONTENT_LABEL_PREFIX$label") { getContentLabelPref(label) }

    // -- Notification preferences ---------------------------------------------

    var notifyLikes: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY_LIKES, true)
        set(value) = prefs.edit { putBoolean(KEY_NOTIFY_LIKES, value) }

    var notifyReposts: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY_REPOSTS, true)
        set(value) = prefs.edit { putBoolean(KEY_NOTIFY_REPOSTS, value) }

    var notifyFollows: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY_FOLLOWS, true)
        set(value) = prefs.edit { putBoolean(KEY_NOTIFY_FOLLOWS, value) }

    var notifyMentions: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY_MENTIONS, true)
        set(value) = prefs.edit { putBoolean(KEY_NOTIFY_MENTIONS, value) }

    var notifyReplies: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY_REPLIES, true)
        set(value) = prefs.edit { putBoolean(KEY_NOTIFY_REPLIES, value) }

    var notifyQuotes: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY_QUOTES, true)
        set(value) = prefs.edit { putBoolean(KEY_NOTIFY_QUOTES, value) }

    var notifyDirectMessages: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY_DMS, true)
        set(value) = prefs.edit { putBoolean(KEY_NOTIFY_DMS, value) }

    fun observeNotifyLikes(): Flow<Boolean> = observeKey(KEY_NOTIFY_LIKES) { notifyLikes }

    fun observeNotifyReposts(): Flow<Boolean> = observeKey(KEY_NOTIFY_REPOSTS) { notifyReposts }

    fun observeNotifyFollows(): Flow<Boolean> = observeKey(KEY_NOTIFY_FOLLOWS) { notifyFollows }

    fun observeNotifyMentions(): Flow<Boolean> = observeKey(KEY_NOTIFY_MENTIONS) { notifyMentions }

    fun observeNotifyReplies(): Flow<Boolean> = observeKey(KEY_NOTIFY_REPLIES) { notifyReplies }

    fun observeNotifyQuotes(): Flow<Boolean> = observeKey(KEY_NOTIFY_QUOTES) { notifyQuotes }

    fun observeNotifyDirectMessages(): Flow<Boolean> = observeKey(KEY_NOTIFY_DMS) { notifyDirectMessages }

    val mlsPushTokenTerminalFailureNotice: MLSPushTokenTerminalFailureNotice?
        get() {
            if (!prefs.getBoolean(KEY_MLS_PUSH_TOKEN_FAILURE_PRESENT, false)) return null
            return MLSPushTokenTerminalFailureNotice(
                responseCode =
                    prefs
                        .getInt(KEY_MLS_PUSH_TOKEN_FAILURE_RESPONSE_CODE, NO_RESPONSE_CODE)
                        .takeUnless { it == NO_RESPONSE_CODE },
                reason =
                    prefs
                        .getString(KEY_MLS_PUSH_TOKEN_FAILURE_REASON, null)
                        ?.takeIf { it.isNotBlank() }
                        ?: "Push token sync failed",
                attempts = prefs.getInt(KEY_MLS_PUSH_TOKEN_FAILURE_ATTEMPTS, 0),
                occurredAtMs = prefs.getLong(KEY_MLS_PUSH_TOKEN_FAILURE_OCCURRED_AT, 0L),
            )
        }

    fun recordMlsPushTokenTerminalFailure(
        responseCode: Int?,
        reason: String,
        attempts: Int,
        occurredAtMs: Long = System.currentTimeMillis(),
    ) {
        prefs.edit {
            putBoolean(KEY_MLS_PUSH_TOKEN_FAILURE_PRESENT, true)
            putInt(KEY_MLS_PUSH_TOKEN_FAILURE_RESPONSE_CODE, responseCode ?: NO_RESPONSE_CODE)
            putString(
                KEY_MLS_PUSH_TOKEN_FAILURE_REASON,
                reason.trim().ifBlank { "Push token sync failed" },
            )
            putInt(KEY_MLS_PUSH_TOKEN_FAILURE_ATTEMPTS, attempts.coerceAtLeast(1))
            putLong(KEY_MLS_PUSH_TOKEN_FAILURE_OCCURRED_AT, occurredAtMs)
        }
    }

    fun clearMlsPushTokenTerminalFailure() {
        prefs.edit {
            remove(KEY_MLS_PUSH_TOKEN_FAILURE_PRESENT)
            remove(KEY_MLS_PUSH_TOKEN_FAILURE_RESPONSE_CODE)
            remove(KEY_MLS_PUSH_TOKEN_FAILURE_REASON)
            remove(KEY_MLS_PUSH_TOKEN_FAILURE_ATTEMPTS)
            remove(KEY_MLS_PUSH_TOKEN_FAILURE_OCCURRED_AT)
        }
    }

    fun observeMlsPushTokenTerminalFailure(): Flow<MLSPushTokenTerminalFailureNotice?> =
        observeKey(KEY_MLS_PUSH_TOKEN_FAILURE_PRESENT) { mlsPushTokenTerminalFailureNotice }

    // -- Feed filtering -------------------------------------------------------

    var feedHideReplies: Boolean
        get() = prefs.getBoolean(KEY_FEED_HIDE_REPLIES, false)
        set(value) = prefs.edit { putBoolean(KEY_FEED_HIDE_REPLIES, value) }

    var feedHideReposts: Boolean
        get() = prefs.getBoolean(KEY_FEED_HIDE_REPOSTS, false)
        set(value) = prefs.edit { putBoolean(KEY_FEED_HIDE_REPOSTS, value) }

    var feedHideQuotePosts: Boolean
        get() = prefs.getBoolean(KEY_FEED_HIDE_QUOTE_POSTS, false)
        set(value) = prefs.edit { putBoolean(KEY_FEED_HIDE_QUOTE_POSTS, value) }

    fun observeFeedHideReplies(): Flow<Boolean> = observeKey(KEY_FEED_HIDE_REPLIES) { feedHideReplies }

    fun observeFeedHideReposts(): Flow<Boolean> = observeKey(KEY_FEED_HIDE_REPOSTS) { feedHideReposts }

    fun observeFeedHideQuotePosts(): Flow<Boolean> = observeKey(KEY_FEED_HIDE_QUOTE_POSTS) { feedHideQuotePosts }

    // -- Privacy & Security --------------------------------------------------

    var hideReadReceipts: Boolean
        get() = prefs.getBoolean(KEY_HIDE_READ_RECEIPTS, false)
        set(value) = prefs.edit { putBoolean(KEY_HIDE_READ_RECEIPTS, value) }

    var isAppLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_APP_LOCK_ENABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_APP_LOCK_ENABLED, value) }

    fun observeIsAppLockEnabled(): Flow<Boolean> = observeKey(KEY_APP_LOCK_ENABLED) { isAppLockEnabled }

    var appLockTimeout: AppLockTimeout
        get() = AppLockTimeout.fromOrdinal(prefs.getInt(KEY_APP_LOCK_TIMEOUT, AppLockTimeout.IMMEDIATELY.ordinal))
        set(value) = prefs.edit { putInt(KEY_APP_LOCK_TIMEOUT, value.ordinal) }

    fun observeAppLockTimeout(): Flow<AppLockTimeout> = observeKey(KEY_APP_LOCK_TIMEOUT) { appLockTimeout }

    var lockScope: LockScope
        get() = LockScope.fromOrdinal(prefs.getInt(KEY_LOCK_SCOPE, LockScope.ENTIRE_APP.ordinal))
        set(value) = prefs.edit { putInt(KEY_LOCK_SCOPE, value.ordinal) }

    fun observeLockScope(): Flow<LockScope> = observeKey(KEY_LOCK_SCOPE) { lockScope }

    var isMlsChatLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_MLS_CHAT_LOCK_ENABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_MLS_CHAT_LOCK_ENABLED, value) }

    fun observeIsMlsChatLockEnabled(): Flow<Boolean> = observeKey(KEY_MLS_CHAT_LOCK_ENABLED) { isMlsChatLockEnabled }

    var lockedConversationIds: Set<String>
        get() = prefs.getStringSet(KEY_LOCKED_CONVERSATIONS, emptySet()) ?: emptySet()
        set(value) = prefs.edit { putStringSet(KEY_LOCKED_CONVERSATIONS, value) }

    fun observeLockedConversationIds(): Flow<Set<String>> = observeKey(KEY_LOCKED_CONVERSATIONS) { lockedConversationIds }

    // -- Media & External embeds -----------------------------------------------

    var autoplayDisabled: Boolean
        get() = prefs.getBoolean(KEY_AUTOPLAY_DISABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_AUTOPLAY_DISABLED, value) }

    fun observeAutoplayDisabled(): Flow<Boolean> = observeKey(KEY_AUTOPLAY_DISABLED) { autoplayDisabled }

    var largeAltBadgeEnabled: Boolean
        get() = prefs.getBoolean(KEY_LARGE_ALT_BADGE, false)
        set(value) = prefs.edit { putBoolean(KEY_LARGE_ALT_BADGE, value) }

    fun observeLargeAltBadgeEnabled(): Flow<Boolean> = observeKey(KEY_LARGE_ALT_BADGE) { largeAltBadgeEnabled }

    fun getExternalEmbedPref(source: String): ExternalEmbedPref =
        when (prefs.getString("$KEY_EXTERNAL_EMBED_PREFIX$source", null)) {
            "show" -> ExternalEmbedPref.SHOW
            "hide" -> ExternalEmbedPref.HIDE
            else -> ExternalEmbedPref.UNSET
        }

    fun setExternalEmbedPref(
        source: String,
        pref: ExternalEmbedPref,
    ) {
        prefs.edit {
            when (pref) {
                ExternalEmbedPref.SHOW -> putString("$KEY_EXTERNAL_EMBED_PREFIX$source", "show")
                ExternalEmbedPref.HIDE -> putString("$KEY_EXTERNAL_EMBED_PREFIX$source", "hide")
                ExternalEmbedPref.UNSET -> remove("$KEY_EXTERNAL_EMBED_PREFIX$source")
            }
        }
    }

    fun observeExternalEmbedPref(source: String): Flow<ExternalEmbedPref> =
        observeKey("$KEY_EXTERNAL_EMBED_PREFIX$source") { getExternalEmbedPref(source) }

    fun setAllExternalEmbedPrefs(
        sources: List<String>,
        pref: ExternalEmbedPref,
    ) {
        prefs.edit {
            for (source in sources) {
                when (pref) {
                    ExternalEmbedPref.SHOW -> putString("$KEY_EXTERNAL_EMBED_PREFIX$source", "show")
                    ExternalEmbedPref.HIDE -> putString("$KEY_EXTERNAL_EMBED_PREFIX$source", "hide")
                    ExternalEmbedPref.UNSET -> remove("$KEY_EXTERNAL_EMBED_PREFIX$source")
                }
            }
        }
    }

    fun embedSourceAllowed(source: EmbedSource): Boolean {
        val pref = getExternalEmbedPref(source.name.lowercase())
        return when (pref) {
            ExternalEmbedPref.SHOW -> true
            ExternalEmbedPref.HIDE -> false
            ExternalEmbedPref.UNSET -> EmbedSource.EXEMPT_SOURCES.contains(source)
        }
    }

    fun setEmbedSourceAllowed(
        source: EmbedSource,
        allowed: Boolean,
    ) {
        setExternalEmbedPref(source.name.lowercase(), if (allowed) ExternalEmbedPref.SHOW else ExternalEmbedPref.HIDE)
    }

    fun observeEmbedConsent(): Flow<Map<EmbedSource, Boolean>> =
        callbackFlow {
            fun compute(): Map<EmbedSource, Boolean> = EmbedSource.entries.associateWith { embedSourceAllowed(it) }
            trySend(compute())
            val listener =
                SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                    if (key != null && key.startsWith(KEY_EXTERNAL_EMBED_PREFIX)) {
                        trySend(compute())
                    }
                }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        }.distinctUntilChanged()

    var useInAppBrowser: Boolean
        get() = prefs.getBoolean(KEY_USE_IN_APP_BROWSER, true)
        set(value) = prefs.edit { putBoolean(KEY_USE_IN_APP_BROWSER, value) }

    fun observeUseInAppBrowser(): Flow<Boolean> = observeKey(KEY_USE_IN_APP_BROWSER) { useInAppBrowser }

    var inAppBrowserConsentAsked: Boolean
        get() = prefs.getBoolean(KEY_IN_APP_BROWSER_CONSENT_ASKED, false)
        set(value) = prefs.edit { putBoolean(KEY_IN_APP_BROWSER_CONSENT_ASKED, value) }

    fun observeInAppBrowserConsentAsked(): Flow<Boolean> = observeKey(KEY_IN_APP_BROWSER_CONSENT_ASKED) { inAppBrowserConsentAsked }

    var onboardingCompleted: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false)
        set(value) = prefs.edit { putBoolean(KEY_ONBOARDING_COMPLETED, value) }

    fun observeOnboardingCompleted(): Flow<Boolean> = observeKey(KEY_ONBOARDING_COMPLETED) { onboardingCompleted }

    fun isOnboardingCompleted(did: String?): Boolean {
        val normalizedDid = did?.trim()?.takeIf { it.isNotEmpty() }
        return if (normalizedDid == null) {
            onboardingCompleted
        } else {
            val scopedKey = scopedKey(KEY_ONBOARDING_COMPLETED, normalizedDid)
            when {
                prefs.contains(scopedKey) -> prefs.getBoolean(scopedKey, false)
                prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false) &&
                    !prefs.getBoolean(KEY_ONBOARDING_LEGACY_MIGRATED, false) -> {
                    prefs.edit {
                        putBoolean(scopedKey, true)
                        putBoolean(KEY_ONBOARDING_LEGACY_MIGRATED, true)
                    }
                    true
                }
                else -> false
            }
        }
    }

    fun setOnboardingCompleted(
        did: String?,
        completed: Boolean,
    ) {
        val normalizedDid = did?.trim()?.takeIf { it.isNotEmpty() }
        if (normalizedDid == null) {
            onboardingCompleted = completed
            return
        }
        val scopedKey = scopedKey(KEY_ONBOARDING_COMPLETED, normalizedDid)
        prefs.edit {
            putBoolean(scopedKey, completed)
            if (completed) {
                putBoolean(KEY_ONBOARDING_LEGACY_MIGRATED, true)
            }
        }
    }

    fun observeOnboardingCompleted(did: String?): Flow<Boolean> {
        val normalizedDid = did?.trim()?.takeIf { it.isNotEmpty() } ?: return observeOnboardingCompleted()
        val scopedKey = scopedKey(KEY_ONBOARDING_COMPLETED, normalizedDid)
        return observeKey(scopedKey) { isOnboardingCompleted(normalizedDid) }
    }

    var pendingStarterPack: PendingStarterPackContext?
        get() {
            val raw = prefs.getString(KEY_PENDING_STARTER_PACK, null) ?: return null
            return try {
                Json.decodeFromString<PendingStarterPackContext>(raw)
            } catch (_: Exception) {
                null
            }
        }
        set(value) {
            if (value == null) {
                prefs.edit { remove(KEY_PENDING_STARTER_PACK) }
            } else {
                prefs.edit { putString(KEY_PENDING_STARTER_PACK, Json.encodeToString(value)) }
            }
        }

    fun observePendingStarterPack(): Flow<PendingStarterPackContext?> = observeKey(KEY_PENDING_STARTER_PACK) { pendingStarterPack }

    var completedNuxs: Set<String>
        get() = prefs.getStringSet(KEY_COMPLETED_NUXS, emptySet()) ?: emptySet()
        set(value) = prefs.edit { putStringSet(KEY_COMPLETED_NUXS, value) }

    fun observeCompletedNuxs(): Flow<Set<String>> = observeKey(KEY_COMPLETED_NUXS) { completedNuxs }

    fun getCompletedNuxs(did: String?): Set<String> {
        val key = scopedKeyOrLegacy(KEY_COMPLETED_NUXS, did)
        return prefs.getStringSet(key, emptySet())?.toSet() ?: emptySet()
    }

    fun setCompletedNuxs(
        did: String?,
        completed: Set<String>,
    ) {
        val key = scopedKeyOrLegacy(KEY_COMPLETED_NUXS, did)
        prefs.edit { putStringSet(key, completed.toSet()) }
    }

    fun observeCompletedNuxs(did: String?): Flow<Set<String>> {
        val key = scopedKeyOrLegacy(KEY_COMPLETED_NUXS, did)
        return observeKey(key) { getCompletedNuxs(did) }
    }

    var nuxSnoozeUntil: Long
        get() = prefs.getLong(KEY_NUX_SNOOZE_UNTIL, 0L)
        set(value) = prefs.edit { putLong(KEY_NUX_SNOOZE_UNTIL, value) }

    fun observeNuxSnoozeUntil(): Flow<Long> = observeKey(KEY_NUX_SNOOZE_UNTIL) { nuxSnoozeUntil }

    fun getNuxSnoozeUntil(did: String?): Long {
        val key = scopedKeyOrLegacy(KEY_NUX_SNOOZE_UNTIL, did)
        return prefs.getLong(key, 0L)
    }

    fun setNuxSnoozeUntil(
        did: String?,
        untilMs: Long,
    ) {
        val key = scopedKeyOrLegacy(KEY_NUX_SNOOZE_UNTIL, did)
        prefs.edit { putLong(key, untilMs) }
    }

    fun observeNuxSnoozeUntil(did: String?): Flow<Long> {
        val key = scopedKeyOrLegacy(KEY_NUX_SNOOZE_UNTIL, did)
        return observeKey(key) { getNuxSnoozeUntil(did) }
    }

    fun getFollowProgressCount(did: String?): Int {
        val key = scopedKeyOrLegacy(KEY_FOLLOW_PROGRESS_COUNT, did)
        return prefs.getInt(key, 0).coerceAtLeast(0)
    }

    fun setFollowProgressCount(
        did: String?,
        count: Int,
    ) {
        val key = scopedKeyOrLegacy(KEY_FOLLOW_PROGRESS_COUNT, did)
        prefs.edit { putInt(key, count.coerceAtLeast(0)) }
    }

    fun observeFollowProgressCount(did: String?): Flow<Int> {
        val key = scopedKeyOrLegacy(KEY_FOLLOW_PROGRESS_COUNT, did)
        return observeKey(key) { getFollowProgressCount(did) }
    }

    fun isFollowProgressDismissed(did: String?): Boolean {
        val key = scopedKeyOrLegacy(KEY_FOLLOW_PROGRESS_DISMISSED, did)
        return prefs.getBoolean(key, false)
    }

    fun setFollowProgressDismissed(
        did: String?,
        dismissed: Boolean,
    ) {
        val key = scopedKeyOrLegacy(KEY_FOLLOW_PROGRESS_DISMISSED, did)
        prefs.edit { putBoolean(key, dismissed) }
    }

    fun observeFollowProgressDismissed(did: String?): Flow<Boolean> {
        val key = scopedKeyOrLegacy(KEY_FOLLOW_PROGRESS_DISMISSED, did)
        return observeKey(key) { isFollowProgressDismissed(did) }
    }

    fun isFollowProgressHydrated(did: String?): Boolean {
        val key = scopedKeyOrLegacy(KEY_FOLLOW_PROGRESS_HYDRATED, did)
        return prefs.getBoolean(key, false)
    }

    fun setFollowProgressHydrated(
        did: String?,
        hydrated: Boolean,
    ) {
        val key = scopedKeyOrLegacy(KEY_FOLLOW_PROGRESS_HYDRATED, did)
        prefs.edit { putBoolean(key, hydrated) }
    }

    fun observeFollowProgressHydrated(did: String?): Flow<Boolean> {
        val key = scopedKeyOrLegacy(KEY_FOLLOW_PROGRESS_HYDRATED, did)
        return observeKey(key) { isFollowProgressHydrated(did) }
    }

    private fun scopedKey(
        baseKey: String,
        did: String,
    ): String = "${baseKey}_$did"

    private fun scopedKeyOrLegacy(
        baseKey: String,
        did: String?,
    ): String {
        val normalizedDid = did?.trim()?.takeIf { it.isNotEmpty() } ?: return baseKey
        return scopedKey(baseKey, normalizedDid)
    }

    var trendingVideosDisabled: Boolean
        get() = prefs.getBoolean(KEY_TRENDING_VIDEOS_DISABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_TRENDING_VIDEOS_DISABLED, value) }

    fun observeTrendingVideosDisabled(): Flow<Boolean> = observeKey(KEY_TRENDING_VIDEOS_DISABLED) { trendingVideosDisabled }

    var appLanguage: String
        get() =
            blue.catbird.util.AppLocales
                .sanitizeAppLanguageTag(prefs.getString(KEY_APP_LANGUAGE, ""))
        set(value) {
            val sanitized =
                blue.catbird.util.AppLocales
                    .sanitizeAppLanguageTag(value)
            prefs.edit { putString(KEY_APP_LANGUAGE, sanitized) }
        }

    fun observeAppLanguage(): Flow<String> = observeKey(KEY_APP_LANGUAGE) { appLanguage }

    var primaryLanguage: String
        get() =
            prefs.getString(
                KEY_PRIMARY_LANGUAGE,
                java.util.Locale
                    .getDefault()
                    .language
                    .ifBlank { "en" },
            )
                ?: java.util.Locale
                    .getDefault()
                    .language
                    .ifBlank { "en" }
        set(value) = prefs.edit { putString(KEY_PRIMARY_LANGUAGE, value) }

    fun observePrimaryLanguage(): Flow<String> = observeKey(KEY_PRIMARY_LANGUAGE) { primaryLanguage }

    var selectedAppIcon: String
        get() = prefs.getString(KEY_SELECTED_APP_ICON, "default") ?: "default"
        set(value) = prefs.edit { putString(KEY_SELECTED_APP_ICON, value) }

    fun observeSelectedAppIcon(): Flow<String> = observeKey(KEY_SELECTED_APP_ICON) { selectedAppIcon }

    var betaFeaturesEnabled: Boolean
        get() = prefs.getBoolean(KEY_BETA_FEATURES_ENABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_BETA_FEATURES_ENABLED, value) }

    fun observeBetaFeaturesEnabled(): Flow<Boolean> = observeKey(KEY_BETA_FEATURES_ENABLED) { betaFeaturesEnabled }
    // -- Search & Languages ---------------------------------------------------

    var contentLanguages: List<String>
        get() = prefs.getStringSet(KEY_CONTENT_LANGUAGES, emptySet())?.toList() ?: emptyList()
        set(value) = prefs.edit { putStringSet(KEY_CONTENT_LANGUAGES, value.toSet()) }

    fun observeContentLanguages(): Flow<List<String>> = observeKey(KEY_CONTENT_LANGUAGES) { contentLanguages }

    var trendingTopicsDisabled: Boolean
        get() = prefs.getBoolean(KEY_TRENDING_TOPICS_DISABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_TRENDING_TOPICS_DISABLED, value) }

    fun observeTrendingTopicsDisabled(): Flow<Boolean> = observeKey(KEY_TRENDING_TOPICS_DISABLED) { trendingTopicsDisabled }

    // -- Composer Post Language ------------------------------------------------

    var postLanguage: String
        get() =
            prefs.getString(KEY_POST_LANGUAGE, null) ?: java.util.Locale
                .getDefault()
                .language
                .ifBlank { "en" }
        set(value) {
            val capped = postLanguageTags(listOf(value)).joinToString(",")
            prefs.edit { putString(KEY_POST_LANGUAGE, capped.ifBlank { "en" }) }
        }

    fun observePostLanguage(): Flow<String> = observeKey(KEY_POST_LANGUAGE) { postLanguage }

    var postLanguageHistory: List<String>
        get() {
            val raw = prefs.getString(KEY_POST_LANGUAGE_HISTORY, null)
            if (raw != null) {
                return try {
                    kotlinx.serialization.json.Json
                        .decodeFromString<List<String>>(raw)
                } catch (_: Exception) {
                    defaultPostLanguageHistory()
                }
            }
            return defaultPostLanguageHistory()
        }
        set(value) {
            val jsonString =
                kotlinx.serialization.json.Json
                    .encodeToString(value.take(MAX_POST_LANGUAGE_HISTORY))
            prefs.edit { putString(KEY_POST_LANGUAGE_HISTORY, jsonString) }
        }

    fun observePostLanguageHistory(): Flow<List<String>> = observeKey(KEY_POST_LANGUAGE_HISTORY) { postLanguageHistory }

    fun savePostLanguageToHistory(languages: List<String> = postLanguage.split(",")) {
        val current = postLanguageTags(languages).joinToString(",")
        if (current.isEmpty()) return
        postLanguageHistory =
            (listOf(current) + postLanguageHistory)
                .map { postLanguageTags(listOf(it)).joinToString(",") }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(MAX_POST_LANGUAGE_HISTORY)
    }

    private fun defaultPostLanguageHistory(): List<String> {
        val defaultLang =
            java.util.Locale
                .getDefault()
                .language
                .ifBlank { "en" }
        return (listOf(defaultLang) + listOf("en", "ja", "pt", "de")).distinct().take(MAX_POST_LANGUAGE_HISTORY)
    }

    var selectedFeedKey: String?
        get() = prefs.getString(KEY_SELECTED_FEED, null)
        set(value) = prefs.edit { putString(KEY_SELECTED_FEED, value) }

    fun observeSelectedFeedKey(): Flow<String?> = observeKey(KEY_SELECTED_FEED) { selectedFeedKey }

    /**
     * Clean-slate MLS/Spaces opt-in gate (`ctl #2`): OFF (`false`) by default on
     * fresh install and sign-in so zero MLS DB opens, zero KeyPackage uploads, and
     * zero DS/Spaces network calls happen until explicitly enabled by the user.
     */
    var mlsChatEnabled: Boolean
        get() = prefs.getBoolean(KEY_MLS_CHAT_ENABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_MLS_CHAT_ENABLED, value) }

    fun observeMlsChatEnabled(): Flow<Boolean> = observeKey(KEY_MLS_CHAT_ENABLED) { mlsChatEnabled }

    /**
     * Persists the eligibility fingerprint for which the user dismissed the
     * encrypted chat unavailability banner in the Chats tab. Automatically stops
     * matching if eligibility status changes.
     */
    var encryptedChatBannerDismissedKey: String?
        get() = prefs.getString(KEY_ENCRYPTED_CHAT_BANNER_DISMISSED, null)
        set(value) =
            prefs.edit {
                if (value == null) {
                    remove(KEY_ENCRYPTED_CHAT_BANNER_DISMISSED)
                } else {
                    putString(KEY_ENCRYPTED_CHAT_BANNER_DISMISSED, value)
                }
            }

    fun observeEncryptedChatBannerDismissedKey(): Flow<String?> =
        observeKey(KEY_ENCRYPTED_CHAT_BANNER_DISMISSED) { encryptedChatBannerDismissedKey }

    // -- Helpers --------------------------------------------------------------

    private fun <T> observeKey(
        vararg keys: String,
        reader: () -> T,
    ): Flow<T> =
        callbackFlow {
            val listener =
                SharedPreferences.OnSharedPreferenceChangeListener { _, changedKey ->
                    if (changedKey == null || changedKey in keys) trySend(reader())
                }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            trySend(reader())
            awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        }.distinctUntilChanged()

    companion object {
        private const val PREFS_NAME = "catbird_settings"

        private const val KEY_THEME = "theme_mode"
        private const val KEY_TEXT_SIZE = "text_size"

        private const val KEY_ADULT_CONTENT = "adult_content"
        private const val KEY_THREAD_SORT = "thread_sort"
        private const val KEY_CONTENT_LABEL_PREFIX = "content_label_"

        private const val KEY_NOTIFY_LIKES = "notify_likes"
        private const val KEY_NOTIFY_REPOSTS = "notify_reposts"
        private const val KEY_NOTIFY_FOLLOWS = "notify_follows"
        private const val KEY_NOTIFY_MENTIONS = "notify_mentions"
        private const val KEY_NOTIFY_REPLIES = "notify_replies"
        private const val KEY_NOTIFY_QUOTES = "notify_quotes"
        private const val KEY_NOTIFY_DMS = "notify_dms"

        private const val KEY_MLS_PUSH_TOKEN_FAILURE_PRESENT = "mls_push_token_failure_present"
        private const val KEY_MLS_PUSH_TOKEN_FAILURE_RESPONSE_CODE = "mls_push_token_failure_response_code"
        private const val KEY_MLS_PUSH_TOKEN_FAILURE_REASON = "mls_push_token_failure_reason"
        private const val KEY_MLS_PUSH_TOKEN_FAILURE_ATTEMPTS = "mls_push_token_failure_attempts"
        private const val KEY_MLS_PUSH_TOKEN_FAILURE_OCCURRED_AT = "mls_push_token_failure_occurred_at"
        private const val NO_RESPONSE_CODE = -1

        private const val KEY_FEED_HIDE_REPLIES = "feed_hide_replies"
        private const val KEY_FEED_HIDE_REPOSTS = "feed_hide_reposts"
        private const val KEY_FEED_HIDE_QUOTE_POSTS = "feed_hide_quote_posts"

        private const val KEY_HIDE_READ_RECEIPTS = "hide_read_receipts"
        private const val KEY_APP_LOCK_ENABLED = "app_lock_enabled"
        private const val KEY_APP_LOCK_TIMEOUT = "app_lock_timeout"
        private const val KEY_LOCK_SCOPE = "lock_scope"
        private const val KEY_MLS_CHAT_LOCK_ENABLED = "mls_chat_lock_enabled"
        private const val KEY_MLS_CHAT_ENABLED = "mls_chat_enabled"
        private const val KEY_ENCRYPTED_CHAT_BANNER_DISMISSED = "encrypted_chat_banner_dismissed_key"
        private const val KEY_LOCKED_CONVERSATIONS = "locked_conversations"

        private const val KEY_EXTERNAL_EMBED_PREFIX = "external_embed_"
        private const val KEY_AUTOPLAY_DISABLED = "autoplay_disabled"
        private const val KEY_LARGE_ALT_BADGE = "large_alt_badge"
        private const val KEY_CONTENT_LANGUAGES = "content_languages"
        private const val KEY_TRENDING_TOPICS_DISABLED = "trending_topics_disabled"
        private const val KEY_POST_LANGUAGE = "post_language"
        private const val KEY_POST_LANGUAGE_HISTORY = "post_language_history"
        private const val KEY_DARK_THEME_STYLE = "dark_theme_style"
        private const val KEY_FONT_FAMILY = "font_family"
        private const val KEY_ACCENT_COLOR = "accent_color"
        private const val KEY_REDUCE_MOTION = "reduce_motion"
        private const val KEY_INCREASE_CONTRAST = "increase_contrast"
        private const val KEY_REQUIRE_ALT_TEXT = "require_alt_text"
        private const val KEY_HAPTICS_DISABLED = "haptics_disabled"
        private const val KEY_INTERFACE_SOUNDS_ENABLED = "interface_sounds_enabled"
        private const val KEY_USE_IN_APP_BROWSER = "use_in_app_browser"
        private const val KEY_TRENDING_VIDEOS_DISABLED = "trending_videos_disabled"
        private const val KEY_APP_LANGUAGE = "app_language"
        private const val KEY_PRIMARY_LANGUAGE = "primary_language"
        private const val KEY_SELECTED_APP_ICON = "selected_app_icon"
        private const val KEY_BETA_FEATURES_ENABLED = "beta_features_enabled"
        private const val KEY_SELECTED_FEED = "selected_feed_key"
        private const val KEY_IN_APP_BROWSER_CONSENT_ASKED = "in_app_browser_consent_asked"
        private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
        private const val KEY_ONBOARDING_LEGACY_MIGRATED = "onboarding_completed_legacy_migrated"
        private const val KEY_PENDING_STARTER_PACK = "pending_starter_pack_context"
        private const val KEY_COMPLETED_NUXS = "completed_nuxs"
        private const val KEY_NUX_SNOOZE_UNTIL = "nux_snooze_until"
        private const val KEY_FOLLOW_PROGRESS_COUNT = "follow_progress_count"
        private const val KEY_FOLLOW_PROGRESS_DISMISSED = "follow_progress_dismissed"
        private const val KEY_FOLLOW_PROGRESS_HYDRATED = "follow_progress_hydrated"
        const val MAX_POST_LANGUAGE_HISTORY = 6
        const val MAX_POST_LANGUAGES = blue.catbird.domain.model.MAX_POST_LANGUAGES

        /** Content label categories available for filtering. */
        val CONTENT_LABEL_CATEGORIES =
            listOf(
                "nsfw" to "NSFW Content",
                "nudity" to "Nudity",
                "suggestive" to "Sexually Suggestive",
                "gore" to "Gore / Violence",
                "hate" to "Hate Speech",
                "spam" to "Spam",
                "impersonation" to "Impersonation",
            )
    }
}
