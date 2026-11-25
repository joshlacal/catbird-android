package blue.catbird

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.UnifiedConversation
import blue.catbird.feature.chat.ConversationInboxContent
import blue.catbird.feature.chat.ConversationListUiState
import blue.catbird.feature.settings.SettingsHomeContent
import blue.catbird.feature.settings.SettingsHomeUiState
import blue.catbird.navigation.Routes
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExpressiveInboxSettingsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun settingsAccountAndSelectedCategoryOpenTheirDestinations() {
        val navigated = mutableListOf<String>()
        var backCount = 0
        val profile = ProfileDetailed(
            did = "did:example:morgan",
            handle = "morgan.example",
            displayName = "Morgan Dale",
            description = null,
            avatarUrl = null,
            bannerUrl = null,
            followersCount = 0,
            followsCount = 0,
            postsCount = 0,
        )
        compose.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                SettingsHomeContent(
                    uiState = SettingsHomeUiState(currentProfile = profile),
                    onBack = { backCount++ },
                    onNavigate = { navigated.add(it) },
                    onSignOutAll = { error("Unexpected sign out") },
                    selectedRoute = Routes.SETTINGS_APPEARANCE,
                )
            }
        }

        compose.onNodeWithText("@morgan.example").assertIsDisplayed()
        captureExpressiveScreen("settings-account", compose.onRoot())
        compose.onNodeWithText("Morgan Dale").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Appearance"))
        compose.onNodeWithText("Appearance").assertIsSelected().performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.runOnIdle {
            assertEquals(listOf(Routes.SETTINGS_ACCOUNT, Routes.SETTINGS_APPEARANCE), navigated)
            assertEquals(1, backCount)
        }
    }

    @Test
    fun emptyInboxOffersOneNewChatAction() {
        var newChatCount = 0
        compose.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                ConversationInboxContent(
                    uiState = ConversationListUiState(isLoading = false),
                    onNewConversation = { newChatCount++ },
                    onRequestsClick = {},
                    onRefresh = {},
                    onOpen = {},
                    onLongPress = {},
                )
            }
        }

        compose.onNodeWithText("No conversations yet").assertIsDisplayed()
        captureExpressiveScreen("inbox-empty", compose.onRoot())
        compose.onNodeWithText("New chat").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, newChatCount) }
    }

    @Test
    fun incomingRequestsAndConversationGesturesReachTheirActions() {
        val actions = mutableListOf<String>()
        val conversation = UnifiedConversation.Mls(
            id = "garden-club",
            title = "Garden club",
            lastMessagePreview = "The first crocuses are out.",
            lastActivityAt = 0,
            unreadCount = 2,
            avatarUrl = null,
            mutedUntil = null,
            isGroup = true,
            isActive = true,
            needsRejoin = false,
            memberCount = 4,
        )
        compose.setContent {
            CatbirdTheme(darkTheme = true, dynamicColor = false) {
                ConversationInboxContent(
                    uiState = ConversationListUiState(
                        conversations = listOf(conversation),
                        requestCount = 1,
                        isLoading = false,
                    ),
                    onNewConversation = { actions.add("new") },
                    onRequestsClick = { actions.add("requests") },
                    onRefresh = {},
                    onOpen = { actions.add("open-${it.id}") },
                    onLongPress = { actions.add("long-${it.id}") },
                )
            }
        }

        compose.onNodeWithText("Garden club").assertIsDisplayed()
        captureExpressiveScreen("inbox-populated-dark", compose.onRoot())
        compose.onNodeWithText("1 chat request").performClick()
        compose.onNodeWithTag("conversation_item").performClick().performTouchInput { longClick() }
        compose.onNodeWithContentDescription("New chat").performClick()
        compose.runOnIdle {
            assertEquals(listOf("requests", "open-garden-club", "long-garden-club", "new"), actions)
        }
    }
}
