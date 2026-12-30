package blue.catbird.ui.insets

import android.content.Context
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SelfProfileRecord
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileViewerState
import blue.catbird.feature.profile.EditProfileScreen
import blue.catbird.feature.profile.EditProfileViewModel
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import blue.catbird.feature.chat.components.nestedScaffoldImePadding as chatNestedScaffoldImePadding

@RunWith(RobolectricTestRunner::class)
@Config(
    application = android.app.Application::class,
    sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE],
    qualifiers = "w412dp-h915dp-xxhdpi",
)
class NestedScaffoldInsetsTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun dispatchWindowInsets(
        navBarBottomPx: Int,
        imeBottomPx: Int,
        statusBarTopPx: Int = 0,
    ) {
        composeRule.runOnUiThread {
            WindowCompat.setDecorFitsSystemWindows(composeRule.activity.window, false)
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(
                        WindowInsetsCompat.Type.statusBars(),
                        Insets.of(0, statusBarTopPx, 0, 0),
                    ).setInsets(
                        WindowInsetsCompat.Type.navigationBars(),
                        Insets.of(0, 0, 0, navBarBottomPx),
                    ).setInsets(
                        WindowInsetsCompat.Type.ime(),
                        Insets.of(0, 0, 0, imeBottomPx),
                    ).build()
            ViewCompat.dispatchApplyWindowInsets(composeRule.activity.window.decorView, insets)
        }
        composeRule.waitForIdle()
    }

    private fun composeNestedChatScaffold(
        hasBottomTabBar: Boolean,
        tabBarContentHeight: Dp = 80.dp,
        composerHeight: Dp = 56.dp,
        useChatReexport: Boolean = true,
        onMeasured: (density: Density, rootHeightPx: Int, composerBounds: Rect) -> Unit,
    ) {
        var latestRootHeightPx = 0
        var latestComposerBounds = Rect.Zero
        var latestDensity = Density(1f)

        composeRule.setContent {
            latestDensity = LocalDensity.current
            MaterialTheme {
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { coords ->
                                latestRootHeightPx = coords.size.height
                                onMeasured(latestDensity, latestRootHeightPx, latestComposerBounds)
                            },
                ) {
                    val hostModifier =
                        if (hasBottomTabBar) {
                            Modifier.weight(1f).fillMaxWidth().consumeWindowInsets(WindowInsets.navigationBars)
                        } else {
                            Modifier.weight(1f).fillMaxWidth()
                        }
                    Box(modifier = hostModifier) {
                        NestedChatScaffoldHarness(
                            composerHeight = composerHeight,
                            useChatReexport = useChatReexport,
                            onComposerPositioned = { bounds ->
                                latestComposerBounds = bounds
                                onMeasured(latestDensity, latestRootHeightPx, latestComposerBounds)
                            },
                        )
                    }
                    if (hasBottomTabBar) {
                        Box(
                            modifier = Modifier.fillMaxWidth().navigationBarsPadding().height(tabBarContentHeight),
                        ) {
                            Text("BottomTabBar")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Composable
    private fun NestedChatScaffoldHarness(
        composerHeight: Dp,
        useChatReexport: Boolean,
        onComposerPositioned: (Rect) -> Unit,
    ) {
        val scaffoldModifier =
            if (useChatReexport) Modifier.chatNestedScaffoldImePadding() else Modifier.nestedScaffoldImePadding()
        Scaffold(
            modifier = scaffoldModifier,
            bottomBar = {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .height(composerHeight)
                            .testTag("chat_composer_bar")
                            .onGloballyPositioned { coords -> onComposerPositioned(coords.boundsInRoot()) },
                ) {
                    Text("Composer")
                }
            },
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding))
        }
    }

    @Test
    fun `portrait 3-button nav - nestedScaffoldImePadding does not subtract navigationBars twice`() {
        var density = Density(1f)
        var rootHeightPx = 0
        var composerBounds = Rect.Zero
        composeNestedChatScaffold(hasBottomTabBar = true) { d, rootH, bounds ->
            density = d
            rootHeightPx = rootH
            composerBounds = bounds
        }

        val navBarPx = with(density) { 48.dp.roundToPx() }
        val imePx = with(density) { 300.dp.roundToPx() }
        dispatchWindowInsets(navBarBottomPx = navBarPx, imeBottomPx = imePx)

        val expectedKeyboardTopPx = rootHeightPx - imePx
        assertEquals(
            "Composer bottom must sit flush with the keyboard top (no 48dp double-subtraction clipping)",
            expectedKeyboardTopPx.toFloat(),
            composerBounds.bottom,
            1f,
        )
    }

    @Test
    fun `portrait gesture nav - nestedScaffoldImePadding does not subtract navigationBars twice`() {
        var density = Density(1f)
        var rootHeightPx = 0
        var composerBounds = Rect.Zero
        composeNestedChatScaffold(hasBottomTabBar = true) { d, rootH, bounds ->
            density = d
            rootHeightPx = rootH
            composerBounds = bounds
        }

        val navBarPx = with(density) { 24.dp.roundToPx() }
        val imePx = with(density) { 300.dp.roundToPx() }
        dispatchWindowInsets(navBarBottomPx = navBarPx, imeBottomPx = imePx)

        val expectedKeyboardTopPx = rootHeightPx - imePx
        assertEquals(
            "Composer bottom must sit flush with the keyboard top (no 24dp double-subtraction clipping)",
            expectedKeyboardTopPx.toFloat(),
            composerBounds.bottom,
            1f,
        )
    }

    @Test
    fun `portrait with bottom tab bar and closed IME - composer rests flush above tab bar without extra navBar inset`() {
        var density = Density(1f)
        var rootHeightPx = 0
        var composerBounds = Rect.Zero
        composeNestedChatScaffold(hasBottomTabBar = true) { d, rootH, bounds ->
            density = d
            rootHeightPx = rootH
            composerBounds = bounds
        }

        val navBarPx = with(density) { 48.dp.roundToPx() }
        val tabBarTotalPx = with(density) { 80.dp.roundToPx() } + navBarPx
        dispatchWindowInsets(navBarBottomPx = navBarPx, imeBottomPx = 0)

        val expectedBottomPx = rootHeightPx - tabBarTotalPx
        assertEquals(
            "When IME is closed above bottom tab bar, composer must sit directly on top of tab bar",
            expectedBottomPx.toFloat(),
            composerBounds.bottom,
            1f,
        )
    }

    @Test
    fun `landscape or tablet without bottom tab bar - preserves navBar inset closed, full IME open, and smooth animation`() {
        var density = Density(1f)
        var rootHeightPx = 0
        var composerBounds = Rect.Zero
        composeNestedChatScaffold(hasBottomTabBar = false, useChatReexport = false) { d, rootH, bounds ->
            density = d
            rootHeightPx = rootH
            composerBounds = bounds
        }

        val navBarPx = with(density) { 48.dp.roundToPx() }
        val partialImePx = with(density) { 20.dp.roundToPx() }
        val fullImePx = with(density) { 300.dp.roundToPx() }

        // Closed IME: composer clears full navigation bar
        dispatchWindowInsets(navBarBottomPx = navBarPx, imeBottomPx = 0)
        assertEquals(
            "Without bottom tab bar and with IME closed, composer must clear navigationBars",
            (rootHeightPx - navBarPx).toFloat(),
            composerBounds.bottom,
            1f,
        )

        // Mid-animation IME below navBar height: stays anchored above navBar with zero jump
        dispatchWindowInsets(navBarBottomPx = navBarPx, imeBottomPx = partialImePx)
        assertEquals(
            "Partial IME smaller than navigationBars must stay flush above navigationBars",
            (rootHeightPx - navBarPx).toFloat(),
            composerBounds.bottom,
            1f,
        )

        // Open IME: composer sits flush on keyboard top with zero double navBar padding
        dispatchWindowInsets(navBarBottomPx = navBarPx, imeBottomPx = fullImePx)
        assertEquals(
            "Without bottom tab bar and with IME open, composer must sit flush on keyboard top",
            (rootHeightPx - fullImePx).toFloat(),
            composerBounds.bottom,
            1f,
        )
    }

    @Test
    fun `single-owner bottom inset without bottomBar navigationBarsPadding clears navBar closed and sits flush on IME`() {
        var density = Density(1f)
        var rootHeightPx = 0
        var composerBounds = Rect.Zero

        composeRule.setContent {
            density = LocalDensity.current
            MaterialTheme {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { coords -> rootHeightPx = coords.size.height },
                ) {
                    Scaffold(
                        modifier = Modifier.chatNestedScaffoldImePadding(),
                        bottomBar = {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .height(56.dp)
                                        .onGloballyPositioned { coords -> composerBounds = coords.boundsInRoot() },
                            ) {
                                Text("Composer")
                            }
                        },
                    ) { padding ->
                        Box(modifier = Modifier.fillMaxSize().padding(padding))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val navBarPx = with(density) { 48.dp.roundToPx() }
        val gestureNavPx = with(density) { 24.dp.roundToPx() }
        val imePx = with(density) { 300.dp.roundToPx() }

        dispatchWindowInsets(navBarBottomPx = navBarPx, imeBottomPx = 0)
        assertEquals((rootHeightPx - navBarPx).toFloat(), composerBounds.bottom, 1f)

        dispatchWindowInsets(navBarBottomPx = navBarPx, imeBottomPx = imePx)
        assertEquals((rootHeightPx - imePx).toFloat(), composerBounds.bottom, 1f)

        dispatchWindowInsets(navBarBottomPx = gestureNavPx, imeBottomPx = imePx)
        assertEquals((rootHeightPx - imePx).toFloat(), composerBounds.bottom, 1f)
    }

    @Test
    fun `calculateOuterConsumedBottomPx clamps negative delta to zero`() {
        assertEquals(0, calculateOuterConsumedBottomPx(rootHeightPx = 2400, screenBottomPx = 2400f))
        assertEquals(0, calculateOuterConsumedBottomPx(rootHeightPx = 2400, screenBottomPx = 2420f))
        assertEquals(384, calculateOuterConsumedBottomPx(rootHeightPx = 2400, screenBottomPx = 2016f))
    }

    @Test
    fun `EditProfileScreen nested above bottom tab bar keeps Bio scrollable above IME`() {
        assertEditProfileBioScrollsAboveIme(hasBottomTabBar = true)
    }

    @Test
    fun `EditProfileScreen without bottom tab bar keeps Bio scrollable above IME without double navBar`() {
        assertEditProfileBioScrollsAboveIme(hasBottomTabBar = false)
    }

    private fun assertEditProfileBioScrollsAboveIme(hasBottomTabBar: Boolean) {
        val viewModel = createLoadedEditProfileViewModel()
        var density = Density(1f)
        var rootHeightPx = 0

        composeRule.setContent {
            density = LocalDensity.current
            MaterialTheme {
                Column(
                    modifier = Modifier.fillMaxSize().onGloballyPositioned { rootHeightPx = it.size.height },
                ) {
                    val hostModifier =
                        if (hasBottomTabBar) {
                            Modifier.weight(1f).fillMaxWidth().consumeWindowInsets(WindowInsets.navigationBars)
                        } else {
                            Modifier.weight(1f).fillMaxWidth()
                        }
                    Box(modifier = hostModifier) {
                        EditProfileScreen(onBack = {}, viewModel = viewModel)
                    }
                    if (hasBottomTabBar) {
                        Box(modifier = Modifier.fillMaxWidth().navigationBarsPadding().height(80.dp))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val navBarPx = with(density) { 48.dp.roundToPx() }
        val imePx = with(density) { 480.dp.roundToPx() }
        dispatchWindowInsets(navBarBottomPx = navBarPx, imeBottomPx = imePx)

        val keyboardTopPx = (rootHeightPx - imePx).toFloat()
        val expectedCounter = "${TEST_BIO.length}/256"
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(expectedCounter).fetchSemanticsNodes().isNotEmpty()
        }
        val bioCounterNode = composeRule.onNodeWithText(expectedCounter)
        val initialNode = bioCounterNode.fetchSemanticsNode()
        val initialUnclippedBottom = initialNode.positionInRoot.y + initialNode.size.height
        assertTrue(
            "Precondition: Bio counter ($initialUnclippedBottom) starts below keyboard ($keyboardTopPx) before scrolling",
            initialUnclippedBottom > keyboardTopPx,
        )

        bioCounterNode.performScrollTo()
        composeRule.waitForIdle()

        val scrolledNode = bioCounterNode.fetchSemanticsNode()
        val scrolledUnclippedBottom = scrolledNode.positionInRoot.y + scrolledNode.size.height
        assertTrue(
            "EditProfileScreen Bio counter ($scrolledUnclippedBottom) must scroll above keyboard ($keyboardTopPx)",
            scrolledUnclippedBottom <= keyboardTopPx + 1f,
        )
        assertTrue(
            "EditProfileScreen Bio counter must be fully visible (unclipped) above keyboard",
            scrolledNode.boundsInRoot.height >= scrolledNode.size.height - 1f,
        )
    }

    private fun createLoadedEditProfileViewModel(): EditProfileViewModel {
        val profileRepository = mockk<ProfileRepository>(relaxed = true)
        val sessionManager = mockk<SessionManager>()
        val context = mockk<Context>(relaxed = true)
        every { sessionManager.getSession() } returns
            SessionData(
                did = "did:plc:alice",
                email = "alice@example.com",
                handle = "alice.bsky.social",
            )
        coEvery { profileRepository.getProfile("did:plc:alice") } returns
            Result.success(
                ProfileDetailed(
                    did = "did:plc:alice",
                    handle = "alice.bsky.social",
                    displayName = "Alice",
                    description = TEST_BIO,
                    avatarUrl = null,
                    bannerUrl = null,
                    followersCount = 0,
                    followsCount = 0,
                    postsCount = 0,
                    viewer = ProfileViewerState.EMPTY,
                    labels = emptyList(),
                    indexedAt = null,
                ),
            )
        coEvery { profileRepository.getSelfProfileRecord() } returns
            Result.success(
                SelfProfileRecord(
                    cid = "bafy-test",
                    record = JsonObject(emptyMap()),
                ),
            )
        return EditProfileViewModel(
            profileRepository = profileRepository,
            sessionManager = sessionManager,
            json = Json { ignoreUnknownKeys = true },
            context = context,
        )
    }

    private companion object {
        const val TEST_BIO = "Existing bio line 1\nLine 2\nLine 3"
    }
}
