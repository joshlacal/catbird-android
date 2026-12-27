package blue.catbird

import android.view.WindowInsets.Type
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.filters.SdkSuppress
import blue.catbird.feature.chat.MlsComposerSection
import blue.catbird.feature.chat.components.nestedScaffoldImePadding
import blue.catbird.navigation.TopLevelDestination
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.CatbirdDestinationScaffold
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@SdkSuppress(minSdkVersion = 30)
class ChatKeyboardInsetsTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun realKeyboardMeetsComposerAndDismissalRestoresTabClearance() {
        val activity = ui.activity
        ui.runOnUiThread {
            activity.enableEdgeToEdge()
            // Match MainActivity. The test host can otherwise pan the already inset window.
            @Suppress("DEPRECATION")
            activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        showChat()
        val composer = ui.onNodeWithTag("composer")
        val restingBottom = composer.fetchSemanticsNode().boundsInRoot.bottom
        val field = ui.onNode(hasSetTextAction())
        field.performClick().performTextInput("Meet at the lake")
        ui.waitUntil(timeoutMillis = 20_000) { keyboardTop() < restingBottom }
        ui.waitUntil(timeoutMillis = 20_000) { composer.fetchSemanticsNode().boundsInRoot.bottom == keyboardTop() }
        val openBottom = composer.fetchSemanticsNode().boundsInRoot.bottom
        assertEquals("Composer must meet the keyboard", keyboardTop(), openBottom, 1f)
        val location = IntArray(2)
        ui.runOnUiThread { activity.findViewById<android.view.View>(android.R.id.content).getLocationOnScreen(location) }
        assertEquals("Window must not also pan above the keyboard", 0, location[1])
        ui
            .onNodeWithContentDescription("Send")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        captureExpressiveScreen("chat-keyboard-open", ui.onRoot())
        Espresso.closeSoftKeyboard()
        ui.waitUntil(timeoutMillis = 20_000) { keyboardTop() > restingBottom }
        ui.waitUntil(timeoutMillis = 20_000) { composer.fetchSemanticsNode().boundsInRoot.bottom == restingBottom }
        assertEquals(restingBottom, composer.fetchSemanticsNode().boundsInRoot.bottom, 1f)
        captureExpressiveScreen("chat-keyboard-closed", ui.onRoot())
    }

    private fun showChat() {
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                CatbirdDestinationScaffold(
                    layoutType = NavigationSuiteType.NavigationBar,
                    currentTab = TopLevelDestination.Chats.route,
                    unreadChatCount = 0,
                    notificationBadgeLabel = "",
                    onSelect = {},
                ) {
                    Column(Modifier.fillMaxSize().consumeWindowInsets(WindowInsets.navigationBars)) {
                        Scaffold(
                            modifier = Modifier.nestedScaffoldImePadding(),
                            bottomBar = {
                                Box(Modifier.navigationBarsPadding().testTag("composer")) {
                                    MlsComposerSection(
                                        conversationId = "keyboard-fixture",
                                        initialDraft = { "" },
                                        draftRestored = null,
                                        onDraftRestoredConsumed = {},
                                        onValueChange = {},
                                        onSend = { error("Unexpected send") },
                                        attachmentButton = {},
                                        isSending = false,
                                        isQuarantined = false,
                                    )
                                }
                            },
                        ) { padding -> Box(Modifier.fillMaxSize().padding(padding)) }
                    }
                }
            }
        }
    }

    private fun keyboardTop(): Float =
        ui.runOnUiThread {
            val decor = ui.activity.window.decorView
            (decor.height - decor.rootWindowInsets.getInsets(Type.ime()).bottom).toFloat()
        }
}
