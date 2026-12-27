package blue.catbird

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.domain.model.LikeUser
import blue.catbird.domain.model.LikesList
import blue.catbird.domain.model.QuotesList
import blue.catbird.domain.model.RepostUser
import blue.catbird.domain.model.RepostsList
import blue.catbird.feature.thread.EngagementKind
import blue.catbird.feature.thread.PostEngagementViewModel
import blue.catbird.feature.thread.PostLikedByScreen
import blue.catbird.feature.thread.PostQuotesScreen
import blue.catbird.feature.thread.PostRepostedByScreen
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.theme.CatbirdTheme
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.lang.reflect.Proxy

class EngagementRecoveryTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val uris = "at://did:plc:ewvi7nxzyoun6zhxrhs64oiz/app.bsky.feed.post"
    private val cursors = mutableListOf<String?>()
    private lateinit var model: PostEngagementViewModel
    private var opened: String? = null

    @After
    fun tearDown() {
        if (::model.isInitialized) model.viewModelScope.cancel()
    }

    @Test
    fun likesRetryAtTheFailedCursor() = checkRetry(EngagementKind.LIKES)

    @Test
    fun repostsRetryAtTheFailedCursorInRtl() = checkRetry(EngagementKind.REPOSTS)

    @Test
    fun quotesRetryAtTheFailedCursor() = checkRetry(EngagementKind.QUOTES)

    private fun checkRetry(kind: EngagementKind) {
        val deps = EntryPointAccessors.fromApplication(ui.activity.applicationContext, EngagementTestEntryPoint::class.java)
        model =
            PostEngagementViewModel(
                SavedStateHandle(mapOf("postUri" to "$uris/subject")),
                repository(),
                deps.interactions(),
                PostShadowManager(),
                deps.preferences(),
                deps.moderation(),
                Dispatchers.Main.immediate,
            )
        val rtl = kind == EngagementKind.REPOSTS
        val open: (String) -> Unit = { opened = it }
        ui.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                CatbirdTheme(darkTheme = rtl) {
                    when (kind) {
                        EngagementKind.LIKES -> PostLikedByScreen({}, open, model)
                        EngagementKind.REPOSTS -> PostRepostedByScreen({}, open, model)
                        EngagementKind.QUOTES -> PostQuotesScreen({}, onPostClick = open, viewModel = model)
                    }
                }
            }
        }
        ui.runOnIdle { assertEquals(listOf(null, "next"), cursors) }
        val first = if (kind == EngagementKind.QUOTES) "One" else "Alice"
        val second = if (kind == EngagementKind.QUOTES) "Two" else "Sky"
        ui.onNodeWithText(first).assertIsDisplayed()
        val key = "engagement-${kind.name.lowercase()}"
        captureExpressiveScreen("$key-failed", ui.onRoot())
        val retry = ui.onNodeWithText(ui.activity.getString(R.string.engagement_retry))
        retry.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        retry.performTouchInput { click() }
        ui.runOnIdle { assertEquals(listOf(null, "next", "next"), cursors) }
        retry.assertDoesNotExist()
        ui.onNodeWithText(first).assertExists()
        ui.onNodeWithText(second).performScrollTo().assertIsDisplayed()
        captureExpressiveScreen("$key-recovered", ui.onRoot())
        ui.onNodeWithText(second).performTouchInput { click() }
        ui.runOnIdle { assertEquals(if (kind == EngagementKind.QUOTES) "$uris/sky" else "did:example:sky", opened) }
    }

    private fun repository(): ThreadRepository {
        val type = ThreadRepository::class.java
        val unused =
            type.cast(
                Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
                    error("Unexpected repository call: ${method.name}")
                },
            )!!
        return object : ThreadRepository by unused {
            override suspend fun getPostLikes(
                uri: String,
                cursor: String?,
                limit: Int,
            ) = fetch(uri, cursor) { people, next ->
                LikesList(people.map { LikeUser("did:example:${it.lowercase()}", "${it.lowercase()}.test", it, null, date) }, next)
            }

            override suspend fun getPostReposts(
                uri: String,
                cursor: String?,
                limit: Int,
            ) = fetch(uri, cursor) { people, next ->
                RepostsList(people.map { RepostUser("did:example:${it.lowercase()}", "${it.lowercase()}.test", it, null) }, next)
            }

            override suspend fun getPostQuotes(
                uri: String,
                cursor: String?,
                limit: Int,
            ) = fetch(uri, cursor) { people, next -> QuotesList(people.map(::post), next) }
        }
    }

    private fun <T> fetch(
        uri: String,
        cursor: String?,
        page: (List<String>, String?) -> T,
    ): Result<T> {
        assertEquals("$uris/subject", uri)
        cursors.add(cursor)
        return when (cursors.size) {
            1 -> Result.success(page(listOf("Alice"), "next"))
            2 -> Result.failure(IllegalStateException("Offline"))
            3 -> Result.success(page(listOf("Alice", "Sky"), null))
            else -> error("Unexpected extra request")
        }
    }

    private val date = "2026-12-08T12:30:00Z"

    private fun post(name: String) =
        AppBskyFeedDefsPostView(
            uri = ATProtocolURI("$uris/${name.lowercase()}"),
            cid = CID("bafyreig6tezt4cjl2od6b7l3bntyydf3amyjvkqkgzjv5bgwpj7i5uy7mi"),
            author =
                AppBskyActorDefsProfileViewBasic(
                    did = DID.parse("did:plc:ewvi7nxzyoun6zhxrhs64oiz"),
                    handle = Handle("${name.lowercase()}.test"),
                    displayName = name,
                ),
            indexedAt = ATProtocolDate(date),
            record =
                buildJsonObject {
                    put("text", if (name == "Alice") "One" else "Two")
                    put("createdAt", date)
                },
        )
}
