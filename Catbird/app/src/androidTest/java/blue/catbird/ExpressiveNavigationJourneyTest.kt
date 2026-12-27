package blue.catbird

import android.graphics.Bitmap
import android.view.WindowInsets.Type
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import blue.catbird.data.auth.AuthState
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.CatbirdScaffold
import blue.catbird.ui.video.pip.LocalVideoPipManager
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Pass `-e expressiveScreenshots true` to save the Android-rendered Compose surface. */
internal fun captureExpressiveScreen(
    name: String,
    surface: SemanticsNodeInteraction,
) {
    val arguments = InstrumentationRegistry.getArguments()
    if (arguments.getString("expressiveScreenshots") != "true") return
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val run = arguments.getString("screenshotRun").orEmpty()
    require(run.all { it.isLetterOrDigit() || it == '-' })
    val directory = File(File(instrumentation.targetContext.cacheDir, "expressive"), run)
    assertTrue(directory.isDirectory || directory.mkdirs())
    captureTouchTargets(surface, File(directory, "$name.tsv"))
    val output = File(directory, "$name.png")
    val image = surface.captureToImage().asAndroidBitmap()
    output.outputStream().use { stream ->
        assertTrue("Could not capture $name", image.compress(Bitmap.CompressFormat.PNG, 100, stream))
    }
    assertTrue("Empty screenshot for $name", output.length() > 0)
}

/**
 * Opens the production navigation graph with its signed-in presentation state and no credentials.
 * Real destination composables and view models run in MainActivity. This exercises navigation
 * even when a backend returns no content, without creating sessions, chats, or posts.
 */
