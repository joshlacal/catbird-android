package blue.catbird.data.repository

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class Bookmark(
    val postUri: String,
    val postCid: String,
    val addedAt: String
)

@Singleton
class BookmarkRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val jsonSerializer = Json {
        ignoreUnknownKeys = true
    }

    fun bookmarks(): Flow<List<Bookmark>> = observeKey(KEY_BOOKMARKS) { getBookmarks() }

    fun isBookmarked(uri: String): Flow<Boolean> = observeKey(KEY_BOOKMARKS) {
        getBookmarks().any { it.postUri == uri }
    }

    fun getBookmarks(): List<Bookmark> = synchronized(this) {
        val json = prefs.getString(KEY_BOOKMARKS, null) ?: return emptyList()
        return try {
            jsonSerializer.decodeFromString<List<Bookmark>>(json)
                .sortedByDescending { it.addedAt }
        } catch (e: Exception) {
            Timber.e(e, "Failed to decode bookmarks")
            emptyList()
        }
    }

    fun add(uri: String, cid: String) = synchronized(this) {
        val current = getBookmarks().toMutableList()
        if (current.none { it.postUri == uri }) {
            val addedAt = Instant.now().toString()
            current.add(Bookmark(postUri = uri, postCid = cid, addedAt = addedAt))
            saveBookmarks(current)
        }
    }

    fun remove(uri: String) = synchronized(this) {
        val current = getBookmarks()
        val updated = current.filterNot { it.postUri == uri }
        if (updated.size != current.size) {
            saveBookmarks(updated)
        }
    }

    private fun saveBookmarks(bookmarks: List<Bookmark>) {
        try {
            val json = jsonSerializer.encodeToString(bookmarks)
            prefs.edit().putString(KEY_BOOKMARKS, json).apply()
        } catch (e: Exception) {
            Timber.e(e, "Failed to encode bookmarks")
        }
    }

    private fun <T> observeKey(key: String, reader: () -> T): Flow<T> = callbackFlow {
        trySend(reader())
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changedKey ->
            if (changedKey == key) trySend(reader())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    companion object {
        private const val PREFS_NAME = "catbird_bookmarks"
        private const val KEY_BOOKMARKS = "bookmarks_list"
    }
}
