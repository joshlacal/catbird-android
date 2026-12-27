package blue.catbird.feature.settings

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.lifecycle.MutableAppForegroundState
import blue.catbird.services.billing.BillingOpResult
import blue.catbird.services.billing.FakeSupportTipClient
import blue.catbird.services.billing.PurchaseUpdateEvent
import blue.catbird.services.billing.SupportTipCatalog
import blue.catbird.services.billing.SupportTipProduct
import blue.catbird.services.billing.SupportTipPurchase
import blue.catbird.services.billing.SupportTipPurchaseState
import blue.catbird.services.billing.SupportTipStore
import blue.catbird.services.billing.SupportTipUiState
import blue.catbird.theme.CatbirdTheme
import blue.catbird.util.LocalCrashLogStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AboutAndCrashLogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun crashLogStore_stripsExceptionMessagesAndDelegatesToPreviousHandler() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val crashFile = File(context.cacheDir, "test_crash_logs/last_crash.txt")
        crashFile.delete()

        var delegated = false
        val previous = Thread.UncaughtExceptionHandler { _, _ -> delegated = true }
        val handler = LocalCrashLogStore.createDelegatingHandler(crashFile, previous)

        val sensitiveCause = IllegalArgumentException("secret_token_abc123 for @alice.bsky.social")
        val top = IllegalStateException("Bearer topsecret_jwt", sensitiveCause)
        handler.uncaughtException(Thread.currentThread(), top)

        assertTrue("Previous uncaught exception handler must still be invoked", delegated)
        assertTrue("Crash file must be created", crashFile.isFile)

        val text = crashFile.readText()
        assertTrue(text.contains("java.lang.IllegalStateException"))
        assertTrue(text.contains("Caused by: java.lang.IllegalArgumentException"))
        assertFalse("Must never leak exception message tokens", text.contains("topsecret_jwt"))
        assertFalse("Must never leak exception message handles", text.contains("alice.bsky.social"))
        assertFalse("Must never leak secret strings", text.contains("secret_token_abc123"))

        crashFile.delete()
    }

    @Test
    fun aboutScreen_rendersSortedTipTiers_completesPurchaseAndShowsThankYou() {
        val opened = mutableListOf<String>()
        val fakeUriHandler =
            object : UriHandler {
                override fun openUri(uri: String) {
                    opened.add(uri)
                }
            }
        val fakeClient = FakeSupportTipClient(productsResult = BillingOpResult.Success(sampleUnsortedTipProducts()))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = SupportTipStore(fakeClient, MutableAppForegroundState(true), scope).apply { start() }

        try {
            composeRule.setContent {
                CatbirdTheme(dynamicColor = false) {
                    CompositionLocalProvider(LocalUriHandler provides fakeUriHandler) {
                        AboutScreen(onBack = {}, supportTipStore = store)
                    }
                }
            }

            composeRule.onNodeWithText("Help & About").assertIsDisplayed()
            composeRule.onNodeWithText("Support Catbird on the web").assertDoesNotExist()
            composeRule.onNodeWithContentDescription("Small Support, $4.99").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Medium Support, $9.99").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Large Support, $19.99").assertExists()

            val list = composeRule.onNode(hasScrollAction())
            list.performScrollToNode(hasText("Extra Large Support"))
            composeRule.onNodeWithContentDescription("Extra Large Support, $49.99").assertIsDisplayed()

            list.performScrollToNode(hasText("Small Support"))
            composeRule.onNodeWithContentDescription("Small Support, $4.99").performClick()
            assertEquals(listOf(SupportTipCatalog.SMALL), fakeClient.launchedProductIds)
            composeRule.onNodeWithContentDescription("Small Support, $4.99, purchasing").assertIsDisplayed()

            fakeClient.emitPurchaseUpdate(
                PurchaseUpdateEvent(
                    responseCode = PurchaseUpdateEvent.RESPONSE_OK,
                    debugMessage = "OK",
                    purchases =
                        listOf(
                            SupportTipPurchase("tip-token-1", listOf(SupportTipCatalog.SMALL), SupportTipPurchaseState.PURCHASED),
                        ),
                ),
            )
            composeRule.waitForIdle()
            composeRule.onNodeWithText(SupportTipStore.THANK_YOU_MESSAGE).assertIsDisplayed()
            assertEquals(listOf("tip-token-1"), fakeClient.consumedTokens)

            assertGetHelpRowsAndReportBug(list, opened)
        } finally {
            scope.cancel()
        }
    }

    private fun sampleUnsortedTipProducts(): List<SupportTipProduct> =
        listOf(
            SupportTipProduct(SupportTipCatalog.EXTRA_LARGE, "Extra Large Support", "$49.99", 49_990_000L),
            SupportTipProduct(SupportTipCatalog.SMALL, "Small Support", "$4.99", 4_990_000L),
            SupportTipProduct(SupportTipCatalog.LARGE, "Large Support", "$19.99", 19_990_000L),
            SupportTipProduct(SupportTipCatalog.MEDIUM, "Medium Support", "$9.99", 9_990_000L),
        )

    private fun assertGetHelpRowsAndReportBug(
        list: androidx.compose.ui.test.SemanticsNodeInteraction,
        opened: List<String>,
    ) {
        list.performScrollToNode(hasText("Catbird Support"))
        composeRule.onNodeWithText("Catbird Support").assertExists()
        list.performScrollToNode(hasText("Bluesky Help Center"))
        composeRule.onNodeWithText("Bluesky Help Center").assertExists()
        list.performScrollToNode(hasText("Contact Bluesky Support"))
        composeRule.onNodeWithText("Contact Bluesky Support").assertExists()
        list.performScrollToNode(hasText("Bluesky Network Status"))
        composeRule.onNodeWithText("Bluesky Network Status").assertExists()
        list.performScrollToNode(hasText("Report a Bug"))
        composeRule.onNodeWithText("Report a Bug").performClick()
        assertEquals(listOf(SupportLinks.REPORT_BUG), opened)
    }

    @Test
    fun aboutScreen_retriesFailedCatalogLoadAndCatchesUriErrors() {
        val failingUriHandler =
            object : UriHandler {
                override fun openUri(uri: String) {
                    throw IllegalStateException("No browser installed")
                }
            }
        val fakeClient =
            FakeSupportTipClient(
                productsResult = BillingOpResult.Error(responseCode = 6, debugMessage = "Offline"),
            )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = SupportTipStore(fakeClient, MutableAppForegroundState(true), scope)
        store.start()

        try {
            composeRule.setContent {
                CatbirdTheme(dynamicColor = false) {
                    CompositionLocalProvider(LocalUriHandler provides failingUriHandler) {
                        AboutScreen(
                            onBack = {},
                            supportTipStore = store,
                        )
                    }
                }
            }

            composeRule.onNodeWithText(SupportTipStore.LOAD_ERROR_MESSAGE).assertIsDisplayed()
            composeRule.onNodeWithText("Try Again").assertIsDisplayed()

            fakeClient.productsResult =
                BillingOpResult.Success(
                    listOf(
                        SupportTipProduct(
                            productId = SupportTipCatalog.SMALL,
                            displayName = "Small Support",
                            formattedPrice = "$4.99",
                            priceAmountMicros = 4_990_000L,
                        ),
                    ),
                )
            composeRule.onNodeWithText("Try Again").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("Small Support, $4.99").assertIsDisplayed()

            // Tapping an outbound link when no browser is installed must not crash
            val list = composeRule.onNode(hasScrollAction())
            list.performScrollToNode(hasText("Catbird Support"))
            composeRule.onNodeWithText("Catbird Support").performClick()
            composeRule.onNodeWithText("Help & About").assertIsDisplayed()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun supportCatbirdSection_rendersLoadingState() {
        composeRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                SupportCatbirdSection(
                    uiState = SupportTipUiState(isLoading = true),
                    onSelectTip = {},
                    onRetry = {},
                )
            }
        }

        composeRule.onNodeWithText("Loading tip options…").assertIsDisplayed()
    }
}