@RunWith(AndroidJUnit4::class)
class ExpressiveNavigationJourneyTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Before
    fun openShell() {
        val activity = compose.activity
        compose.waitUntil(10_000) { activity.authRepository.authState.value != AuthState.Loading }
        assumeTrue(
            "The UI fixture needs a signed-out test installation",
            activity.authRepository.authState.value == AuthState.Unauthenticated,
        )
        compose.runOnUiThread {
            activity.setContent {
                CatbirdTheme(dynamicColor = false, useEditorialTypography = true) {
                    CompositionLocalProvider(LocalVideoPipManager provides activity.videoPipManager) {
                        CatbirdScaffold(isAuthenticated = true, unreadChatCount = 2)
                    }
                }
            }
        }
        awaitNode(hasContentDescription("Open feeds")).assertIsDisplayed()
    }

    @Test
    fun primaryDestinationsAndComposer() {
        captureExpressiveScreen("navigation-home")
        openTab("Search")
        awaitNode(hasSetTextAction()).assertIsDisplayed()
        captureExpressiveScreen("navigation-search")

        openTab("Chats")
        awaitNode(hasText("New chat") or hasContentDescription("New chat")).assertIsDisplayed()
        captureExpressiveScreen("navigation-chats")

        openTab("Profile")
        awaitNode(hasText("Not signed in")).assertIsDisplayed()
        captureExpressiveScreen("navigation-profile-unavailable")

        openTab("Notifications")
        awaitNode(hasText("Mentions")).performClick()
        captureExpressiveScreen("navigation-mentions")
        awaitNode(hasContentDescription("Compose")).performClick()

        val input = awaitNode(hasTestTag("composer_input"))
        input.assertIsDisplayed()
        awaitNode(hasText("New Post")).assertIsDisplayed()
        val publish = compose.onAllNodes(hasText("Post")).assertCountEquals(1)
        publish[0].assertIsNotEnabled()
        captureExpressiveScreen("navigation-composer")
        input.performTextInput("A draft for the navigation test")
        publish[0].assertIsEnabled()
        awaitNode(hasContentDescription("Close")).performClick()
        awaitNode(hasText("Discard")).performClick()
        awaitNode(hasText("Mentions")).assertIsDisplayed()
        openTab("Home")
        awaitNode(hasContentDescription("Open feeds")).assertIsDisplayed()
    }

    @Test
    fun searchOpensVideoFeedAndReturnsToDiscovery() {
        openTab("Search")
        val list = awaitNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("Trending on Bluesky")))
        list.performScrollToNode(hasText("Trending videos"))
        val videos = awaitNode(hasText("Trending videos"))
        videos.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        awaitNode(hasContentDescription("Trending options")).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        captureExpressiveScreen("search-discovery")
        videos.performClick()
        val back = awaitNode(hasContentDescription("Back"))
        back.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        captureExpressiveScreen("search-video-feed")
        back.performClick()
        awaitNode(hasText("Trending videos")).assertIsDisplayed()
    }

    @Test
    fun drawerOpensSettingsAndPrivacyDetail() {
        openSettings()
        val privacy = awaitNode(hasText("Privacy and security"))
        privacy.assertIsDisplayed()
        captureExpressiveScreen("navigation-settings")
        privacy.performClick()
        awaitNode(hasText("Email 2FA")).assertIsDisplayed()
        captureExpressiveScreen("navigation-privacy")
    }

    @Test
    fun settingsOpensAppearanceControls() {
        openSettings()
        val categoryList =
            awaitNode(
                hasScrollToIndexAction() and hasAnyDescendant(hasText("Privacy and security")),
            )
        categoryList.performScrollToNode(hasText("Appearance"))
        awaitNode(hasText("Appearance")).performClick()
        awaitNode(hasText("Light")).assertIsDisplayed()
        captureExpressiveScreen("navigation-appearance")
    }

    @androidx.test.filters.SdkSuppress(minSdkVersion = 30)
    @Test
    fun offlineRotationRetainsComposerFocus() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("offlineRotation") == "true")
        val device = UiDevice.getInstance(instrumentation)
        val activity = compose.activity
        val run = requireNotNull(args.getString("screenshotRun"))
        require(run.isNotEmpty() && run.all { it.isLetterOrDigit() || it == '-' })
        val folder = File(instrumentation.targetContext.cacheDir, "expressive/$run")
        val text = "Lake"
        val field = compose.onNode(hasTestTag("composer_input"))
        // Text selection handles can create separate popup roots when the field is tapped.
        val editorRoot = compose.onNode(isRoot() and hasAnyDescendant(hasTestTag("composer_input")))

        fun capture(
            name: String,
            landscape: Boolean,
        ) {
            compose.waitUntil(30_000) {
                compose.runOnUiThread {
                    val window = activity.window.decorView
                    (window.width > window.height) == landscape &&
                        window.height > 0 &&
                        window.rootWindowInsets.getInsets(Type.ime()).bottom > 0
                }
            }
            compose.waitForIdle()
            device.waitForIdle(1800)
            captureExpressiveScreen(name, editorRoot)
            assertTrue(device.takeScreenshot(File(folder, "$name-screen.png")))
            device.dumpWindowHierarchy(File(folder, "$name.xml"))
            val imeHeight =
                compose.runOnUiThread {
                    val window = activity.window.decorView
                    val ime = window.rootWindowInsets.getInsets(Type.ime()).bottom
                    File(folder, "$name.txt").writeText("widthPx=${window.width} heightPx=${window.height} keyboardPx=$ime")
                    ime
                }
            assertTrue("Keyboard must remain open in $name", imeHeight > 0)
            field.assertTextContains(text).assertIsDisplayed().assertIsFocused()
            val publish = compose.onAllNodes(hasText("Post")).assertCountEquals(1)[0]
            publish
                .assertIsEnabled()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
            if (landscape) assertEditorAboveKeyboard(field, publish, activity.window.decorView.height - imeHeight)
        }

        try {
            device.setOrientationNatural()
            openTab("Notifications")
            awaitNode(hasText("Mentions")).performClick()
            awaitNode(hasContentDescription("Compose")).performClick()
            awaitNode(hasTestTag("composer_input")).performClick().performTextInput(text)
            capture("portrait", false)
            device.setOrientationLeft()
            capture("landscape", true)
            awaitNode(hasContentDescription("Hide keyboard")).performClick()
            awaitNode(hasContentDescription("Add image")).assertIsDisplayed()
            field.assertTextContains(text)
            compose.onAllNodes(hasText("Post")).assertCountEquals(1)
            captureExpressiveScreen("landscape-tools", editorRoot)
            field.performClick()
            awaitNode(hasContentDescription("Hide keyboard")).assertIsDisplayed()
            device.setOrientationNatural()
            capture("returned", false)
            awaitNode(hasContentDescription("Close")).performClick()
            awaitNode(hasText("Discard")).performClick()
        } finally {
            device.setOrientationNatural()
            device.unfreezeRotation()
        }
    }

    private fun assertEditorAboveKeyboard(
        field: SemanticsNodeInteraction,
        publish: SemanticsNodeInteraction,
        keyboardTop: Int,
    ) {
        // A focusable field can survive with zero visible height behind the accessory row.
        val input = field.fetchSemanticsNode().boundsInRoot
        val action = publish.fetchSemanticsNode().boundsInRoot
        val minimum = with(compose.density) { 48.dp.roundToPx() }
        assertTrue("Clipped editor $input", input.height >= minimum && input.bottom <= keyboardTop + 1)
        assertTrue("Clipped action $action", action.height >= minimum && action.bottom <= keyboardTop + 1)
        assertTrue("Action obscures text", input.right <= action.left || action.right <= input.left)
    }

    private fun openSettings() {
        awaitNode(hasContentDescription("Open feeds")).performClick()
        val discover = awaitNode(hasText("Discover")).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val manage = awaitNode(hasText("Manage")).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val circles = awaitNode(hasText("Circles")).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        awaitNode(hasText("Saved")).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        awaitNode(hasText("Lists")).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        awaitNode(hasText("Profile") and !isSelectable()).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val settings = awaitNode(hasText("Settings")).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val density = compose.density.density
        val headerBottomDp =
            maxOf(
                discover.fetchSemanticsNode().touchBoundsInRoot.bottom,
                manage.fetchSemanticsNode().touchBoundsInRoot.bottom,
            ) / density
        val circlesTopDp = circles.fetchSemanticsNode().touchBoundsInRoot.top / density
        assertTrue(
            "Expected >= 8dp gap between Discover/Manage ($headerBottomDp) and Circles ($circlesTopDp)",
            circlesTopDp - headerBottomDp >= 7.9f,
        )
        captureExpressiveScreen("navigation-feed-drawer")
        settings.performClick()
    }

    private fun openTab(label: String) {
        val tab = awaitNode((hasText(label) or hasContentDescription(label)) and isSelectable())
        tab.performClick()
        tab.assertIsSelected()
    }

    private fun captureExpressiveScreen(name: String) = captureExpressiveScreen(name, compose.onRoot())

    private fun awaitNode(matcher: SemanticsMatcher) =
        compose.onNode(matcher).also {
            compose.waitUntil(15_000) {
                compose.onAllNodes(matcher).fetchSemanticsNodes().size == 1
            }
        }
}
