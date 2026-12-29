package blue.catbird

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.data.local.db.AppDatabase
import blue.catbird.data.local.entities.SavedSearchEntity
import blue.catbird.data.repository.NotificationPref
import blue.catbird.data.repository.PrefCategory
import blue.catbird.domain.error.UiError
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationReason
import blue.catbird.domain.model.NotificationType
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.search.SavedSearch
import blue.catbird.domain.search.SearchFilters
import blue.catbird.domain.search.SearchTab
import blue.catbird.feature.notifications.NotificationFeedRow
import blue.catbird.feature.search.PeopleResultsList
import blue.catbird.feature.search.SaveSearchDialog
import blue.catbird.feature.search.SavedSearchesSection
import blue.catbird.feature.search.TabPage
import blue.catbird.feature.settings.PrefEditBottomSheet
import blue.catbird.theme.CatbirdTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DiscoveryParityTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun savedSearchRoomStorageEnforcesThePerAccountCapAndReplacement() =
        runTest {
            val database = AppDatabase.buildInMemoryDatabase(compose.activity)
            try {
                val dao = database.searchHistoryDao()
                val old = SavedSearchEntity("alice", "Bird #1", "egret", "{}", "PEOPLE", 0, 0)
                dao.save(old.copy(ownerDid = "bob"))
                repeat(21) { index ->
                    dao.save(old.copy(name = "Bird #$index", createdAt = index.toLong(), lastUsed = index.toLong()))
                }
                val latest = old.copy(query = "heron", tab = "LATEST", createdAt = 25, lastUsed = 25)
                dao.save(latest)
                val alice = dao.observeSaved("alice").first()
                assertEquals(20, alice.size)
                assertEquals(latest, alice.first())
                assertEquals(listOf(old.copy(ownerDid = "bob")), dao.observeSaved("bob").first())
                dao.deleteSaved("alice", "Bird #1")
                assertEquals(19, dao.observeSaved("alice").first().size)
            } finally {
                database.close()
            }
        }

    @Test
    fun namedSearchCanBeSavedFilteredReopenedAndRemoved() {
        val searches = mutableStateOf(emptyList<SavedSearch>())
        val selected = mutableListOf<SavedSearch>()
        val editing = mutableStateOf(true)
        compose.setContent {
            CatbirdTheme(dynamicColor = false) {
                if (editing.value) {
                    SaveSearchDialog(
                        query = "heron",
                        onDismiss = { editing.value = false },
                        onSave = { name ->
                            searches.value = listOf(SavedSearch(name, "heron", SearchFilters(lang = "en"), SearchTab.LATEST, 100))
                            editing.value = false
                        },
                    )
                }
                if (searches.value.isNotEmpty()) {
                    SavedSearchesSection(searches.value, { selected += it }, { result ->
                        searches.value = searches.value - result
                    })
                }
            }
        }
        compose.onNodeWithText("Name").performTextReplacement("Marsh birds")
        compose.onNodeWithText("Save", ignoreCase = false).performClick()
        compose.onNodeWithText("Marsh birds").performClick()
        compose.runOnIdle { assertEquals(searches.value, selected) }
        compose.onNodeWithText("Manage").performClick()
        compose.onNodeWithText("Filter saved searches").performTextReplacement("marsh")
        captureExpressiveScreen("saved-searches-manager", compose.onNode(isRoot() and hasAnyDescendant(hasText("Filter saved searches"))))
        compose.onNodeWithContentDescription("Remove Marsh birds").performClick()
        compose.runOnIdle { assertEquals(emptyList<SavedSearch>(), searches.value) }
    }

    @Test
    fun groupedNotificationsExposeSeparateProfileActionsAtFullTargetSize() {
        fun like(handle: String) =
            AppNotification(
                uri = "at://did:example:$handle/app.bsky.feed.like/1",
                cid = handle,
                author = NotificationAuthor("did:example:$handle", handle, handle.replaceFirstChar { it.uppercase() }, null),
                reason = NotificationReason.LIKE,
                reasonSubject = "at://did:example:birder/app.bsky.feed.post/1",
                record = null,
                isRead = false,
                indexedAt = "2026-12-01T12:00:00Z",
            )
        val primary = like("merle")
        val other = like("wren")
        val item = NotificationItem("group", NotificationType.POST_LIKE, primary, listOf(other))
        val profiles = mutableListOf<String>()
        compose.setContent {
            CatbirdTheme(dynamicColor = false) {
                NotificationFeedRow(item, {}, { profiles += it }, {}, {})
            }
        }
        compose
            .onNodeWithContentDescription("Show 2 people")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        compose
            .onNodeWithText("@wren")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        captureExpressiveScreen("notification-group-expanded", compose.onRoot())
        compose.runOnIdle { assertEquals(listOf(other.author.did), profiles) }
    }

    @Test
    fun verificationPreferenceExposesIndependentPushAndListControls() {
        val pref = mutableStateOf(NotificationPref(push = true, list = true))
        compose.setContent {
            CatbirdTheme(dynamicColor = false) {
                PrefEditBottomSheet(
                    title = "Verification removed",
                    category = PrefCategory.UNVERIFIED,
                    pref = pref.value,
                    onDismiss = {},
                    onSave = { pref.value = it },
                )
            }
        }
        compose.onNodeWithText("In-app notifications").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle {
            assertEquals(false, pref.value.list)
            assertEquals(true, pref.value.push)
        }
        compose.onNodeWithText("Push notifications").assertIsDisplayed()
        captureExpressiveScreen(
            "notification-channel-settings",
            compose.onNode(
                isRoot() and hasAnyDescendant(hasText("Verification removed")),
            ),
        )
    }

    @Test
    fun peopleSearchLoadsTheNextCursorAfterFirstPageArrivesAndCanRetry() {
        val page = mutableStateOf(TabPage<ProfileView>(isLoading = true))
        val profile = ProfileView("did:example:jo", "jo.example", "Jo Evans", null, null, false, null, false)
        var calls = 0
        compose.setContent {
            CatbirdTheme(dynamicColor = false) {
                PeopleResultsList(
                    page = page.value,
                    query = "Jo",
                    onAuthorClick = {},
                    onLoadMore = {
                        calls++
                        page.value =
                            if (calls == 1) {
                                page.value.copy(
                                    error =
                                        UiError(
                                            title = "Couldn't load people",
                                            message = "Couldn't load more people",
                                        ),
                                    failedCursor = "next",
                                )
                            } else {
                                page.value.copy(cursor = null, hasMore = false, error = null, failedCursor = null)
                            }
                    },
                    onRefresh = { error("Expected to retry the current cursor") },
                    isRefreshing = false,
                )
            }
        }
        compose.runOnIdle {
            page.value = TabPage(items = listOf(profile), cursor = "next", hasMore = true, isFetched = true)
        }
        compose.onNodeWithText("Couldn't load more people").assertIsDisplayed()
        captureExpressiveScreen("search-people-retry", compose.onRoot())
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText("Jo Evans").assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, calls) }
    }
}
