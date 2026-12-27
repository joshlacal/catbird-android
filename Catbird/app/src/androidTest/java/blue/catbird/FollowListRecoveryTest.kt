package blue.catbird

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.FollowPage
import blue.catbird.domain.model.ProfileView
import blue.catbird.feature.profile.FollowListKind
import blue.catbird.feature.profile.FollowListScreen
import blue.catbird.feature.profile.FollowListViewModel
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.theme.CatbirdTheme
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.lang.reflect.Proxy

class FollowListRecoveryTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val alice = ProfileView("did:example:alice", "alice.test", "Alice", null, null)
    private val sky = ProfileView("did:example:sky", "sky.test", "Sky", null, null)
    private val retry get() = ui.onNodeWithText(ui.activity.getString(R.string.follow_list_retry))
    private val refresh get() = ui.onNodeWithContentDescription(ui.activity.getString(R.string.follow_list_refresh))
    private val requests = mutableListOf<String?>()
    private var opened: String? = null
    private lateinit var model: FollowListViewModel

    @After
    fun tearDown() {
        if (::model.isInitialized) model.viewModelScope.cancel()
    }

    @Test
    fun initialFailureRetriesAndOpensTheRecoveredProfile() {
        show {
            if (requests.size == 1) offline() else page(alice)
        }
        retry.assertIsDisplayed()
        captureExpressiveScreen("follow-list-initial", ui.onRoot())
        retry.assertHeightIsAtLeast(48.dp).performTouchInput { click() }
        ui.runOnIdle { assertEquals(listOf(null, null), requests) }
        ui.onNodeWithText("Alice").assertIsDisplayed().performTouchInput { click() }
        ui.runOnIdle { assertEquals(alice.did, opened) }
        captureExpressiveScreen("follow-list-recovered", ui.onRoot())
    }

    @Test
    fun followingPageRetryKeepsTheFirstProfileAndUsesTheFailedCursor() {
        show(FollowListKind.FOLLOWING) {
            when (requests.size) {
                1 -> page(alice, cursor = "next")
                2 -> offline()
                else -> page(alice, sky)
            }
        }
        retry.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        ui.onNodeWithText("Alice").assertExists()
        captureExpressiveScreen("follow-list-pagination", ui.onRoot())
        retry.performTouchInput { click() }
        ui.onNodeWithText("Sky").performScrollTo().assertIsDisplayed()
        ui.runOnIdle { assertEquals(listOf(null, "next", "next"), requests) }
    }

    @Test
    fun knownFollowersRefreshFromAnEmptyListAndRetainRowsOnFailedRefresh() {
        show(FollowListKind.KNOWN_FOLLOWERS) {
            when (requests.size) {
                1 -> page()
                2 -> page(alice)
                3 -> offline()
                else -> page(sky)
            }
        }
        ui.onNodeWithText(ui.activity.getString(R.string.follow_list_no_known)).assertIsDisplayed()
        captureExpressiveScreen("follow-list-empty", ui.onRoot())
        refresh.assertHeightIsAtLeast(48.dp).performTouchInput { click() }
        ui.onNodeWithText("Alice").assertIsDisplayed()
        ui.onNodeWithTag("follow_list").performTouchInput { swipeDown() }
        retry.assertIsDisplayed()
        ui.onNodeWithText("Alice").assertIsDisplayed()
        captureExpressiveScreen("follow-list-refresh", ui.onRoot())
        retry.performTouchInput { click() }
        ui.onNodeWithText("Sky").assertIsDisplayed()
        ui.onNodeWithText("Alice").assertDoesNotExist()
        ui.runOnIdle { assertEquals(listOf(null, null, null, null), requests) }
    }

    @Test
    fun emptyPageWithACursorOffersAnExplicitNextPageInRtl() {
        show(direction = LayoutDirection.Rtl) {
            if (requests.size == 1) page(cursor = "next") else page(sky)
        }
        val more = ui.onNodeWithText(ui.activity.getString(R.string.follow_list_more))
        more.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        ui.runOnIdle { assertEquals(listOf<String?>(null), requests) }
        captureExpressiveScreen("follow-list-sparse-rtl", ui.onRoot())
        more.performTouchInput { click() }
        ui.onNodeWithText("Sky").assertIsDisplayed()
        ui.runOnIdle { assertEquals(listOf(null, "next"), requests) }
    }

    private fun page(
        vararg people: ProfileView,
        cursor: String? = null,
    ) = Result.success(FollowPage(people.toList(), cursor, cursor != null))

    private fun offline() = Result.failure<FollowPage>(IllegalStateException("Offline"))

    private fun show(
        kind: FollowListKind = FollowListKind.FOLLOWERS,
        direction: LayoutDirection = LayoutDirection.Ltr,
        load: (String?) -> Result<FollowPage>,
    ) {
        val type = ProfileRepository::class.java
        val unused =
            type.cast(
                Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
                    error("Unexpected profile operation: ${method.name}")
                },
            )!!
        val repository =
            object : ProfileRepository by unused {
                override suspend fun getFollowers(
                    actor: String,
                    cursor: String?,
                ) = fetch(FollowListKind.FOLLOWERS, cursor)

                override suspend fun getFollowing(
                    actor: String,
                    cursor: String?,
                ) = fetch(FollowListKind.FOLLOWING, cursor)

                override suspend fun getKnownFollowers(
                    actor: String,
                    cursor: String?,
                ) = fetch(FollowListKind.KNOWN_FOLLOWERS, cursor)

                private fun fetch(
                    actualKind: FollowListKind,
                    cursor: String?,
                ): Result<FollowPage> {
                    assertEquals(kind, actualKind)
                    requests.add(cursor)
                    return load(cursor)
                }
            }
        model =
            FollowListViewModel(
                SavedStateHandle(mapOf("did" to "did:example:reader")),
                repository,
                ProfileShadowManager(),
                SessionManager(ui.activity.applicationContext),
            )
        ui.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                CatbirdTheme(darkTheme = direction == LayoutDirection.Rtl) {
                    FollowListScreen(
                        kind = kind,
                        onBack = {},
                        onProfileClick = { opened = it },
                        viewModel = model,
                    )
                }
            }
        }
    }
}
