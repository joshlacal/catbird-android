package blue.catbird.data.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import blue.catbird.domain.model.FeedPost
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.generated.AppBskyBookmarkCreateBookmarkInput
import blue.catbird.petrel.generated.AppBskyBookmarkDefsBookmarkView
import blue.catbird.petrel.generated.AppBskyBookmarkDeleteBookmarkInput
import blue.catbird.petrel.generated.AppBskyBookmarkGetBookmarksParameters
import blue.catbird.petrel.generated.createBookmark
import blue.catbird.petrel.generated.deleteBookmark
import blue.catbird.petrel.generated.getBookmarks
import blue.catbird.services.feed.PostShadowManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class LegacyBookmark(
    val postUri: String,
    val postCid: String,
    val addedAt: String = "",
)

data class BookmarksPage(
    val items: List<AppBskyBookmarkDefsBookmarkView>,
    val cursor: String?,
)

enum class BookmarkAction { CREATED, DELETED }

interface BookmarkRepository {
    /** Takes the INFRA-4 merge type so PostInteractionService.toggleBookmark is a straight delegate. */
    suspend fun toggle(post: FeedPost): Result<BookmarkAction>

    suspend fun getBookmarks(
        cursor: String? = null,
        limit: Int = 50,
    ): Result<BookmarksPage>

    suspend fun migrateLocalBookmarksIfNeeded(): Result<Int>
}

@Singleton
class BookmarkRepositoryImpl
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val atProtoClient: ATProtoClient,
        private val shadow: PostShadowManager,
        private val json: Json,
    ) : BookmarkRepository {
        private val prefs: SharedPreferences =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        override suspend fun toggle(post: FeedPost): Result<BookmarkAction> {
            val before = shadow.shadow(post.uri)?.bookmarked
            val isCurrentlyBookmarked = shadow.mergeInto(post)?.isBookmarked ?: post.isBookmarked
            val target = !isCurrentlyBookmarked

            shadow.update(post.uri) { it.copy(bookmarked = target) }

            return runCatching {
                if (target) {
                    val resp =
                        atProtoClient.app.bsky.bookmark.createBookmark(
                            AppBskyBookmarkCreateBookmarkInput(
                                uri = ATProtocolURI(post.uri),
                                cid = CID(post.cid),
                            ),
                        )
                    if (resp.responseCode !in 200..299) {
                        val error = resp.errorBody ?: "HTTP ${resp.responseCode}"
                        if (error.contains("UnsupportedCollection", ignoreCase = true)) {
                            error("Bookmarks are not supported for this collection")
                        } else {
                            error("createBookmark failed: $error")
                        }
                    }
                    BookmarkAction.CREATED
                } else {
                    val resp =
                        atProtoClient.app.bsky.bookmark.deleteBookmark(
                            AppBskyBookmarkDeleteBookmarkInput(
                                uri = ATProtocolURI(post.uri),
                            ),
                        )
                    if (resp.responseCode !in 200..299) {
                        error("deleteBookmark failed: ${resp.errorBody ?: "HTTP ${resp.responseCode}"}")
                    }
                    BookmarkAction.DELETED
                }
            }.onFailure { e ->
                shadow.update(post.uri) { it.copy(bookmarked = before) }
                Timber.e(e, "Failed to toggle bookmark for ${post.uri}")
            }
        }

        override suspend fun getBookmarks(
            cursor: String?,
            limit: Int,
        ): Result<BookmarksPage> =
            runCatching {
                val resp =
                    atProtoClient.app.bsky.bookmark.getBookmarks(
                        AppBskyBookmarkGetBookmarksParameters(
                            limit = limit,
                            cursor = cursor,
                        ),
                    )
                if (resp.responseCode !in 200..299) {
                    error("getBookmarks failed: HTTP ${resp.responseCode} ${resp.errorBody}")
                }
                val data = resp.data ?: error("getBookmarks returned null body")
                BookmarksPage(
                    items = data.bookmarks,
                    cursor = data.cursor,
                )
            }

        override suspend fun migrateLocalBookmarksIfNeeded(): Result<Int> =
            runCatching {
                if (prefs.getBoolean(KEY_MIGRATED, false)) {
                    return@runCatching 0
                }
                val rawJson =
                    prefs.getString(KEY_BOOKMARKS, null) ?: run {
                        prefs.edit { putBoolean(KEY_MIGRATED, true) }
                        return@runCatching 0
                    }

                val legacyList =
                    try {
                        json.decodeFromString<List<LegacyBookmark>>(rawJson)
                    } catch (e: Exception) {
                        Timber.w(e, "Could not decode legacy bookmarks for migration")
                        emptyList()
                    }

                var count = 0
                for (item in legacyList) {
                    val resp =
                        atProtoClient.app.bsky.bookmark.createBookmark(
                            AppBskyBookmarkCreateBookmarkInput(
                                uri = ATProtocolURI(item.postUri),
                                cid = CID(item.postCid),
                            ),
                        )
                    if (resp.responseCode in 200..299) {
                        count++
                    } else {
                        Timber.w("Failed to migrate bookmark ${item.postUri}: HTTP ${resp.responseCode}")
                    }
                }

                prefs.edit {
                    remove(KEY_BOOKMARKS)
                    putBoolean(KEY_MIGRATED, true)
                }

                count
            }

        companion object {
            private const val PREFS_NAME = "catbird_bookmarks"
            private const val KEY_BOOKMARKS = "bookmarks_list"
            private const val KEY_MIGRATED = "bookmarks_migrated"
        }
    }
