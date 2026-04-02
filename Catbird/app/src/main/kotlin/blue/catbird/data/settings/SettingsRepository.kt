package blue.catbird.data.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Theme mode for the app.
 */
enum class ThemeMode {
  SYSTEM, LIGHT, DARK;

  companion object {
    fun fromOrdinal(ordinal: Int): ThemeMode =
      entries.getOrElse(ordinal) { SYSTEM }
  }
}

/**
 * Text size scale for the app.
 */
enum class TextSize(val label: String, val scale: Float) {
  SMALL("Small", 0.85f),
  DEFAULT("Default", 1.0f),
  LARGE("Large", 1.15f),
  EXTRA_LARGE("Extra Large", 1.3f);

  companion object {
    fun fromOrdinal(ordinal: Int): TextSize =
      entries.getOrElse(ordinal) { DEFAULT }
  }
}

/**
 * Thread sort order preference.
 */
enum class ThreadSort(val label: String) {
  OLDEST("Oldest first"),
  NEWEST("Newest first"),
  MOST_LIKED("Most liked first");

  companion object {
    fun fromOrdinal(ordinal: Int): ThreadSort =
      entries.getOrElse(ordinal) { OLDEST }
  }
}

/**
 * Content label visibility preference.
 */
enum class ContentLabelPref(val label: String) {
  SHOW("Show"),
  WARN("Warn"),
  HIDE("Hide");

  companion object {
    fun fromOrdinal(ordinal: Int): ContentLabelPref =
      entries.getOrElse(ordinal) { WARN }
  }
}

/**
 * Repository for persisting user settings via SharedPreferences.
 *
 * Provides reactive [Flow] accessors for each preference so UI can
 * observe changes in real-time.
 */
class SettingsRepository(context: Context) {

  private val prefs: SharedPreferences =
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  // -- Appearance -----------------------------------------------------------

  var themeMode: ThemeMode
    get() = ThemeMode.fromOrdinal(prefs.getInt(KEY_THEME, ThemeMode.SYSTEM.ordinal))
    set(value) = prefs.edit().putInt(KEY_THEME, value.ordinal).apply()

  var textSize: TextSize
    get() = TextSize.fromOrdinal(prefs.getInt(KEY_TEXT_SIZE, TextSize.DEFAULT.ordinal))
    set(value) = prefs.edit().putInt(KEY_TEXT_SIZE, value.ordinal).apply()

  fun observeTheme(): Flow<ThemeMode> = observeKey(KEY_THEME) { themeMode }
  fun observeTextSize(): Flow<TextSize> = observeKey(KEY_TEXT_SIZE) { textSize }

  // -- Content preferences --------------------------------------------------

  var adultContentEnabled: Boolean
    get() = prefs.getBoolean(KEY_ADULT_CONTENT, false)
    set(value) = prefs.edit().putBoolean(KEY_ADULT_CONTENT, value).apply()

  var threadSort: ThreadSort
    get() = ThreadSort.fromOrdinal(prefs.getInt(KEY_THREAD_SORT, ThreadSort.OLDEST.ordinal))
    set(value) = prefs.edit().putInt(KEY_THREAD_SORT, value.ordinal).apply()

  fun getContentLabelPref(label: String): ContentLabelPref =
    ContentLabelPref.fromOrdinal(
      prefs.getInt("$KEY_CONTENT_LABEL_PREFIX$label", ContentLabelPref.WARN.ordinal)
    )

  fun setContentLabelPref(label: String, pref: ContentLabelPref) =
    prefs.edit().putInt("$KEY_CONTENT_LABEL_PREFIX$label", pref.ordinal).apply()

  // -- Notification preferences ---------------------------------------------

  var notifyLikes: Boolean
    get() = prefs.getBoolean(KEY_NOTIFY_LIKES, true)
    set(value) = prefs.edit().putBoolean(KEY_NOTIFY_LIKES, value).apply()

  var notifyReposts: Boolean
    get() = prefs.getBoolean(KEY_NOTIFY_REPOSTS, true)
    set(value) = prefs.edit().putBoolean(KEY_NOTIFY_REPOSTS, value).apply()

  var notifyFollows: Boolean
    get() = prefs.getBoolean(KEY_NOTIFY_FOLLOWS, true)
    set(value) = prefs.edit().putBoolean(KEY_NOTIFY_FOLLOWS, value).apply()

  var notifyMentions: Boolean
    get() = prefs.getBoolean(KEY_NOTIFY_MENTIONS, true)
    set(value) = prefs.edit().putBoolean(KEY_NOTIFY_MENTIONS, value).apply()

  var notifyReplies: Boolean
    get() = prefs.getBoolean(KEY_NOTIFY_REPLIES, true)
    set(value) = prefs.edit().putBoolean(KEY_NOTIFY_REPLIES, value).apply()

  var notifyQuotes: Boolean
    get() = prefs.getBoolean(KEY_NOTIFY_QUOTES, true)
    set(value) = prefs.edit().putBoolean(KEY_NOTIFY_QUOTES, value).apply()

  var notifyDirectMessages: Boolean
    get() = prefs.getBoolean(KEY_NOTIFY_DMS, true)
    set(value) = prefs.edit().putBoolean(KEY_NOTIFY_DMS, value).apply()

  // -- Privacy --------------------------------------------------------------

  var hideReadReceipts: Boolean
    get() = prefs.getBoolean(KEY_HIDE_READ_RECEIPTS, false)
    set(value) = prefs.edit().putBoolean(KEY_HIDE_READ_RECEIPTS, value).apply()

  // -- Helpers --------------------------------------------------------------

  private fun <T> observeKey(key: String, reader: () -> T): Flow<T> = callbackFlow {
    trySend(reader())
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changedKey ->
      if (changedKey == key) trySend(reader())
    }
    prefs.registerOnSharedPreferenceChangeListener(listener)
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

    private const val KEY_HIDE_READ_RECEIPTS = "hide_read_receipts"

    /** Content label categories available for filtering. */
    val CONTENT_LABEL_CATEGORIES = listOf(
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
